package com.paleblueapps.springadmin.core

import com.paleblueapps.springadmin.annotation.AdminComputedField
import com.paleblueapps.springadmin.annotation.AdminInline
import jakarta.persistence.EntityManager
import jakarta.persistence.GeneratedValue
import jakarta.persistence.ManyToMany
import jakarta.persistence.OneToMany
import jakarta.persistence.metamodel.Attribute
import java.lang.reflect.AnnotatedElement
import java.util.Locale

class AdminEntityRegistry(
    private val entityManager: EntityManager,
) {
    private val entitiesByKey: Map<String, AdminEntityDescriptor> by lazy { discoverEntities() }

    fun all(): List<AdminEntityDescriptor> =
        entitiesByKey.values.sortedBy {
            it.displayName.lowercase(Locale.getDefault())
        }

    fun get(key: String): AdminEntityDescriptor? = entitiesByKey[key]

    /**
     * Resolve entity descriptor by its Java type. Useful for building links to associated entities.
     * Tries to be resilient to proxy types by using assignability in both directions. With entity
     * inheritance several entities match, so the type itself wins, then the most specific of its
     * parents; otherwise a parent class would resolve to a subclass of it, or the other way round,
     * depending on the order JPA lists its entities.
     */
    fun getByJavaType(type: Class<*>): AdminEntityDescriptor? =
        entitiesByKey.values.find { it.javaType == type }
            // A lazy-loading proxy is a subclass of its entity, so its entity is a parent of the proxy's class
            ?: entitiesByKey.values
                .filter { it.javaType.isAssignableFrom(type) }
                .minByOrNull { candidate -> entitiesByKey.values.count { candidate.javaType.isAssignableFrom(it.javaType) } }
            ?: entitiesByKey.values.find { type.isAssignableFrom(it.javaType) }

    /**
     * Entities that reference [target] through a singular association (MANY_TO_ONE / ONE_TO_ONE)
     * which [target] does not already expose as a `mappedBy` collection.
     * E.g. `UserRole.user` shows up for `User` even though `User` has no `userRoles` field.
     */
    fun inverseRelations(target: AdminEntityDescriptor): List<AdminInverseRelation> {
        val alreadyMapped =
            entityManager.metamodel
                .entity(target.javaType)
                .pluralAttributes
                .mapNotNull { plural ->
                    val member = plural.javaMember as? AnnotatedElement ?: return@mapNotNull null
                    val mappedBy =
                        member.getAnnotation(OneToMany::class.java)?.mappedBy
                            ?: member.getAnnotation(ManyToMany::class.java)?.mappedBy
                    mappedBy?.takeIf { it.isNotBlank() }?.let { plural.elementType.javaType to it }
                }.toSet()

        return all().flatMap { source ->
            source.detailAttributes
                .filter { attr ->
                    attr.persistentAttributeType in
                        setOf(
                            Attribute.PersistentAttributeType.MANY_TO_ONE,
                            Attribute.PersistentAttributeType.ONE_TO_ONE,
                        ) &&
                        attr.javaType.isAssignableFrom(target.javaType) &&
                        (source.javaType to attr.name) !in alreadyMapped
                }.map { attr -> AdminInverseRelation(source = source, attribute = attr.name) }
        }
    }

    /** [target]'s own `@OneToMany(mappedBy)` collection [name], as the rows pointing back at it, so it can be queried in pages. */
    fun mappedCollection(
        target: AdminEntityDescriptor,
        name: String,
    ): AdminInverseRelation? {
        val plural =
            entityManager.metamodel
                .entity(target.javaType)
                .pluralAttributes
                .find { it.name == name } ?: return null
        val member = plural.javaMember as? AnnotatedElement ?: return null
        // A collection that filters or orders its rows (e.g. @SQLRestriction("deleted = false")) is read as declared
        if (member.annotations.any { it.annotationClass.simpleName in collectionShapers }) return null
        val mappedBy = member.getAnnotation(OneToMany::class.java)?.mappedBy?.takeIf { it.isNotBlank() } ?: return null
        // Exactly the element type: a parent class's table would also hold its other subclasses' rows
        val source = entitiesByKey.values.find { it.javaType == plural.elementType.javaType } ?: return null
        return AdminInverseRelation(source, mappedBy)
    }

    /** [target]'s collections marked @AdminInline, edited inside its form. */
    fun inlines(target: AdminEntityDescriptor): List<AdminInlineRelation> =
        entityManager.metamodel
            .entity(target.javaType)
            .pluralAttributes
            .mapNotNull { plural ->
                val member = plural.javaMember as? AnnotatedElement ?: return@mapNotNull null
                val inline = member.getAnnotation(AdminInline::class.java) ?: return@mapNotNull null
                val mappedBy = member.getAnnotation(OneToMany::class.java)?.mappedBy?.takeIf { it.isNotBlank() }
                val source = getByJavaType(plural.elementType.javaType)
                // Rows are saved by setting their link back to the parent, so it needs mappedBy
                check(mappedBy != null && source != null) {
                    "@AdminInline ${target.displayName}.${plural.name} must be a @OneToMany(mappedBy = ...) of an admin entity."
                }
                AdminInlineRelation(plural.name, AdminInverseRelation(source, mappedBy), inline.extra)
            }

    private fun discoverEntities(): Map<String, AdminEntityDescriptor> =
        mutableMapOf<String, AdminEntityDescriptor>()
            .apply {
                val metamodel = entityManager.metamodel

                metamodel.entities.forEach { et ->
                    val javaType = et.javaType
                    val jpaName = et.name
                    val simple = javaType.simpleName
                    val key = simple.replaceFirstChar { it.lowercase(Locale.ENGLISH) }
                    val idAttr =
                        et.singularAttributes.find { it.isId }
                            ?: throw IllegalStateException("Entity ${et.name} must have an @Id attribute.")
                    val idName = idAttr.name
                    val idType = idAttr.javaType
                    val idGenerated =
                        (idAttr.javaMember as? java.lang.reflect.AnnotatedElement)
                            ?.getAnnotation(GeneratedValue::class.java) != null

                    // Attributes for list views: BASIC and EMBEDDED only
                    val listAttributes =
                        et.attributes.filter { attr ->
                            attr.persistentAttributeType in
                                setOf(
                                    Attribute.PersistentAttributeType.BASIC,
                                    Attribute.PersistentAttributeType.EMBEDDED,
                                )
                        }

                    // Attributes for detail views: include singular associations (MANY_TO_ONE, ONE_TO_ONE)
                    val detailAttributes =
                        et.attributes.filter { attr ->
                            attr.persistentAttributeType in
                                setOf(
                                    Attribute.PersistentAttributeType.BASIC,
                                    Attribute.PersistentAttributeType.EMBEDDED,
                                    Attribute.PersistentAttributeType.MANY_TO_ONE,
                                    Attribute.PersistentAttributeType.ONE_TO_ONE,
                                )
                        }

                    val computed =
                        javaType.methods
                            .filter { it.isAnnotationPresent(AdminComputedField::class.java) }
                            .associateBy { method ->
                                val ann = method.getAnnotation(AdminComputedField::class.java)
                                ann.name.ifBlank {
                                    val name = method.name
                                    if (name.startsWith("get") && name.length > 3) {
                                        name.substring(3).replaceFirstChar { it.lowercase(Locale.ENGLISH) }
                                    } else if (name.startsWith("is") && name.length > 2) {
                                        name.substring(2).replaceFirstChar { it.lowercase(Locale.ENGLISH) }
                                    } else {
                                        name
                                    }
                                }
                            }

                    val desc =
                        AdminEntityDescriptor(
                            entityName = key,
                            displayName = simple,
                            jpaName = jpaName,
                            javaType = javaType,
                            idAttribute = idName,
                            idType = idType,
                            idGenerated = idGenerated,
                            attributes = listAttributes,
                            detailAttributes = detailAttributes,
                            computedFields = computed,
                        )
                    put(key, desc)
                }
            }.toMap()
}

data class AdminInlineRelation(
    // The parent's collection field, also the prefix of its rows' form fields: items-0-product
    val name: String,
    val relation: AdminInverseRelation,
    val extra: Int,
)

data class AdminInverseRelation(
    val source: AdminEntityDescriptor,
    val attribute: String,
) {
    // Used as the `{rel}` path segment, e.g. "userRole.user"
    val key: String get() = "${source.entityName}.$attribute"
}

// jakarta.persistence and org.hibernate.annotations names that change which rows a collection holds, or their order
private val collectionShapers =
    setOf("OrderBy", "OrderColumn", "SQLOrder", "SortComparator", "SortNatural", "SQLRestriction", "Where", "Filter", "Filters")
