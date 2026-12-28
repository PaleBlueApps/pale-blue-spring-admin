package com.paleblueapps.springadmin.core

import jakarta.persistence.EntityManager
import jakarta.persistence.Lob
import jakarta.persistence.Query
import jakarta.persistence.TypedQuery
import jakarta.persistence.metamodel.Attribute
import jakarta.persistence.metamodel.SingularAttribute
import org.hibernate.Hibernate
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.engine.spi.SharedSessionContractImplementor
import org.hibernate.type.SqlTypes
import org.hibernate.type.descriptor.java.JavaType
import org.springframework.beans.BeanUtils
import org.springframework.beans.BeanWrapperImpl
import org.springframework.transaction.annotation.Transactional
import java.lang.reflect.AnnotatedElement
import java.lang.reflect.Field
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor

@Transactional(readOnly = true)
class AdminCrudService(
    private val entityManager: EntityManager,
    private val registry: AdminEntityRegistry,
) {
    fun list(
        entityKey: String,
        page: Int,
        size: Int,
        sort: String? = null,
        dir: String? = null,
        q: String? = null,
        scope: AdminListScope? = null,
    ): DataPage<Any> {
        val desc = findDescriptorOrThrow(entityKey)

        val safeSort = normalizeSort(desc, sort)
        val search = buildSearchParts(desc, q, scope)

        if (shouldSortInMemory(desc, safeSort)) {
            val sorted = sortItems(fetchMatching(desc, search), safeSort, dir)
            return paginate(sorted, page, size)
        }

        val byRank = safeSort.isNullOrBlank() && search.rank != null
        val orderClause =
            if (byRank) {
                " order by ${search.rank}, x.${desc.idAttribute}"
            } else {
                // No sort and nothing to rank by: id order keeps pages stable
                buildOrderClause(safeSort, dir).ifEmpty { " order by x.${desc.idAttribute}" }
            }
        // The page's ids first, then those rows (see fetchByIds)
        val queryString =
            buildString {
                append("select x.${desc.idAttribute} from ")
                append(desc.jpaName)
                append(" x")
                append(search.joinClause)
                append(search.whereClause)
                append(orderClause)
            }

        val query = entityManager.createQuery(queryString, Any::class.java)
        query.applyPaging(page = page, size = size)
        query.applySearch(search)
        if (byRank) search.rankParams.forEach { (name, value) -> query.setParameter(name, value) }

        val result = fetchByIds(desc, query.resultList)

        val countJpql =
            buildString {
                append("select count(*) from ")
                append(desc.jpaName)
                append(" x")
                append(search.joinClause)
                append(search.whereClause)
            }
        val countQuery = entityManager.createQuery(countJpql, java.lang.Long::class.java)
        countQuery.applySearch(search)

        val count = countQuery.singleResult.toLong()
        return DataPage(content = result, page = page, size = size, totalElements = count)
    }

    /** The records with these ids that exist, in that order, loaded a chunk at a time rather than one query each. */
    fun findAllByIds(
        entityKey: String,
        idValues: List<String>,
    ): List<Any> {
        val desc = findDescriptorOrThrow(entityKey)
        val ids =
            idValues
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .mapNotNull { runCatching { convertId(it, desc.idType) }.getOrNull() }
        return fetchByIds(desc, ids)
    }

    fun findById(
        entityKey: String,
        idValue: String,
    ): Any? {
        val desc = findDescriptorOrThrow(entityKey)
        // Text no id of this type could be ("abc", or a number too big for an int) names no record,
        // just like one that isn't there. An id type the admin can't read at all still fails loudly.
        val id =
            try {
                convertId(idValue, desc.idType)
            } catch (_: IllegalArgumentException) {
                return null
            }
        return entityManager.find(desc.javaType, id)
    }

    fun listIds(
        entityKey: String,
        sort: String? = null,
        dir: String? = null,
        q: String? = null,
        scope: AdminListScope? = null,
    ): List<String> {
        val desc = findDescriptorOrThrow(entityKey)
        val safeSort = normalizeSort(desc, sort)
        val search = buildSearchParts(desc, q, scope)

        if (shouldSortInMemory(desc, safeSort)) {
            return sortItems(fetchMatching(desc, search), safeSort, dir)
                .mapNotNull { getId(it)?.toString() }
        }

        val orderClause = buildOrderClause(safeSort, dir)
        val queryString =
            buildString {
                // No distinct: the search only joins to-one links, and Postgres refuses distinct with an order by another column
                append("select x.")
                append(desc.idAttribute)
                append(" from ")
                append(desc.jpaName)
                append(" x")
                append(search.joinClause)
                append(search.whereClause)
                append(orderClause)
            }

        val query = entityManager.createQuery(queryString)
        query.applySearch(search)
        return query.resultList.mapNotNull { it?.toString() }
    }

    /** Entities of [relation.source] whose [relation.attribute] points at [parent], up to [limit] (0 = all). */
    fun listReferencing(
        relation: AdminInverseRelation,
        parent: Any,
        limit: Int = 0,
    ): List<Any> {
        val desc = relation.source

        val query =
            entityManager
                .createQuery(
                    "select x.${desc.idAttribute} from ${desc.jpaName} x where x.${relation.attribute} = :parent order by x.${desc.idAttribute} asc",
                    Any::class.java,
                ).setParameter("parent", parent)
        if (limit > 0) query.maxResults = limit
        return fetchByIds(desc, query.resultList)
    }

    // Rows by id, in that order, with their linked records joined in: one query, not one per row. Pages pick
    // their ids first, so the join only touches the rows shown (a linked table's @Formula columns can be costly).
    private fun fetchByIds(
        desc: AdminEntityDescriptor,
        ids: List<Any>,
    ): List<Any> {
        // In chunks: databases cap how many values one query can take
        @Suppress("UNCHECKED_CAST")
        val rows =
            ids
                .chunked(500)
                .flatMap { chunk ->
                    entityManager
                        .createQuery("select x from ${desc.jpaName} x where x.${desc.idAttribute} in :ids", desc.javaType as Class<Any>)
                        .setParameter("ids", chunk)
                        .withLinkedRecords(desc)
                        .resultList
                }.associateBy { getId(it) }
        return ids.mapNotNull { rows[it] }
    }

    fun countReferencing(
        relation: AdminInverseRelation,
        parent: Any,
    ): Long =
        entityManager
            .createQuery(
                "select count(x) from ${relation.source.jpaName} x where x.${relation.attribute} = :parent",
                java.lang.Long::class.java,
            ).setParameter("parent", parent)
            .singleResult
            .toLong()

    @Transactional
    fun deleteById(
        entityKey: String,
        idValue: String,
    ): Boolean = deleteAllByIds(entityKey, listOf(idValue)) > 0

    @Transactional
    fun deleteAllByIds(
        entityKey: String,
        idValues: List<String>,
    ): Int {
        // Removed one by one so cascades and entity listeners still run; loaded in chunks
        val found = findAllByIds(entityKey, idValues)
        found.forEach(entityManager::remove)
        val deletedCount = found.size

        if (deletedCount > 0) {
            entityManager.flush()
        }

        return deletedCount
    }

    @Transactional
    fun save(entity: Any): Any = entityManager.merge(entity)

    @Transactional
    fun create(
        entityKey: String,
        values: Map<String, String>,
    ): Any {
        val desc = findDescriptorOrThrow(entityKey)
        val constructor =
            desc.javaType.kotlin.primaryConstructor
                ?: throw IllegalStateException("${desc.displayName} must declare a primary constructor to support creation.")

        // merge() would quietly overwrite a record that already has a typed-in id (or, from an inline, move it here)
        if (!desc.idGenerated) {
            values[desc.idAttribute]?.takeIf { it.isNotBlank() }?.let { id ->
                // Read as convertSimpleValue will save it: trimmed, except text
                val lookupId =
                    when (desc.idType) {
                        UUID::class.java -> parseUuidId(id.trim()).toString()
                        String::class.java -> id
                        else -> id.trim()
                    }
                if (runCatching { findById(entityKey, lookupId) }.getOrNull() != null) {
                    throw IllegalArgumentException("${desc.displayName} \"$id\" already exists.")
                }
            }
        }
        val created = constructor.callBy(buildConstructorArgs(desc, constructor, values))
        val saved = entityManager.merge(created)
        entityManager.flush()
        return saved
    }

    @Transactional
    fun update(
        entityKey: String,
        idValue: String,
        values: Map<String, String>,
    ): Any {
        val desc = findDescriptorOrThrow(entityKey)
        val existing =
            findById(entityKey, idValue)
                ?: throw AdminRecordNotFoundException(desc, idValue)
        // Changed in place, so whatever the form doesn't hold (collections, read-only fields) stays as it is.
        // Every value is read before any is set, so a lookup can't flush a half-changed record.
        desc.detailAttributes
            .filter { it.name in values && it.name != desc.idAttribute && isEditable(it) }
            .map { it to readFormValue(desc, it, values[it.name]) }
            .forEach { (attribute, value) ->
                if ((attribute as? SingularAttribute<*, *>)?.isVersion == true) {
                    // Hibernate ignores a version set by hand, so an outdated form is caught here
                    require(value == readFieldValue(existing, attribute.name)) {
                        "${desc.displayName} \"$idValue\" has changed since this form was opened. Reload it and try again."
                    }
                } else {
                    writeFieldValue(existing, attribute, value)
                }
            }
        return existing
    }

    private fun readFormValue(
        desc: AdminEntityDescriptor,
        attribute: Attribute<*, *>,
        rawValue: String?,
    ): Any? {
        // Java fields don't say whether they take null; the database does
        val isNullable =
            !attribute.javaType.isPrimitive &&
                (
                    !desc.javaType.isAnnotationPresent(Metadata::class.java) ||
                        desc.javaType.kotlin.memberProperties
                            .find { it.name == attribute.name }
                            ?.returnType
                            ?.isMarkedNullable != false
                )
        return if (isAssociation(attribute)) {
            resolveAssociationValue(attribute, rawValue, isOptional = false, isNullable = isNullable)
        } else {
            convertFormValue(desc, attribute, rawValue, isNullable)
        }
    }

    private fun convertFormValue(
        desc: AdminEntityDescriptor,
        attribute: Attribute<*, *>,
        rawValue: String?,
        isNullable: Boolean,
    ): Any? {
        require(!rawValue.isNullOrBlank() || !isNotBlank(attribute)) { "${attribute.name} is required." }
        if (!isJson(attribute) || rawValue.isNullOrBlank()) return convertSimpleValue(attribute, rawValue, isNullable)
        val session = entityManager.unwrap(SharedSessionContractImplementor::class.java)
        val value =
            try {
                session.factory.sessionFactoryOptions.jsonFormatMapper
                    .fromString(rawValue, jsonType(session, desc, attribute), session)
            } catch (_: Exception) {
                throw IllegalArgumentException("${attribute.name} must be valid JSON of the same shape as before.")
            }
        if (value == null && !isNullable) throw IllegalArgumentException("${attribute.name} is required.")
        // The mapper doesn't know Kotlin's types: a null in a Set<String> would only fail later, in the app.
        // ponytail: checks the outermost list or map only, not nested ones
        val items = (value as? Map<*, *>)?.values ?: value as? Collection<*>
        val itemType =
            desc.javaType.kotlin.memberProperties
                .find { it.name == attribute.name }
                ?.returnType
                ?.arguments
                ?.lastOrNull()
                ?.type
        require(items == null || itemType?.isMarkedNullable != false || items.none { it == null }) {
            "${attribute.name} cannot contain null."
        }
        return value
    }

    /** [value] of a JSON column as the text to edit, written by the mapper Hibernate stores it with. */
    fun formatJson(
        desc: AdminEntityDescriptor,
        attribute: Attribute<*, *>,
        value: Any,
    ): String {
        val session = entityManager.unwrap(SharedSessionContractImplementor::class.java)
        return session.factory.sessionFactoryOptions.jsonFormatMapper
            .toString(value, jsonType(session, desc, attribute), session)
    }

    @Suppress("UNCHECKED_CAST")
    private fun jsonType(
        session: SharedSessionContractImplementor,
        desc: AdminEntityDescriptor,
        attribute: Attribute<*, *>,
    ): JavaType<Any> =
        session.factory.mappingMetamodel
            .getEntityDescriptor(desc.javaType)
            .findAttributeMapping(attribute.name)
            .javaType as JavaType<Any>

    /** A `@JdbcTypeCode(SqlTypes.JSON)` column, edited as JSON text. One held in a String is already text. */
    fun isJson(attr: Attribute<*, *>): Boolean =
        attr.persistentAttributeType == Attribute.PersistentAttributeType.BASIC &&
            attr.javaType != String::class.java &&
            (attr.javaMember as? AnnotatedElement)?.getAnnotation(JdbcTypeCode::class.java)?.value == SqlTypes.JSON

    /** Whether the field or its getter is `@NotBlank`. Matched by name, as the app may not have Bean Validation. */
    fun isNotBlank(attr: Attribute<*, *>): Boolean =
        listOfNotNull(
            attr.javaMember as? AnnotatedElement,
            BeanUtils.getPropertyDescriptor(attr.declaringType.javaType, attr.name)?.readMethod,
        ).any { member -> member.annotations.any { it.annotationClass.java.name == "jakarta.validation.constraints.NotBlank" } }

    private fun writeFieldValue(
        target: Any,
        attribute: Attribute<*, *>,
        value: Any?,
    ) {
        val bean = BeanWrapperImpl(target)
        if (bean.isWritableProperty(attribute.name)) {
            bean.setPropertyValue(attribute.name, value)
        } else {
            // A `val` has no setter
            val field =
                attribute.javaMember as? Field
                    ?: throw IllegalStateException("${attribute.name} cannot be changed because it has no setter.")
            field.isAccessible = true
            field.set(Hibernate.unproxy(target), value)
        }
    }

    /** Whether the form can read [attr] back from text. Others (e.g. embedded values) are shown read-only. */
    fun isEditable(attr: Attribute<*, *>): Boolean =
        isAssociation(attr) || isJson(attr) || attr.javaType.isEnum || attr.javaType.kotlin in convertibleTypes

    /**
     * Creates ([id] null) or updates a record together with its inline rows, all or nothing:
     * marked rows are deleted, rows with an id updated, new rows created, each linked to the record.
     */
    @Transactional
    fun saveWithInlines(
        entityKey: String,
        id: String?,
        values: Map<String, String>,
        rows: List<AdminInlineRow>,
    ): Any {
        val saved = if (id == null) create(entityKey, values) else update(entityKey, id, values)
        val parentId = getId(saved)?.toString() ?: throw IllegalStateException("Could not determine the saved record's id.")
        // Deletes first, so a row can take a value (e.g. a product) another row just gave up
        val ordered = rows.sortedBy { if (it.delete) 0 else 1 }
        for (row in ordered) {
            val relation = row.inline.relation
            val child = relation.source
            if (row.id != null) {
                // Only this record's own rows; a tampered id can't reach into another record
                val existing =
                    findById(child.entityName, row.id)
                        ?.takeIf { readFieldValue(it, relation.attribute)?.let(::getId)?.toString() == parentId }
                        ?: throw IllegalArgumentException("${child.displayName} \"${row.id}\" is not part of this record.")
                if (row.delete) {
                    entityManager.remove(existing)
                    entityManager.flush()
                } else {
                    update(child.entityName, row.id, row.values + (relation.attribute to parentId))
                }
            } else if (!row.delete) {
                create(child.entityName, row.values + (relation.attribute to parentId))
            }
        }
        entityManager.flush()
        return saved
    }

    fun getId(entity: Any): Any? = entityManager.entityManagerFactory.persistenceUnitUtil.getIdentifier(entity)

    private fun findDescriptorOrThrow(entityKey: String): AdminEntityDescriptor =
        registry.get(entityKey) ?: throw IllegalArgumentException("Unknown entity: $entityKey")

    private fun fetchMatching(
        desc: AdminEntityDescriptor,
        search: SearchParts,
    ): List<Any> {
        val queryString =
            buildString {
                append("select x from ")
                append(desc.jpaName)
                append(" x")
                append(search.joinClause)
                append(search.whereClause)
            }

        @Suppress("UNCHECKED_CAST")
        val query =
            entityManager.createQuery(
                queryString,
                desc.javaType as Class<Any>,
            )
        query.applySearch(search)
        return query.withLinkedRecords(desc).resultList
    }

    private fun shouldSortInMemory(
        desc: AdminEntityDescriptor,
        sort: String?,
    ): Boolean {
        if (sort.isNullOrBlank()) return false
        val sortAttribute = desc.attributes.firstOrNull { it.name == sort } ?: return false
        return sortAttribute.javaType in temporalSortTypes
    }

    private fun sortItems(
        items: List<Any>,
        sort: String?,
        dir: String?,
    ): List<Any> {
        if (sort.isNullOrBlank()) return items
        val comparator =
            Comparator<Any> { left, right ->
                compareNullableValues(
                    readFieldValue(left, sort),
                    readFieldValue(right, sort),
                )
            }
        return if (dir.equals("desc", ignoreCase = true)) {
            items.sortedWith(comparator.reversed())
        } else {
            items.sortedWith(comparator)
        }
    }

    private fun paginate(
        items: List<Any>,
        page: Int,
        size: Int,
    ): DataPage<Any> {
        if (size <= 0) {
            return DataPage(content = items, page = page, size = size, totalElements = items.size.toLong())
        }

        val total = items.size
        // Long math so a huge ?page= can't overflow into a negative offset
        val from = (page.coerceAtLeast(0).toLong() * size).coerceAtMost(total.toLong()).toInt()
        val to = (from + size).coerceAtMost(total)
        return DataPage(content = items.subList(from, to), page = page, size = size, totalElements = total.toLong())
    }

    @Suppress("UNCHECKED_CAST")
    private fun compareNullableValues(
        left: Any?,
        right: Any?,
    ): Int =
        when {
            left == null && right == null -> 0
            left == null -> -1
            right == null -> 1
            left is LocalDate -> left.compareTo(right as LocalDate)
            left is LocalDateTime -> left.compareTo(right as LocalDateTime)
            left is OffsetDateTime -> left.compareTo(right as OffsetDateTime)
            left is Comparable<*> && left.javaClass.isInstance(right) -> (left as Comparable<Any>).compareTo(right)
            right is Comparable<*> && right.javaClass.isInstance(left) -> -(right as Comparable<Any>).compareTo(left)
            else -> left.toString().compareTo(right.toString())
        }

    private fun buildConstructorArgs(
        desc: AdminEntityDescriptor,
        constructor: KFunction<Any>,
        values: Map<String, String>,
    ): Map<KParameter, Any?> {
        val attributesByName = desc.detailAttributes.filter(::isEditable).associateBy { it.name }
        val args = mutableMapOf<KParameter, Any?>()

        constructor.parameters.forEach { parameter ->
            val name = parameter.name ?: return@forEach
            val attribute = attributesByName[name]
            val usesConstructorDefault =
                name != desc.idAttribute &&
                    shouldUseConstructorDefault(parameter, values[name]) &&
                    (attribute == null || !isNotBlank(attribute))

            when {
                name == desc.idAttribute && desc.idGenerated -> {
                    Unit
                }

                attribute == null -> {
                    if (!parameter.isOptional) {
                        if (!parameter.type.isMarkedNullable) {
                            throw IllegalStateException(
                                "${desc.displayName} cannot be created because $name cannot be set in the admin form.",
                            )
                        }
                        args[parameter] = null
                    }
                }

                usesConstructorDefault -> {
                    Unit
                }

                isAssociation(attribute) -> {
                    val resolved =
                        resolveAssociationValue(
                            attribute,
                            values[name],
                            parameter.isOptional,
                            parameter.type.isMarkedNullable,
                        )
                    if (resolved != null || !parameter.isOptional) {
                        args[parameter] = resolved
                    }
                }

                else -> {
                    val converted = convertFormValue(desc, attribute, values[name], parameter.type.isMarkedNullable)
                    if (converted != null || !parameter.isOptional) {
                        args[parameter] = converted
                    }
                }
            }
        }

        return args
    }

    private fun shouldUseConstructorDefault(
        parameter: KParameter,
        rawValue: String?,
    ): Boolean = parameter.isOptional && rawValue?.trim().isNullOrEmpty()

    private fun normalizeSort(
        desc: AdminEntityDescriptor,
        sort: String?,
    ): String? =
        sort?.takeIf { candidate ->
            candidate.isNotBlank() && desc.attributes.any { it.name == candidate }
        }

    private fun buildOrderClause(
        sort: String?,
        dir: String?,
    ): String {
        if (sort.isNullOrBlank()) return ""
        val direction = if (dir.equals("desc", ignoreCase = true)) "desc" else "asc"
        return " order by x.$sort $direction"
    }

    // Names usable as `field=value` in the search box: plain columns and to-one links (matched by id)
    fun filterableFields(desc: AdminEntityDescriptor): List<String> =
        desc.detailAttributes
            .filter { it.persistentAttributeType == Attribute.PersistentAttributeType.BASIC || isAssociation(it) }
            .map { it.name }

    private fun buildSearchParts(
        desc: AdminEntityDescriptor,
        q: String?,
        scope: AdminListScope? = null,
    ): SearchParts {
        val groups = AdminSearchQuery.parseGroups(q, filterableFields(desc))
        val params = mutableMapOf<String, Any>()
        val scopeCondition =
            scope?.let {
                params["scopeParent"] = it.parent
                "x.${it.attribute} = :scopeParent"
            }
        if (groups.isEmpty()) return SearchParts(whereClause = scopeCondition?.let { " where $it" } ?: "", params = params)
        val rankParams = mutableMapOf<String, Any>()
        val assoc = buildAssocSearch(desc)
        // Each OR group's terms must all match: (a and b) or (c)
        val conditionsAndRanks =
            groups.mapIndexed { g, group ->
                val ranks = mutableListOf<String>()
                val conditions = groupConditions(desc, group, "g$g", assoc, params, ranks, rankParams)
                "(" + conditions.joinToString(" and ") + ")" to ranks
            }
        val matches = conditionsAndRanks.joinToString(" or ", prefix = "(", postfix = ")") { it.first }
        val where = " where " + listOfNotNull(scopeCondition, matches).joinToString(" and ")
        val joinClause = if (groups.any { it.text.isNotBlank() }) assoc.joinClause else ""
        return SearchParts(joinClause, where, params, bestGroupRank(conditionsAndRanks), rankParams)
    }

    // A row's rank is its best matching OR group's: city=li OR city=milan puts Milan (exact) first
    private fun bestGroupRank(groups: List<Pair<String, List<String>>>): String? {
        if (groups.all { it.second.isEmpty() }) return null
        if (groups.size == 1) return groups[0].second.joinToString(" + ")
        val ranks =
            groups.map { (condition, ranks) ->
                "(case when $condition then ${ranks.joinToString(" + ").ifEmpty { "0" }} else 99 end)"
            }
        // min() over the groups, as a case since JPQL has no least(): the first rank not above any later one
        val cases =
            ranks.dropLast(1).mapIndexed { i, r ->
                "when " + ranks.drop(i + 1).joinToString(" and ") { "$r <= $it" } + " then $r"
            }
        return "case ${cases.joinToString(" ")} else ${ranks.last()} end"
    }

    private fun groupConditions(
        desc: AdminEntityDescriptor,
        group: AdminSearchQuery,
        prefix: String,
        assoc: AssocSearch,
        params: MutableMap<String, Any>,
        ranks: MutableList<String>,
        rankParams: MutableMap<String, Any>,
    ): List<String> {
        val conditions = mutableListOf<String>()
        group.filters.forEachIndexed { index, filter ->
            val attr = desc.detailAttributes.first { it.name == filter.field }
            val param = "${prefix}f$index"
            val value =
                try {
                    filterValue(attr, filter.value)
                } catch (_: Exception) {
                    null
                }
            val column = "x.${attr.name}"
            if (filter.op !in allowedOps(attr)) {
                conditions += "1 = 0"
                return@forEachIndexed
            }
            // phone=null: no value (or empty text); phone!=null: has one
            if (filter.isNull) {
                val empty = if (attr.javaType == String::class.java) " or $column = ''" else ""
                conditions += if (filter.op == "!=") "not ($column is null$empty)" else "($column is null$empty)"
                return@forEachIndexed
            }
            // status!=shipped: whatever the same filter with = doesn't match, including rows with no value
            val negate = filter.op == "!="
            val f = if (negate) filter.copy(op = "=") else filter
            val matched = mutableListOf<String>()
            val filterRanks = if (negate) mutableListOf() else ranks
            val filterRankParams = if (negate) mutableMapOf() else rankParams
            when {
                // createdAt=2026-02 is the whole month
                AdminSearchQuery.isDate(attr.javaType) -> {
                    val range = AdminSearchQuery.dateRange(f.value, attr.javaType)
                    matched +=
                        if (range == null) "1 = 0" else rangeCondition(column, f.op, range.first, range.second, false, param, params)
                }

                // A link given as text (product=noise) matches the label the list shows for it, like a text filter
                value == null && isAssociation(attr) -> {
                    val target = registry.getByJavaType(attr.javaType)!!
                    val column = "x.${attr.name}.${target.idAttribute}"
                    var words = labelWords(f)
                    var (where, whereParams) = labelPrefilter(target, words, "${param}l")
                    var ranked = linkedIdsByLabel(target, f, where, whereParams)
                    // Words the label adds itself ("Promotion - 388 (Summer sale)") are in no column: narrow by the others
                    if (ranked?.isEmpty() == true && !f.fuzzy) {
                        val stored = words.filter { word -> hasLabelWord(target, word) }
                        if (stored.isNotEmpty() && stored.size < words.size) {
                            words = stored
                            labelPrefilter(target, words, "${param}l").let { (w, p) ->
                                where = w
                                whereParams = p
                            }
                            ranked = linkedIdsByLabel(target, f, where, whereParams)
                        }
                    }
                    if (ranked == null) {
                        // Too many to rank by label: the database's narrowing decides, unranked
                        params.putAll(whereParams)
                        matched += "$column in (select t.${target.idAttribute} from ${target.jpaName} t where $where)"
                    } else if (ranked.isEmpty()) {
                        matched += "1 = 0"
                    } else {
                        params[param] = ranked.keys.toList()
                        matched += "$column in :$param"
                        // Only the better ranks need their ids bound; the worst is the else
                        val byRank = ranked.entries.groupBy({ it.value }, { it.key }).toSortedMap()
                        val cases =
                            byRank.entries.toList().dropLast(1).map { (rank, ids) ->
                                filterRankParams["${param}r$rank"] = ids
                                "when $column in :${param}r$rank then $rank"
                            }
                        // One rank for every match orders nothing, and a bare `order by 0` is read as a column position
                        if (cases.isNotEmpty()) filterRanks += "case ${cases.joinToString(" ")} else ${byRank.lastKey()} end"
                    }
                }

                // A value that can't be read as this field's type (e.g. id=abc) can't match anything
                value == null -> {
                    matched += "1 = 0"
                }

                isAssociation(attr) -> {
                    val target = registry.getByJavaType(attr.javaType)!!
                    params[param] = value
                    matched += "x.${attr.name}.${target.idAttribute} = :$param"
                }

                // city=li: contains "li", exact matches first, then ones starting with it
                attr.javaType == String::class.java && !f.fuzzy -> {
                    val text = value as String
                    val column = "lower(x.${attr.name})"
                    params[param] = "%${likeEscape(text)}%"
                    matched += "$column like :$param $LIKE_ESCAPE"
                    filterRankParams["${param}e"] = text
                    filterRankParams["${param}p"] = "${likeEscape(text)}%"
                    filterRanks += "case when $column = :${param}e then 0 when $column like :${param}p $LIKE_ESCAPE then 1 else 2 end"
                }

                // city~li: has all its letters, in any order, so Milan matches too.
                // Closer matches rank first: contains "li", then l…i in order, then any order.
                attr.javaType == String::class.java -> {
                    val text = value as String
                    val column = "lower(x.${attr.name})"
                    matched +=
                        // One condition per distinct letter; the parser keeps the total within SQLite's limit
                        text.toSet().mapIndexed { i, c ->
                            params["${param}c$i"] = "%${likeEscape(c.toString())}%"
                            "$column like :${param}c$i $LIKE_ESCAPE"
                        }
                    filterRankParams["${param}s"] = "%${likeEscape(text)}%"
                    filterRankParams["${param}o"] = text.map { likeEscape(it.toString()) }.joinToString("%", "%", "%")
                    filterRanks +=
                        "case when $column like :${param}s $LIKE_ESCAPE then 0 when $column like :${param}o $LIKE_ESCAPE then 1 else 2 end"
                }

                value is Number -> {
                    matched += rangeCondition(column, f.op, value, value, true, param, params)
                }

                else -> {
                    params[param] = value
                    matched += "$column = :$param"
                }
            }
            val condition = matched.joinToString(" and ")
            conditions += if (negate) "($column is null or not ($condition))" else condition
        }

        // Every word must be in some field, not all in the same one; a number also finds that id
        group.words.forEachIndexed { w, word ->
            val param = "${prefix}q$w"
            val id = runCatching { convertId(word, desc.idType) }.getOrNull()?.takeIf { it is Number }
            val orParts =
                rootSearchableFields(desc).map { "lower(x.$it) like :$param $LIKE_ESCAPE" } +
                    assoc.predicates.map { "lower(${it.alias}.${it.field}) like :$param $LIKE_ESCAPE" }
            if (orParts.isNotEmpty()) params[param] = "%" + likeEscape(word.lowercase()) + "%"
            if (id != null) params["${param}id"] = id
            val parts = orParts + listOfNotNull(id?.let { "x.${desc.idAttribute} = :${param}id" })
            // Nothing searchable means free text can't match
            conditions += if (parts.isEmpty()) "1 = 0" else "(" + parts.joinToString(" or ") + ")"
        }
        return conditions
    }

    /** What in a search box query can't work as typed, as messages for the person searching. */
    fun searchProblems(
        desc: AdminEntityDescriptor,
        q: String?,
        fields: Collection<String>,
    ): List<String> {
        val problems =
            AdminSearchQuery.unknownFields(q, fields).map { name ->
                // "cust" -> customer: the typed letters, in order
                val close = fields.firstOrNull { (AdminSearchQuery.fuzzyRank(it, name) ?: 2) <= 1 }
                "There's no field \"$name\", so it was searched as text." + (close?.let { " Did you mean $it?" } ?: "")
            }
        val filters = AdminSearchQuery.parseGroups(q, fields).flatMap { it.filters }
        val tooMany =
            listOfNotNull(
                "The search is too long, so only its first terms were searched.".takeIf { AdminSearchQuery.tooManyTerms(q) },
            )
        return problems + tooMany +
            filters
                .mapNotNull { filter ->
                    val attr = desc.detailAttributes.firstOrNull { it.name == filter.field } ?: return@mapNotNull null
                    val ops = allowedOps(attr)
                    when {
                        filter.op !in ops -> {
                            "${filter.field} can't use ${filter.op}; it takes ${ops.joinToString(" ")}."
                        }

                        filter.isNull || isAssociation(attr) || attr.javaType == String::class.java -> {
                            null
                        }

                        AdminSearchQuery.isDate(attr.javaType) -> {
                            if (AdminSearchQuery.dateRange(filter.value, attr.javaType) != null) {
                                null
                            } else {
                                "\"${filter.value}\" isn't a date for ${filter.field}. Try 2026-02-03, 2026-02 or 2026."
                            }
                        }

                        runCatching { filterValue(attr, filter.value) }.getOrNull() != null -> {
                            null
                        }

                        else -> {
                            "\"${filter.value}\" isn't a valid ${filter.field}." +
                                (searchValues(attr)?.let { " Try ${it.joinToString(", ")}." } ?: "")
                        }
                    }
                }.distinct()
    }

    /** The values a filter on [attr] can take, when there are few: enum names, or yes/no. */
    fun searchValues(attr: Attribute<*, *>): List<String>? =
        when {
            attr.javaType.isEnum -> attr.javaType.enumConstants.map { (it as Enum<*>).name.lowercase() }
            attr.javaType == Boolean::class.javaObjectType || attr.javaType == Boolean::class.javaPrimitiveType -> listOf("yes", "no")
            else -> null
        }

    /** [searchValues] for each of [fields] that has them, for the search box's suggestions. */
    fun searchValues(
        desc: AdminEntityDescriptor,
        fields: Collection<String>,
    ): Map<String, List<String>> =
        fields
            .mapNotNull { name ->
                desc.detailAttributes
                    .firstOrNull { it.name == name }
                    ?.let(::searchValues)
                    ?.let { name to it }
            }.toMap()

    /** The operators a filter on [attr] can use: comparisons for numbers and dates, ~ for text and links. */
    fun allowedOps(attr: Attribute<*, *>): Set<String> =
        when {
            attr.javaType == String::class.java || isAssociation(attr) -> {
                setOf("=", "!=", "~")
            }

            AdminSearchQuery.isDate(attr.javaType) || Number::class.java.isAssignableFrom(attr.javaType.kotlin.javaObjectType) -> {
                setOf("=", "!=") + AdminSearchQuery.comparisons
            }

            else -> {
                setOf("=", "!=")
            }
        }

    // The database side of AdminSearchQuery.compare
    private fun rangeCondition(
        column: String,
        op: String,
        start: Any,
        end: Any,
        point: Boolean,
        param: String,
        params: MutableMap<String, Any>,
    ): String {
        // Bind only what the condition uses; an unused parameter is an error
        val s = { ":${param}s".also { params["${param}s"] = start } }
        val e = { ":${param}e".also { params["${param}e"] = end } }
        val belowEnd = { "$column ${if (point) "<=" else "<"} ${e()}" }
        return when (op) {
            ">" -> "not (${belowEnd()})"
            ">=" -> "$column >= ${s()}"
            "<" -> "$column < ${s()}"
            "<=" -> belowEnd()
            else -> "($column >= ${s()} and ${belowEnd()})"
        }
    }

    /** Whether [linked] matches a link [filter]: by id when its value reads as one, else by its label. */
    fun linkMatches(
        linked: Any,
        filter: AdminSearchQuery.Filter,
    ): Boolean {
        val target = registry.getByJavaType(linked.javaClass) ?: return false
        val id = runCatching { convertId(filter.value, target.idType) }.getOrNull()
        return if (id != null) getId(linked) == id else AdminSearchQuery.textRank(linked.toString(), filter) != null
    }

    // Labels come from toString(), which the database can't evaluate: it narrows the linked rows down
    // (see labelPrefilter), and those are ranked by label here. Null when there are too many to rank.
    private fun linkedIdsByLabel(
        target: AdminEntityDescriptor,
        filter: AdminSearchQuery.Filter,
        where: String,
        whereParams: Map<String, Any>,
    ): Map<Any, Int>? {
        val query =
            entityManager
                .createQuery("select t from ${target.jpaName} t where $where", target.javaType)
                .withLinkedRecords(target)
        whereParams.forEach { (name, value) -> query.setParameter(name, value) }
        val candidates = query.setMaxResults(MAX_LABEL_CANDIDATES + 1).resultList
        if (candidates.size > MAX_LABEL_CANDIDATES) return null
        return candidates
            .mapNotNull { row ->
                val rank = AdminSearchQuery.textRank(row.toString(), filter) ?: return@mapNotNull null
                getId(row)?.let { it to rank }
            }.toMap()
    }

    // A label is usually made of the record's text and number fields, id and linked records' names ("2 × Headphones"),
    // so every word searched for (or, for ~, every letter) must be in one of them. Looser than the label match, never
    // stricter, for labels built that way.
    private fun labelPrefilter(
        target: AdminEntityDescriptor,
        parts: List<String>,
        param: String,
    ): Pair<String, Map<String, Any>> {
        val links =
            target.detailAttributes.filter(::isAssociation).mapNotNull { attr ->
                registry.getByJavaType(attr.javaType)?.let { attr.name to it }
            }
        val params = mutableMapOf<String, Any>()
        val where =
            parts
                .mapIndexed { i, part ->
                    val p = ":$param$i"
                    params["$param$i"] = "%${likeEscape(part)}%"
                    val own = labelColumns(target, "t").map { "$it like $p $LIKE_ESCAPE" }
                    val linked =
                        links.map { (name, link) ->
                            val inLink = labelColumns(link, "l$i").joinToString(" or ") { "$it like $p $LIKE_ESCAPE" }
                            "t.$name.${link.idAttribute} in (select l$i.${link.idAttribute} from ${link.jpaName} l$i where $inLink)"
                        }
                    (own + linked).joinToString(" or ", "(", ")")
                }.joinToString(" and ")
                .ifEmpty { "1 = 1" }
        return where to params
    }

    private fun labelColumns(
        desc: AdminEntityDescriptor,
        alias: String,
    ): List<String> {
        val numbers = desc.attributes.filter { Number::class.java.isAssignableFrom(it.javaType.kotlin.javaObjectType) }
        return desc.attributes.filter(::isStringNonLob).map { "lower($alias.${it.name})" } +
            (numbers.map { it.name } + desc.idAttribute).distinct().map { "lower(cast($alias.$it as String))" }
    }

    private fun labelWords(filter: AdminSearchQuery.Filter): List<String> {
        val text = filter.value.lowercase()
        return if (filter.fuzzy) {
            text.filter(Char::isLetterOrDigit).toSet().map(Char::toString)
        } else {
            text.split(Regex("[^\\p{L}\\p{N}]+")).filter(String::isNotEmpty).distinct()
        }
    }

    private fun hasLabelWord(
        target: AdminEntityDescriptor,
        word: String,
    ): Boolean {
        val (where, params) = labelPrefilter(target, listOf(word), "w")
        val query = entityManager.createQuery("select t.${target.idAttribute} from ${target.jpaName} t where $where")
        params.forEach { (name, value) -> query.setParameter(name, value) }
        return query.setMaxResults(1).resultList.isNotEmpty()
    }

    private fun filterValue(
        attr: Attribute<*, *>,
        raw: String,
    ): Any? {
        val type = attr.javaType
        return when {
            isAssociation(attr) -> {
                convertId(raw, registry.getByJavaType(type)!!.idType)
            }

            type == String::class.java -> {
                raw.lowercase()
            }

            type.isEnum -> {
                type.enumConstants.first { (it as Enum<*>).name.equals(raw, ignoreCase = true) }
            }

            // Lists show booleans as Yes/No, so accept those too
            type == Boolean::class.javaObjectType || type == Boolean::class.javaPrimitiveType -> {
                when (raw.lowercase()) {
                    "true", "yes" -> true
                    "false", "no" -> false
                    else -> null
                }
            }

            // A type the search can't read (e.g. an Instant) comes back as the raw text, which can't match it
            else -> {
                convertSimpleValue(attr, raw, isNullable = true)?.takeIf { type.kotlin.javaObjectType.isInstance(it) }
            }
        }
    }

    private fun rootSearchableFields(desc: AdminEntityDescriptor): Set<String> =
        buildSet {
            (desc.attributes + desc.detailAttributes).forEach { attr ->
                if (isStringNonLob(attr)) add(attr.name)
            }
            if (desc.idType == String::class.java) add(desc.idAttribute)
        }

    private fun buildAssocSearch(desc: AdminEntityDescriptor): AssocSearch {
        val predicates = mutableSetOf<AssocPredicate>()
        val joinedAliases = mutableSetOf<String>()
        val joinBuilder = StringBuilder()

        desc.detailAttributes.forEach { attr ->
            when (attr.persistentAttributeType) {
                Attribute.PersistentAttributeType.MANY_TO_ONE,
                Attribute.PersistentAttributeType.ONE_TO_ONE,
                -> {
                    val alias = "j_${attr.name}"
                    if (joinedAliases.add(alias)) {
                        joinBuilder.append(" left join x.${attr.name} $alias")
                    }
                    val targetDesc = registry.getByJavaType(attr.javaType) ?: return@forEach
                    val targetFields =
                        buildSet {
                            targetDesc.detailAttributes.forEach { ta ->
                                if (isStringNonLob(ta)) add(ta.name)
                            }
                            if (targetDesc.idType == String::class.java) add(targetDesc.idAttribute)
                        }
                    targetFields.forEach { field -> predicates += AssocPredicate(alias, field) }
                }

                else -> {
                    Unit
                }
            }
        }

        return AssocSearch(joinClause = joinBuilder.toString(), predicates = predicates)
    }

    private fun isStringNonLob(attr: Attribute<*, *>): Boolean {
        if (attr.javaType != String::class.java) return false
        val annotated = attr.javaMember as? AnnotatedElement
        return annotated?.getAnnotation(Lob::class.java) == null
    }

    // Joins in the rows' linked records, whose names the lists show
    private fun <T> TypedQuery<T>.withLinkedRecords(desc: AdminEntityDescriptor): TypedQuery<T> {
        val links = desc.detailAttributes.filter(::isAssociation)
        if (links.isEmpty()) return this
        @Suppress("UNCHECKED_CAST")
        val graph = entityManager.createEntityGraph(desc.javaType as Class<Any>)
        links.forEach { graph.addAttributeNodes(it.name) }
        return setHint("jakarta.persistence.loadgraph", graph)
    }

    private fun isAssociation(attr: Attribute<*, *>): Boolean =
        attr.persistentAttributeType in
            setOf(
                Attribute.PersistentAttributeType.MANY_TO_ONE,
                Attribute.PersistentAttributeType.ONE_TO_ONE,
            )

    private fun resolveAssociationValue(
        attr: Attribute<*, *>,
        rawValue: String?,
        isOptional: Boolean,
        isNullable: Boolean,
    ): Any? {
        val normalized = rawValue?.trim().orEmpty()
        if (normalized.isEmpty()) {
            if (isOptional || isNullable) return null
            throw IllegalArgumentException("${attr.name} is required.")
        }

        val targetDesc =
            registry
                .getByJavaType(attr.javaType)
                ?: throw IllegalStateException("Unknown association target for ${attr.name}.")

        return findById(targetDesc.entityName, normalized)
            ?: throw IllegalArgumentException("${targetDesc.displayName} \"$normalized\" does not exist.")
    }

    // The edit form posts a local date-time (no offset), read in the server's zone
    private fun parseOffsetDateTime(value: String): OffsetDateTime =
        runCatching { OffsetDateTime.parse(value) }
            .getOrElse { LocalDateTime.parse(value).atZone(ZoneId.systemDefault()).toOffsetDateTime() }

    private fun convertSimpleValue(
        attr: Attribute<*, *>,
        rawValue: String?,
        isNullable: Boolean,
    ): Any? {
        val normalized = rawValue?.trim()
        if (normalized.isNullOrEmpty()) {
            if (attr.javaType == String::class.java) return rawValue ?: ""
            if (isNullable) return null
            throw IllegalArgumentException("${attr.name} is required.")
        }

        return try {
            when (attr.javaType.kotlin) {
                String::class -> rawValue ?: ""
                Int::class -> normalized.toInt()
                Long::class -> normalized.toLong()
                Short::class -> normalized.toShort()
                Byte::class -> normalized.toByte()
                Double::class -> normalized.toDouble()
                Float::class -> normalized.toFloat()
                Boolean::class -> normalized.toBooleanStrict()
                BigDecimal::class -> normalized.toBigDecimal()
                LocalDate::class -> LocalDate.parse(normalized)
                LocalDateTime::class -> LocalDateTime.parse(normalized)
                OffsetDateTime::class -> parseOffsetDateTime(normalized)
                UUID::class -> UUID.fromString(normalized)
                else -> if (attr.javaType.isEnum) enumValue(attr.javaType.kotlin, normalized) else rawValue
            }
        } catch (ex: Exception) {
            throw IllegalArgumentException("Invalid value for ${attr.name}: $rawValue")
        }
    }

    private fun readFieldValue(
        target: Any,
        fieldName: String,
    ): Any? =
        try {
            BeanWrapperImpl(target).getPropertyValue(fieldName)
        } catch (_: Exception) {
            null
        }

    @Suppress("UNCHECKED_CAST")
    private fun enumValue(
        type: KClass<*>,
        rawValue: String,
    ): Any =
        java.lang.Enum.valueOf(
            type.java as Class<out Enum<*>>,
            rawValue,
        )

    private fun Query.applyPaging(
        page: Int,
        size: Int,
    ) {
        if (size <= 0) return
        // Long math so a huge ?page= can't overflow into a negative offset
        firstResult = (page.coerceAtLeast(0).toLong() * size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        maxResults = size
    }

    private fun Query.applySearch(search: SearchParts) {
        search.params.forEach { (name, value) -> setParameter(name, value) }
    }

    private fun convertId(
        value: String,
        idType: Class<*>,
    ): Any =
        when (idType) {
            java.lang.Long::class.java, Long::class.java -> value.toLong()
            java.lang.Integer::class.java, Int::class.java -> value.toInt()
            UUID::class.java -> parseUuidId(value)
            java.lang.String::class.java, String::class.java -> value
            else -> throw UnsupportedOperationException("Unsupported ID type: ${idType.name}")
        }

    private fun parseUuidId(value: String): UUID {
        val id = UUID.fromString(value)
        // UUID.fromString also accepts some noncanonical strings as aliases.
        require(id.toString().equals(value, ignoreCase = true)) { "Invalid UUID: $value" }
        return id
    }
}

internal class AdminRecordNotFoundException(
    val descriptor: AdminEntityDescriptor,
    val idValue: String,
) : IllegalArgumentException("${descriptor.displayName} \"$idValue\" does not exist.")

// LIKE treats % and _ as wildcards; escape them so city=% looks for a literal %
private const val LIKE_ESCAPE = "escape '\\'"

// Linked rows matched by label are ranked in memory, so only this many; more and the database decides
private const val MAX_LABEL_CANDIDATES = 500

private fun likeEscape(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

// What convertSimpleValue reads, besides enums
private val convertibleTypes: Set<KClass<*>> =
    setOf(
        String::class,
        Int::class,
        Long::class,
        Short::class,
        Byte::class,
        Double::class,
        Float::class,
        Boolean::class,
        BigDecimal::class,
        LocalDate::class,
        LocalDateTime::class,
        OffsetDateTime::class,
        UUID::class,
    )

private val temporalSortTypes: Set<Class<*>> =
    setOf(
        LocalDate::class.java,
        LocalDateTime::class.java,
        OffsetDateTime::class.java,
    )

private data class SearchParts(
    val joinClause: String = "",
    val whereClause: String = "",
    val params: Map<String, Any> = emptyMap(),
    // Order for best matches first, when the search has text filters
    val rank: String? = null,
    // Only set on a query that orders by [rank]
    val rankParams: Map<String, Any> = emptyMap(),
)

/** Restricts a listing to rows whose [attribute] points at [parent], e.g. the reviews of one product. */
data class AdminListScope(
    val attribute: String,
    val parent: Any,
)

private data class AssocPredicate(
    val alias: String,
    val field: String,
)

private data class AssocSearch(
    val joinClause: String,
    val predicates: Set<AssocPredicate>,
)

/** One row of an inline table: an existing record ([id]) to update or [delete], or a new one. */
data class AdminInlineRow(
    val inline: AdminInlineRelation,
    val id: String?,
    val delete: Boolean,
    val values: Map<String, String>,
)
