package com.paleblueapps.springadmin.web

import com.paleblueapps.springadmin.annotation.AdminInline
import com.paleblueapps.springadmin.autoconfigure.AdminProperties
import com.paleblueapps.springadmin.core.AdminCrudService
import com.paleblueapps.springadmin.core.AdminEntityDescriptor
import com.paleblueapps.springadmin.core.AdminEntityRegistry
import com.paleblueapps.springadmin.core.AdminInlineRow
import com.paleblueapps.springadmin.core.AdminListScope
import com.paleblueapps.springadmin.core.AdminRecordNotFoundException
import com.paleblueapps.springadmin.core.AdminSearchQuery
import com.paleblueapps.springadmin.core.DataPage
import com.paleblueapps.springadmin.core.PaginationInfo
import jakarta.persistence.Column
import jakarta.persistence.JoinColumn
import jakarta.persistence.Lob
import jakarta.persistence.ManyToMany
import jakarta.persistence.OneToMany
import jakarta.persistence.PersistenceException
import jakarta.persistence.metamodel.Attribute
import org.springframework.beans.BeanWrapperImpl
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import org.springframework.web.util.UriUtils
import java.math.BigDecimal
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@Controller
// Without a trailing slash, as in AdminProperties
@RequestMapping(path = ["#{'\${spring.data.admin.base-path:/admin}'.replaceAll('/+$', '')}"])
class AdminEntityController(
    private val crud: AdminCrudService,
    private val registry: AdminEntityRegistry,
    private val props: AdminProperties,
) {
    // region: List endpoint helpers
    private fun getDescriptorOr404(entity: String): AdminEntityDescriptor =
        registry.get(entity)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)

    private fun computePageSize(requested: Int): Int =
        if (requested <= 0) props.pagination.defaultSize else requested.coerceAtMost(props.pagination.maxSize)

    // Plain columns, then links to other records (shown by their label), then computed fields
    private fun extractAttributeTitlesForList(entityDesc: AdminEntityDescriptor): List<String> =
        entityDesc.attributes.map { it.name } + associationColumns(entityDesc, null) + entityDesc.computedFields.keys

    private fun buildRows(
        attributeTitles: List<String>,
        content: List<Any>,
        desc: AdminEntityDescriptor,
    ): List<List<Any?>> =
        content.map { entityObj ->
            attributeTitles.map { attribute -> displayValue(readAttributeValue(entityObj, attribute, desc)) }
        }

    private fun buildRowIds(content: List<Any>): List<Any?> = content.map { crud.getId(it) }

    private fun pageSizeOptions(): List<Int> = listOf(10, 25, 50, 100, 200).filter { it <= props.pagination.maxSize }

    private fun addCommonUiContext(model: Model) {
        model.addAttribute("title", props.ui.title)
        model.addAttribute("logoUrl", props.ui.logoUrl)
        model.addAttribute("basePath", props.basePath)
        model.addAttribute("entities", registry.all())
        model.addAttribute("labels", AdminLabels)
    }

    // endregion
    @GetMapping("{entity}")
    fun list(
        @PathVariable entity: String,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "-1") size: Int,
        @RequestParam(required = false) sort: String?,
        @RequestParam(required = false) dir: String?,
        @RequestParam(required = false) q: String?,
        model: Model,
    ): String {
        val desc = getDescriptorOr404(entity)
        val attributeTitles = extractAttributeTitlesForList(desc)
        val pageSize = computePageSize(size)
        val data = crud.list(entity, page, pageSize, sort, dir, q)
        val rows = buildRows(attributeTitles, data.content, desc)
        val rowIds = buildRowIds(data.content)
        val paginationInfo = PaginationInfo.from(data)

        addCommonUiContext(model)
        model.addAttribute("descriptor", desc)
        model.addAttribute("attributeTitles", attributeTitles)
        model.addAttribute("cellLinks", buildCellLinks(attributeTitles, data.content))
        // The database sorts plain columns; a link column would sort by id, not the label shown
        model.addAttribute("sortableColumns", desc.attributes.map { it.name }.toSet())
        model.addAttribute("data", data)
        model.addAttribute("rows", rows)
        model.addAttribute("rowIds", rowIds)
        model.addAttribute("pagination", paginationInfo)
        model.addAttribute("sort", sort)
        model.addAttribute("dir", dir)
        model.addAttribute("q", q)
        val searchFields = crud.filterableFields(desc)
        model.addAttribute("searchFields", searchFields)
        model.addAttribute("searchValues", crud.searchValues(desc, searchFields))
        model.addAttribute("searchProblems", crud.searchProblems(desc, q, searchFields))
        model.addAttribute("size", pageSize)
        model.addAttribute("pageSizes", pageSizeOptions())
        model.addAttribute("selectedAction", "")

        return "sda/entity-list"
    }

    // _popup: the add form opened from another form's "+ Add" link, like Django's add-another popup
    // Matches for a linked-record field as it's typed in, like Django's autocomplete: ?term=wire&page=0.
    // The term searches like the list's search box; labels are the records' toString().
    @GetMapping("_autocomplete/{entity}")
    @ResponseBody
    fun autocomplete(
        @PathVariable entity: String,
        @RequestParam(defaultValue = "") term: String,
        @RequestParam(defaultValue = "0") page: Int,
    ): Map<String, Any> {
        getDescriptorOr404(entity)
        val size = 20
        val found = crud.list(entity, page.coerceIn(0, 10_000), size, q = term.takeIf { it.isNotBlank() })
        return mapOf(
            "results" to found.content.map { mapOf("id" to crud.getId(it)?.toString(), "label" to it.toString()) },
            "more" to ((found.page + 1L) * size < found.totalElements),
        )
    }

    @GetMapping("{entity}/new")
    fun createForm(
        @PathVariable entity: String,
        @RequestParam("_popup", required = false) popup: String?,
        model: Model,
    ): String {
        val desc = getDescriptorOr404(entity)

        addCommonUiContext(model)
        model.addAttribute("popup", popup != null)
        addEntityFormContext(
            model = model,
            desc = desc,
            editFields = buildEditFields(desc = desc, found = null, createMode = true),
            collectionTables = emptyList(),
            inlines = buildInlineForms(desc, null),
            pageLabel = "New",
            formAction = "${props.basePath}/${desc.entityName}",
            submitLabel = "Create",
            showDelete = false,
            showRelations = false,
            id = null,
        )

        return "sda/entity-detail"
    }

    @PostMapping("{entity}")
    fun create(
        @PathVariable entity: String,
        @RequestParam params: MultiValueMap<String, String>,
        redirectAttributes: RedirectAttributes,
        model: Model,
    ): String {
        val desc = getDescriptorOr404(entity)
        val popup = params.containsKey("_popup")
        val newUrl = "${props.basePath}/${desc.entityName}/new" + if (popup) "?_popup=1" else ""

        return try {
            val values = lastValues(params)
            val created = crud.saveWithInlines(entity, null, parentValues(desc, values), inlineRows(desc, values))
            val createdId =
                crud.getId(created)?.toString()
                    ?: throw IllegalStateException("Could not determine the new ${desc.displayName} identifier.")
            if (popup) {
                // Hands the new record to the form that opened the popup, which selects it
                model.addAttribute("createdId", createdId)
                model.addAttribute("createdLabel", created.toString())
                return "sda/popup-response"
            }
            redirectAttributes.addFlashAttribute(
                "message",
                "The ${desc.displayName} \"$createdId\" was created successfully.",
            )
            "redirect:${props.basePath}/${desc.entityName}/$createdId"
        } catch (ex: IllegalArgumentException) {
            redirectAttributes.addFlashAttribute("error", ex.message ?: "Could not create ${desc.displayName}.")
            "redirect:$newUrl"
        } catch (ex: IllegalStateException) {
            redirectAttributes.addFlashAttribute("error", ex.message ?: "Could not create ${desc.displayName}.")
            "redirect:$newUrl"
        } catch (ex: PersistenceException) {
            redirectAttributes.addFlashAttribute("error", "Could not create ${desc.displayName}: ${databaseReason(ex)}")
            "redirect:$newUrl"
        }
    }

    @PostMapping("{entity}/actions")
    fun listAction(
        @PathVariable entity: String,
        @RequestParam(required = false) action: String?,
        @RequestParam(name = "selectedIds", required = false) selectedIds: List<String>?,
        @RequestParam(defaultValue = "false") selectAllMatching: Boolean,
        @RequestParam(required = false) sort: String?,
        @RequestParam(required = false) dir: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) parentEntity: String?,
        @RequestParam(required = false) parentId: String?,
        @RequestParam(required = false) rel: String?,
        redirectAttributes: RedirectAttributes,
    ): String {
        val desc = getDescriptorOr404(entity)
        // "Select all" on a linked records list: only the rows pointing at that parent
        val scope =
            if (selectAllMatching && parentEntity != null) {
                val parentDesc = getDescriptorOr404(parentEntity)
                val relation = rel?.let { relationOf(parentDesc, it) }?.takeIf { it.source == desc }
                val parent = parentId?.let { crud.findById(parentEntity, it) }
                if (relation == null || parent == null) throw ResponseStatusException(HttpStatus.NOT_FOUND)
                AdminListScope(relation.attribute, parent)
            } else {
                null
            }
        val ids = resolveSelectedIds(entity, selectedIds, selectAllMatching, sort, dir, q, scope)

        if (action.isNullOrBlank()) {
            redirectAttributes.addFlashAttribute("error", "Please choose an action.")
            return "redirect:${props.basePath}/${desc.entityName}"
        }

        if (ids.isEmpty()) {
            redirectAttributes.addFlashAttribute(
                "error",
                "Items must be selected in order to perform actions on them. No items have been changed.",
            )
            return "redirect:${props.basePath}/${desc.entityName}"
        }

        return when (action) {
            "delete" -> {
                redirectAttributes.addFlashAttribute("selectedIds", ids)
                "redirect:${props.basePath}/${desc.entityName}/delete"
            }

            else -> {
                redirectAttributes.addFlashAttribute("error", "Unknown action: $action")
                "redirect:${props.basePath}/${desc.entityName}"
            }
        }
    }

    @GetMapping("{entity}/delete")
    fun bulkDeleteConfirmation(
        @PathVariable entity: String,
        model: Model,
    ): String {
        val desc = getDescriptorOr404(entity)
        val ids =
            (model.asMap()["selectedIds"] as? List<*>)
                .orEmpty()
                .filterIsInstance<String>()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
        if (ids.isEmpty()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "No items selected for deletion")
        }

        val found = crud.findAllByIds(entity, ids)
        if (found.isEmpty()) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        }
        // Name the first ones; "select all" can pick thousands
        val objects = found.take(MAX_DELETE_NAMES).map { mapOf("id" to crud.getId(it)?.toString(), "label" to it.toString()) }

        addCommonUiContext(model)
        model.addAttribute("descriptor", desc)
        // One id per line, URL-encoded so an id can't hold a line break of its own
        model.addAttribute("selection", found.joinToString("\n") { URLEncoder.encode(crud.getId(it).toString(), Charsets.UTF_8) })
        model.addAttribute("deleteObjects", objects)
        model.addAttribute("deleteCount", found.size)

        return "sda/entity-delete-bulk"
    }

    @PostMapping("{entity}/delete")
    fun bulkDelete(
        @PathVariable entity: String,
        @RequestParam(name = "selectedIds", required = false) selectedIds: List<String>?,
        // The confirmation page's ids, one URL-encoded id per line
        @RequestParam(required = false) selection: String?,
        redirectAttributes: RedirectAttributes,
    ): String {
        val desc = getDescriptorOr404(entity)
        val ids =
            (selectedIds.orEmpty() + selection?.lines().orEmpty().map { URLDecoder.decode(it, Charsets.UTF_8) })
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()

        if (ids.isEmpty()) {
            redirectAttributes.addFlashAttribute(
                "error",
                "Items must be selected in order to perform actions on them. No items have been changed.",
            )
            return "redirect:${props.basePath}/${desc.entityName}"
        }

        return try {
            val deletedCount = crud.deleteAllByIds(entity, ids)
            val missingCount = ids.size - deletedCount
            redirectAttributes.addFlashAttribute("message", buildBulkDeleteMessage(desc.displayName, deletedCount, missingCount))
            "redirect:${props.basePath}/${desc.entityName}"
        } catch (ex: Exception) {
            redirectAttributes.addFlashAttribute(
                "error",
                "Could not delete the selected ${desc.displayName.lowercase()} records. Remove related records first and try again.",
            )
            redirectAttributes.addFlashAttribute("selectedIds", ids)
            "redirect:${props.basePath}/${desc.entityName}/delete"
        }
    }

    @GetMapping("{entity}/{id}")
    fun detail(
        @PathVariable entity: String,
        @PathVariable id: String,
        model: Model,
    ): String {
        val desc = getDescriptorOr404(entity)
        val found = crud.findById(entity, id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val collectionTables = buildCollectionPreviews(desc, found)
        val editFields = buildEditFields(desc = desc, found = found, createMode = false)

        addCommonUiContext(model)
        addEntityFormContext(
            model = model,
            desc = desc,
            editFields = editFields,
            collectionTables = collectionTables,
            inlines = buildInlineForms(desc, found),
            pageLabel = id,
            formAction = "${props.basePath}/${desc.entityName}/$id",
            submitLabel = "Save",
            showDelete = true,
            showRelations = true,
            id = id,
        )
        model.addAttribute("objectLabel", found.toString())

        return "sda/entity-detail"
    }

    @PostMapping("{entity}/{id}")
    fun update(
        @PathVariable entity: String,
        @PathVariable id: String,
        @RequestParam params: MultiValueMap<String, String>,
        redirectAttributes: RedirectAttributes,
    ): String {
        val desc = getDescriptorOr404(entity)

        return try {
            val values = lastValues(params)
            crud.saveWithInlines(entity, id, parentValues(desc, values), inlineRows(desc, values))
            redirectAttributes.addFlashAttribute("message", "The ${desc.displayName} \"$id\" was saved successfully.")
            "redirect:${props.basePath}/${desc.entityName}/$id"
        } catch (ex: IllegalArgumentException) {
            redirectAttributes.addFlashAttribute("error", ex.message ?: "Could not save ${desc.displayName} \"$id\".")
            if (ex is AdminRecordNotFoundException && ex.descriptor == desc && ex.idValue == id) {
                return "redirect:${props.basePath}/${desc.entityName}"
            }
            "redirect:${props.basePath}/${desc.entityName}/$id"
        } catch (ex: IllegalStateException) {
            // e.g. an inline row of an entity that can't be created (no primary constructor)
            redirectAttributes.addFlashAttribute("error", ex.message ?: "Could not save ${desc.displayName} \"$id\".")
            "redirect:${props.basePath}/${desc.entityName}/$id"
        } catch (ex: PersistenceException) {
            redirectAttributes.addFlashAttribute("error", "Could not save ${desc.displayName} \"$id\": ${databaseReason(ex)}")
            "redirect:${props.basePath}/${desc.entityName}/$id"
        }
    }

    @GetMapping("{entity}/{id}/delete")
    fun deleteConfirmation(
        @PathVariable entity: String,
        @PathVariable id: String,
        model: Model,
    ): String {
        val desc = getDescriptorOr404(entity)
        val found = crud.findById(entity, id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)

        addCommonUiContext(model)
        model.addAttribute("descriptor", desc)
        model.addAttribute("id", id)
        model.addAttribute("deleteObjectLabel", found.toString())

        return "sda/entity-delete"
    }

    @PostMapping("{entity}/{id}/delete")
    fun delete(
        @PathVariable entity: String,
        @PathVariable id: String,
        redirectAttributes: RedirectAttributes,
    ): String {
        val desc = getDescriptorOr404(entity)

        return try {
            val deleted = crud.deleteById(entity, id)
            if (deleted) {
                redirectAttributes.addFlashAttribute("message", "The ${desc.displayName} \"$id\" was deleted successfully.")
            } else {
                redirectAttributes.addFlashAttribute("error", "The ${desc.displayName} \"$id\" no longer exists.")
            }
            "redirect:${props.basePath}/${desc.entityName}"
        } catch (ex: Exception) {
            redirectAttributes.addFlashAttribute(
                "error",
                "Could not delete ${desc.displayName} \"$id\". Remove related records first and try again.",
            )
            "redirect:${props.basePath}/${desc.entityName}/$id/delete"
        }
    }

    // [exclude] skips fields. Linked records are searched as you type (see autocomplete), so only the chosen one's label is loaded.
    private fun buildEditFields(
        desc: AdminEntityDescriptor,
        found: Any?,
        createMode: Boolean,
        exclude: Set<String> = emptySet(),
    ): List<Map<String, Any?>> {
        val standardFields =
            desc.detailAttributes
                .filterNot { createMode && desc.idGenerated && it.name == desc.idAttribute }
                .filterNot { it.name in exclude }
                .map { attr ->
                    val value = found?.let { readFieldValue(it, attr.name) }
                    val relationDesc = if (isAssociation(attr)) registry.getByJavaType(attr.javaType) else null
                    mapOf(
                        "name" to attr.name,
                        "label" to AdminLabels.of(attr.name),
                        "inputType" to inputTypeFor(attr),
                        "value" to if (value != null && crud.isJson(attr)) crud.formatJson(desc, attr, value) else formatValue(attr, value),
                        "required" to isFieldRequired(attr, desc, createMode),
                        "readonly" to ((!createMode && attr.name == desc.idAttribute) || !crud.isEditable(attr)),
                        "relation" to (relationDesc != null),
                        "relationValue" to relationValue(relationDesc, value),
                        "relationLabel" to value?.takeIf { relationDesc != null }?.toString(),
                        "relationEntityName" to relationDesc?.entityName,
                    )
                }

        val computedFields =
            desc.computedFields.filterKeys { it !in exclude }.map { (name, method) ->
                val value =
                    try {
                        found?.let { method.invoke(it) }
                    } catch (ex: Exception) {
                        null
                    }
                mapOf(
                    "name" to name,
                    "label" to AdminLabels.of(name),
                    "inputType" to "text",
                    "value" to value?.toString(),
                    "required" to false,
                    "readonly" to true,
                    "relation" to false,
                    "relationValue" to null,
                    "relationLabel" to null,
                    "relationEntityName" to null,
                )
            }

        return standardFields + computedFields
    }

    private fun addEntityFormContext(
        model: Model,
        desc: AdminEntityDescriptor,
        editFields: List<Map<String, Any?>>,
        collectionTables: List<Map<String, Any?>>,
        inlines: List<Map<String, Any?>>,
        pageLabel: String,
        formAction: String,
        submitLabel: String,
        showDelete: Boolean,
        showRelations: Boolean,
        id: String?,
    ) {
        model.addAttribute("descriptor", desc)
        model.addAttribute("editFields", editFields)
        model.addAttribute("collectionTables", collectionTables)
        model.addAttribute("inlines", inlines)
        model.addAttribute("pageLabel", pageLabel)
        model.addAttribute("formAction", formAction)
        model.addAttribute("submitLabel", submitLabel)
        model.addAttribute("showDelete", showDelete)
        model.addAttribute("showRelations", showRelations)
        model.addAttribute("id", id)
    }

    private fun relationValue(
        relationDesc: AdminEntityDescriptor?,
        value: Any?,
    ): String? =
        if (relationDesc != null) {
            value?.let { crud.getId(it)?.toString() }
        } else {
            null
        }

    private fun isFieldRequired(
        attr: Attribute<*, *>,
        desc: AdminEntityDescriptor,
        createMode: Boolean,
    ): Boolean =
        when {
            attr.name == desc.idAttribute -> createMode && !desc.idGenerated
            else -> isRequired(attr)
        }

    private fun buildCollectionPreviews(
        desc: AdminEntityDescriptor,
        found: Any,
    ): List<Map<String, Any?>> {
        val maxRows = props.pagination.defaultSize
        val declared =
            found.javaClass.declaredFields
                .filter { field ->
                    // Inline collections are edited in the form above instead
                    (field.isAnnotationPresent(OneToMany::class.java) || field.isAnnotationPresent(ManyToMany::class.java)) &&
                        !field.isAnnotationPresent(AdminInline::class.java)
                }.mapNotNull { field ->
                    try {
                        // A mappedBy collection is counted and previewed in the database, not loaded whole
                        val mapped = registry.mappedCollection(desc, field.name)
                        val items: List<Any>
                        val total: Long
                        if (mapped != null) {
                            items = crud.listReferencing(mapped, found, maxRows)
                            total = crud.countReferencing(mapped, found)
                        } else {
                            field.isAccessible = true
                            val all = (field.get(found) as? Iterable<*>)?.filterNotNull().orEmpty()
                            items = all.take(maxRows)
                            total = all.size.toLong()
                        }
                        val targetDesc = mapped?.source ?: items.firstOrNull()?.let { registry.getByJavaType(it.javaClass) }
                        collectionPreview(
                            name = field.name,
                            title = field.name,
                            subtitle = "/ " + (targetDesc?.displayName ?: field.name),
                            targetDesc = targetDesc,
                            backReference = mappedByOf(field),
                            items = items,
                            totalCount = total,
                            maxRows = maxRows,
                        )
                    } catch (_: Exception) {
                        null // ignore individual relation failures
                    }
                }

        val inverse =
            registry.inverseRelations(desc).mapNotNull { relation ->
                try {
                    val items = crud.listReferencing(relation, found, maxRows)
                    val total = crud.countReferencing(relation, found)
                    collectionPreview(
                        name = relation.key,
                        title = relation.source.displayName,
                        subtitle = "· " + relation.attribute,
                        targetDesc = relation.source,
                        backReference = relation.attribute,
                        items = items,
                        totalCount = total,
                        maxRows = maxRows,
                    )
                } catch (_: Exception) {
                    null
                }
            }

        return declared + inverse
    }

    private fun collectionPreview(
        name: String,
        title: String,
        subtitle: String,
        targetDesc: AdminEntityDescriptor?,
        backReference: String?,
        items: List<Any>,
        totalCount: Long,
        maxRows: Int,
    ): Map<String, Any?> {
        val attributeTitles: List<String> =
            targetDesc?.let { it.attributes.map { a -> a.name } + associationColumns(it, backReference) } ?: emptyList()
        return mapOf(
            "name" to name,
            "title" to title,
            "subtitle" to subtitle,
            "targetEntity" to (targetDesc?.entityName ?: ""),
            "targetDisplayName" to (targetDesc?.displayName ?: name),
            "attributeTitles" to attributeTitles,
            "rows" to items.map { elem -> attributeTitles.map { displayValue(readPropertyValue(elem, it)) } },
            "cellLinks" to buildCellLinks(attributeTitles, items),
            "rowIds" to items.map { crud.getId(it) },
            "totalCount" to totalCount,
            "limited" to (totalCount > items.size),
            "previewLimit" to maxRows,
        )
    }

    // Singular associations (e.g. UserRole.role) shown as columns, minus the one pointing back at the parent.
    private fun associationColumns(
        desc: AdminEntityDescriptor,
        backReference: String?,
    ): List<String> = desc.detailAttributes.filter { isAssociation(it) && it.name != backReference }.map { it.name }

    // Per-cell link to the referenced entity's detail page, or null for plain values.
    private fun buildCellLinks(
        attributeTitles: List<String>,
        items: List<Any>,
    ): List<List<String?>> =
        items.map { elem ->
            attributeTitles.map { attr ->
                val value = readPropertyValue(elem, attr) ?: return@map null
                val valueDesc = registry.getByJavaType(value.javaClass) ?: return@map null
                crud.getId(value)?.let {
                    "${props.basePath}/${valueDesc.entityName}/" + UriUtils.encodePathSegment(it.toString(), Charsets.UTF_8)
                }
            }
        }

    private fun mappedByOf(field: java.lang.reflect.Field): String? =
        (field.getAnnotation(OneToMany::class.java)?.mappedBy ?: field.getAnnotation(ManyToMany::class.java)?.mappedBy)
            ?.takeIf { it.isNotBlank() }

    // Table cells only: dates without the ISO "T" and seconds noise. Sorting uses the raw values.
    private fun displayValue(value: Any?): Any? =
        when (value) {
            is LocalDateTime -> value.format(CELL_DATE_TIME)
            is OffsetDateTime -> value.format(CELL_DATE_TIME)
            else -> value
        }

    private fun readFieldValue(
        target: Any,
        fieldName: String,
    ): Any? = readPropertyValue(target, fieldName)

    private fun readAttributeValue(
        target: Any,
        attributeName: String,
        desc: AdminEntityDescriptor,
    ): Any? {
        val computedMethod = desc.computedFields[attributeName]
        return if (computedMethod != null) {
            try {
                computedMethod.invoke(target)
            } catch (_: Exception) {
                null
            }
        } else {
            readPropertyValue(target, attributeName)
        }
    }

    private fun readPropertyValue(
        target: Any,
        propertyName: String,
    ): Any? =
        try {
            BeanWrapperImpl(target).getPropertyValue(propertyName)
        } catch (_: Exception) {
            null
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

    private fun isAssociation(attr: Attribute<*, *>): Boolean =
        attr.persistentAttributeType in
            setOf(
                Attribute.PersistentAttributeType.MANY_TO_ONE,
                Attribute.PersistentAttributeType.ONE_TO_ONE,
            )

    private fun isRequired(attr: Attribute<*, *>): Boolean {
        // Not null doesn't mean not blank: an empty text is a value, and is saved as one unless it's @NotBlank
        if (attr.javaType == String::class.java) return crud.isNotBlank(attr)
        val annotated = attr.javaMember as? java.lang.reflect.AnnotatedElement ?: return false
        val column = annotated.getAnnotation(Column::class.java)
        val joinColumn = annotated.getAnnotation(JoinColumn::class.java)
        return when {
            joinColumn != null -> !joinColumn.nullable
            column != null -> !column.nullable
            attr.javaType.isPrimitive -> true
            else -> false
        }
    }

    private fun inputTypeFor(attr: Attribute<*, *>): String =
        if (isTextArea(attr) || crud.isJson(attr)) {
            "textarea"
        } else {
            when (attr.javaType) {
                Int::class.java,
                java.lang.Integer::class.java,
                Long::class.java,
                java.lang.Long::class.java,
                Short::class.java,
                java.lang.Short::class.java,
                Double::class.java,
                java.lang.Double::class.java,
                Float::class.java,
                java.lang.Float::class.java,
                -> "number"

                LocalDate::class.java -> "date"

                LocalDateTime::class.java, OffsetDateTime::class.java -> "datetime-local"

                java.lang.Boolean::class.java, Boolean::class.java -> "checkbox"

                else -> "text"
            }
        }

    // Checkboxes and optional selects post a hidden fallback first, so the real control's value is the last one
    // What the database refused, e.g. "UNIQUE constraint failed: order_items.order_id, order_items.product_id"
    private fun databaseReason(ex: Exception): String =
        generateSequence(ex as Throwable) { it.cause }
            .last()
            .message
            ?.substringAfterLast("(")
            ?.removeSuffix(")")
            ?: "the database refused the change."

    private fun lastValues(params: MultiValueMap<String, String>): Map<String, String> = params.mapValues { it.value.last() }

    // The record's own fields, by name, so a field called `_code` is kept; inline rows (items-0-product)
    // and markers (_popup, _csrf) are left out
    private fun parentValues(
        desc: AdminEntityDescriptor,
        values: Map<String, String>,
    ): Map<String, String> {
        val names = desc.detailAttributes.map { it.name }.toSet()
        return values.filterKeys { it in names }
    }

    // Rows of each inline table, posted as items-0-product, with items-0-_id and items-0-_delete
    private fun inlineRows(
        desc: AdminEntityDescriptor,
        values: Map<String, String>,
    ): List<AdminInlineRow> =
        registry.inlines(desc).flatMap { inline ->
            val prefix = inline.name + "-"
            values.keys
                .filter { it.startsWith(prefix) }
                .mapNotNull { it.removePrefix(prefix).substringBefore("-").toIntOrNull() }
                .distinct()
                .sorted()
                .mapNotNull { i ->
                    val fields = values.filterKeys { it.startsWith("$prefix$i-") }.mapKeys { it.key.removePrefix("$prefix$i-") }
                    val id = fields["_id"]?.takeIf { it.isNotBlank() }
                    val names =
                        inline.relation.source.detailAttributes
                            .map { it.name }
                            .toSet() - inline.relation.attribute
                    val rowValues = fields.filterKeys { it in names }
                    // A blank row left alone is skipped, like Django's unchanged extra forms
                    // ("false" is blank only for an unticked checkbox, not typed into a text field)
                    val checkboxes =
                        inline.relation.source.detailAttributes
                            .filter { it.javaType == Boolean::class.javaObjectType || it.javaType == Boolean::class.javaPrimitiveType }
                            .map { it.name }
                    val blank = rowValues.all { (name, value) -> value.isBlank() || (name in checkboxes && value == "false") }
                    if (id == null && blank) return@mapNotNull null
                    AdminInlineRow(inline, id, fields["_delete"] == "true", rowValues)
                }
        }

    // Each inline table: its columns, the record's rows, and blank rows for new ones
    private fun buildInlineForms(
        desc: AdminEntityDescriptor,
        found: Any?,
    ): List<Map<String, Any?>> =
        registry.inlines(desc).map { inline ->
            val child = inline.relation.source

            // The link back to this record is implied, a generated id isn't typed in, and computed values can't be edited.
            val exclude =
                setOf(inline.relation.attribute) + child.computedFields.keys +
                    listOfNotNull(child.idAttribute.takeIf { child.idGenerated })

            fun fields(row: Any?) = buildEditFields(child, row, createMode = row == null, exclude = exclude)
            val blank = fields(null)
            val existing = found?.let { crud.listReferencing(inline.relation, it) }.orEmpty()
            mapOf(
                "prefix" to inline.name,
                "title" to AdminLabels.of(inline.name),
                // "Order item", in "+ Add another Order item"
                "itemName" to AdminLabels.of(child.entityName).let { it.first() + it.drop(1).lowercase() },
                "columns" to blank,
                "rows" to
                    existing.map { mapOf("id" to crud.getId(it)?.toString(), "fields" to fields(it)) } +
                    List(inline.extra) { mapOf("id" to null, "fields" to blank) },
                "blank" to blank,
            )
        }

    private fun inputDateTime(value: LocalDateTime): String = value.truncatedTo(ChronoUnit.MILLIS).toString()

    private fun formatValue(
        attr: Attribute<*, *>,
        value: Any?,
    ): String? =
        // datetime-local takes at most millisecond precision and has no offset, so offsets show in the server's zone
        when (value) {
            null -> null
            is LocalDate -> value.toString()
            is LocalDateTime -> inputDateTime(value)
            is OffsetDateTime -> inputDateTime(value.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime())
            is Boolean -> value.toString()
            else -> if (isAssociation(attr)) null else value.toString()
        }

    private fun isTextArea(attr: Attribute<*, *>): Boolean {
        val annotated = attr.javaMember as? java.lang.reflect.AnnotatedElement ?: return false
        val column = annotated.getAnnotation(Column::class.java)
        return annotated.getAnnotation(Lob::class.java) != null ||
            column
                ?.columnDefinition
                ?.contains("TEXT", ignoreCase = true) == true
    }

    private fun buildBulkDeleteMessage(
        displayName: String,
        deletedCount: Int,
        missingCount: Int,
    ): String {
        val deletedPart =
            when (deletedCount) {
                0 -> "No ${displayName.lowercase()} records were deleted"
                1 -> "Successfully deleted 1 $displayName"
                else -> "Successfully deleted $deletedCount ${displayName.lowercase()} records"
            }

        return if (missingCount > 0) {
            "$deletedPart. $missingCount selected record(s) no longer existed."
        } else {
            "$deletedPart."
        }
    }

    private fun resolveSelectedIds(
        entity: String,
        selectedIds: List<String>?,
        selectAllMatching: Boolean,
        sort: String?,
        dir: String?,
        q: String?,
        scope: AdminListScope? = null,
    ): List<String> =
        if (selectAllMatching) {
            crud.listIds(entity, sort, dir, q, scope).distinct()
        } else {
            selectedIds
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.distinct()
                .orEmpty()
        }

    // Paginated and searchable view for collection relations from an entity detail page
    @GetMapping("{entity}/{id}/rel/{rel}")
    fun relationList(
        @PathVariable entity: String,
        @PathVariable id: String,
        @PathVariable rel: String,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "-1") size: Int,
        @RequestParam(required = false) sort: String?,
        @RequestParam(required = false) dir: String?,
        @RequestParam(required = false) q: String?,
        model: Model,
    ): String {
        val parentDesc = getDescriptorOr404(entity)
        val parent = crud.findById(entity, id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val pageSize = computePageSize(size)

        val inverse = relationOf(parentDesc, rel)
        // Rows pointing at the parent can be many, so page them in the database when the sort allows it.
        // ponytail: sorting by a linked or computed column still loads every row; move it into the query if that gets slow
        val pageInDb = inverse != null && (sort.isNullOrBlank() || inverse.source.attributes.any { it.name == sort })
        val items =
            when {
                pageInDb -> emptyList()
                inverse != null -> crud.listReferencing(inverse, parent)
                else -> loadRelationItems(parent, rel)
            }
        val targetDesc = inverse?.source ?: determineTargetDescriptor(items)
        val backReference =
            inverse?.attribute
                ?: generateSequence<Class<*>>(parent.javaClass) { it.superclass }
                    .firstNotNullOfOrNull { cls -> cls.declaredFields.find { it.name == rel } }
                    ?.let(::mappedByOf)
        val attributeTitles =
            targetDesc.attributes.map { it.name } + associationColumns(targetDesc, backReference) + targetDesc.computedFields.keys

        val dataPage: DataPage<Any>
        // Paged in the database: "select all" sends the parent instead of every id, which can be many
        val allRowIds: List<Any?>?
        if (pageInDb) {
            val scope = AdminListScope(inverse!!.attribute, parent)
            // No sort: the search ranks best matches first, else id order keeps pages stable
            val dbSort = sort?.takeIf { it.isNotBlank() }
            dataPage = crud.list(targetDesc.entityName, page, pageSize, dbSort, dir, q, scope)
            allRowIds = null
        } else {
            val filtered = filterItems(items, attributeTitles, q, targetDesc)
            val sorted = sortItems(filtered, sort, dir, attributeTitles, targetDesc)
            dataPage = paginate(sorted, page, pageSize)
            allRowIds = buildRowIds(sorted)
        }
        val rows = buildRows(attributeTitles, dataPage.content, targetDesc)
        val rowIds = buildRowIds(dataPage.content)
        val cellLinks = buildCellLinks(attributeTitles, dataPage.content)

        val listBaseUrl = props.basePath + "/" + parentDesc.entityName + "/" + id + "/rel/" + rel
        val paginationInfo = PaginationInfo.from(dataPage)

        addCommonUiContext(model)
        model.addAttribute("parentDescriptor", parentDesc)
        model.addAttribute("parentId", id)
        model.addAttribute("parentLabel", parent.toString())
        model.addAttribute("descriptor", targetDesc)
        model.addAttribute("relName", inverse?.attribute ?: rel)
        model.addAttribute("relKey", rel)
        model.addAttribute("cellLinks", cellLinks)
        model.addAttribute("attributeTitles", attributeTitles)
        model.addAttribute("rows", rows)
        model.addAttribute("rowIds", rowIds)
        model.addAttribute("allRowIds", allRowIds)
        model.addAttribute("pagination", paginationInfo)
        model.addAttribute("listBaseUrl", listBaseUrl)
        model.addAttribute("sort", sort)
        model.addAttribute("dir", dir)
        model.addAttribute("q", q)
        // The same fields the database search uses, so both paths and the messages agree
        val searchFields = crud.filterableFields(targetDesc)
        model.addAttribute("searchFields", searchFields)
        model.addAttribute("searchValues", crud.searchValues(targetDesc, searchFields))
        model.addAttribute("searchProblems", crud.searchProblems(targetDesc, q, searchFields))
        model.addAttribute("size", pageSize)
        model.addAttribute("pageSizes", pageSizeOptions())

        return "sda/relation-list"
    }

    private fun loadRelationItems(
        parent: Any,
        rel: String,
    ): List<Any> {
        val raw =
            readPropertyValue(parent, rel)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown relation: $rel")
        return when (raw) {
            is Iterable<*> -> raw.filterNotNull().map { it as Any }
            else -> emptyList()
        }
    }

    // A linked records list: other entities' links to [parentDesc], or its own mappedBy collection
    private fun relationOf(
        parentDesc: AdminEntityDescriptor,
        rel: String,
    ) = registry.inverseRelations(parentDesc).find { it.key == rel } ?: registry.mappedCollection(parentDesc, rel)

    private fun determineTargetDescriptor(items: List<Any>) =
        items.firstOrNull()?.let { registry.getByJavaType(it.javaClass) }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Empty or unknown relation type")

    private fun filterItems(
        items: List<Any>,
        attributeTitles: List<String>,
        q: String?,
        desc: AdminEntityDescriptor,
    ): List<Any> {
        val groups = AdminSearchQuery.parseGroups(q, crud.filterableFields(desc))
        if (groups.isEmpty()) return items
        // Same as the database search: all terms of any one OR group must match, best matches first
        return items
            .mapNotNull { elem ->
                try {
                    groups
                        .filter { group -> matchesGroup(elem, group, attributeTitles, desc) }
                        .minOfOrNull { group -> groupRank(elem, group, desc) }
                        ?.let { elem to it }
                } catch (_: Exception) {
                    null
                }
            }.sortedBy { it.second }
            .map { it.first }
    }

    private fun groupRank(
        elem: Any,
        group: AdminSearchQuery,
        desc: AdminEntityDescriptor,
    ): Int =
        group.filters.sumOf { filter ->
            // Text columns, and linked records by their label
            when (val value = readAttributeValue(elem, filter.field, desc)) {
                is String -> value
                null -> null
                else -> value.takeIf { registry.getByJavaType(it.javaClass) != null }?.toString()
            }?.let { AdminSearchQuery.textRank(it, filter) } ?: 0
        }

    private fun matchesGroup(
        elem: Any,
        group: AdminSearchQuery,
        attributeTitles: List<String>,
        desc: AdminEntityDescriptor,
    ): Boolean {
        val filtersMatch =
            group.filters.all { filter ->
                val attr = desc.detailAttributes.firstOrNull { it.name == filter.field }
                val value = readAttributeValue(elem, filter.field, desc)
                (attr == null || filter.op in crud.allowedOps(attr)) &&
                    when {
                        filter.isNull -> (value == null || value == "") != (filter.op == "!=")
                        filter.op == "!=" -> value == null || !matchesFilter(value, filter.copy(op = "="))
                        else -> matchesFilter(value, filter)
                    }
            }
        val idText = crud.getId(elem)?.toString()?.lowercase()
        // Like the database search: each word in some column, or a number that is the id
        val textMatch =
            group.words.map { it.lowercase() }.all { qlc ->
                // 007 is id 7, as in the database search
                idText == qlc || (qlc.toLongOrNull() != null && qlc.toLongOrNull() == idText?.toLongOrNull()) ||
                    attributeTitles.any { an ->
                        // Text columns, plus linked records by the label their column shows
                        when (val value = readAttributeValue(elem, an, desc)) {
                            is String -> value
                            null -> null
                            else -> value.takeIf { registry.getByJavaType(it.javaClass) != null }?.toString()
                        }?.lowercase()?.contains(qlc) == true
                    }
            }
        return filtersMatch && textMatch
    }

    // Same rules as the database search: text by contains (or its letters for ~), numbers by value, links by id
    private fun matchesFilter(
        value: Any?,
        filter: AdminSearchQuery.Filter,
    ): Boolean {
        val raw = filter.value
        return when (value) {
            null -> {
                false
            }

            is Number -> {
                // Whole-number fields take whole numbers only, as in the database search (quantity>=2.5 matches nothing)
                val whole = value is Int || value is Long || value is Short || value is Byte
                raw
                    .toBigDecimalOrNull()
                    ?.takeIf { !whole || raw.toLongOrNull() != null }
                    ?.let { AdminSearchQuery.compare(BigDecimal(value.toString()), filter.op, it, it, true) } == true
            }

            is Comparable<*> if AdminSearchQuery.isDate(value.javaClass) -> {
                @Suppress("UNCHECKED_CAST")
                val range = AdminSearchQuery.dateRange(raw, value.javaClass) as Pair<Comparable<Any>, Comparable<Any>>?
                range != null && AdminSearchQuery.compare(value as Comparable<Any>, filter.op, range.first, range.second, false)
            }

            is Boolean -> {
                raw.lowercase() in if (value) setOf("true", "yes") else setOf("false", "no")
            }

            is String -> {
                AdminSearchQuery.textRank(value, filter) != null
            }

            is Enum<*> -> {
                value.name.equals(raw, ignoreCase = true)
            }

            else -> {
                // A linked record matches like the database search does; anything else (dates, UUIDs) by its text form
                if (registry.getByJavaType(value.javaClass) != null) {
                    crud.linkMatches(value, filter)
                } else {
                    value.toString().equals(raw, ignoreCase = true)
                }
            }
        }
    }

    private fun sortItems(
        items: List<Any>,
        sort: String?,
        dir: String?,
        attributeTitles: List<String>,
        desc: AdminEntityDescriptor,
    ): List<Any> {
        if (sort.isNullOrBlank() || !attributeTitles.contains(sort)) return items
        val comparator =
            Comparator<Any> { a, b ->
                val av = readAttributeValue(a, sort, desc)
                val bv = readAttributeValue(b, sort, desc)
                compareNullableValues(av, bv)
            }
        return if (dir.equals("desc", true)) items.sortedWith(comparator.reversed()) else items.sortedWith(comparator)
    }

    private fun paginate(
        items: List<Any>,
        page: Int,
        pageSize: Int,
    ): DataPage<Any> {
        val total = items.size
        // Long math so a huge ?page= can't overflow into a negative offset
        val from = (page.coerceAtLeast(0).toLong() * pageSize).coerceAtMost(total.toLong()).toInt()
        val to = (from + pageSize).coerceAtMost(total)
        val pageContent = items.subList(from, to)
        return DataPage(
            content = pageContent,
            page = page,
            size = pageSize,
            totalElements = total.toLong(),
        )
    }

    private companion object {
        val CELL_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}

// Bulk delete names this many of the selected records; the rest are counted
private const val MAX_DELETE_NAMES = 100
