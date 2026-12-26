package dittotrace.board.fabrication.ipc

import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.view.FootprintItem
import dittotrace.model.compareNatural

/** Which parts the board needs, and who makes and sells them. */
internal class IpcBill(
    private val desk: IpcDesk,
    private val parts: IpcParts,
    private val packages: IpcPackages,
    private val names: IpcPartNames,
) {
    /** The list of parts, or null for a board without any. */
    fun parts(hasBoard: Boolean): IpcNode? {
        if (desk.footprints.isEmpty()) return null
        val project = desk.facts.view.texts.project.name
        val list = IpcNode("Bom").set("name", desk.names.of(project, "BOM"))
        val revision = desk.options.listRevision.ifEmpty { desk.board.titleBlock.revision }.ifEmpty { "1.0" }
        val header = list.add("BomHeader", "revision" to revision, "assembly" to desk.names.of(project))
        if (hasBoard) header.add("StepRef", "name" to desk.boardName("BOARD"))
        val byNumber = desk.footprints.groupBy { desk.names.of(parts.number(it), IpcNames.PART) }
        for ((number, same) in byNumber.entries.sortedBy { it.key }) list.add(item(number, same))
        return list
    }

    private fun item(number: String, same: List<FootprintItem>): IpcNode {
        val first = same.first()
        val footprint = first.item.inVariant(desk.facts.variant)
        val isDocument = footprint.pads.isEmpty() || Footprint.Attribute.NOT_IN_BOM in footprint
        val category = if (isDocument) "DOCUMENT" else "ELECTRICAL"
        val node = IpcNode("BomItem").set("OEMDesignNumberRef", number).set("quantity", same.size.toString())
            .set("pinCount", footprint.pads.size.toString()).set("category", category)
        val description = desk.fieldText(first, FootprintField.DESCRIPTION)
        if (description.isNotEmpty()) node.set("description", description)
        if (desk.plan.listsReferences) for (part in same) node.add(reference(part))
        val features = node.add("Characteristics", "category" to category)
        // Where parts with one number differ, what the first of them says counts.
        val values = LinkedHashMap<String, String>()
        for (part in same) {
            for (field in part.item.fields) {
                if (field.name !in
                    OWN_FIELDS
                ) {
                    values.getOrPut(field.name) { desk.fieldText(part, field.name) }
                }
            }
        }
        for ((name, value) in values.entries.sortedBy { it.key }) {
            features.add(
                "Textual",
                "definitionSource" to "KICAD",
                "textualCharacteristicName" to name,
                "textualCharacteristicValue" to value,
            )
        }
        return node
    }

    private fun reference(part: FootprintItem): IpcNode {
        val footprint = part.item.inVariant(desk.facts.variant)
        val isFitted = Footprint.Attribute.NOT_FITTED !in footprint && Footprint.Attribute.NOT_IN_BOM !in footprint
        val node = IpcNode("RefDes").set("name", names.of(part))
        if (desk.plan.listsPackages) node.set("packageRef", packages.of(part))
        node.set("populate", isFitted.toString())
        if (desk.plan.listsLayers) node.set("layerRef", desk.layerNames.getValue(footprint.layer))
        return node
    }

    /** The list of who makes and sells the parts. The firms themselves go after the [enterprise] that the file names already. */
    fun vendors(logistics: IpcNode, enterprise: IpcNode): IpcNode? {
        if (desk.footprints.isEmpty()) return null
        val list = IpcNode("Avl").set("name", "Primary_Vendor_List")
        list.add(
            "AvlHeader",
            "title" to "BOM",
            "source" to desk.stamp.application,
            "author" to "OWNER",
            "datetime" to desk.stamp.time,
            "version" to "1",
        )
        val firms = LinkedHashMap<String, String>()
        fun firm(name: String) = firms.getOrPut(name) { "VENDOR_${firms.size}" }
        val ordered = desk.footprints.sortedWith(
            compareBy<FootprintItem> {
                parts.number(it)
            }.thenComparator { a, b -> compareNatural(a.item.reference, b.item.reference, ignoreCase = true) },
        )
        for (part in ordered.distinctBy { parts.number(it) }) {
            val node = list.add("AvlItem", "OEMDesignNumber" to desk.names.of(parts.number(part), IpcNames.PART))
            val fields = desk.options.partFields
            val maker = if (part.item.field(fields.manufacturer) == null) fields.manufacturer else desk.fieldText(part, fields.manufacturer)
            val offers = listOf(
                desk.fieldText(part, fields.manufacturerNumber) to maker,
                desk.fieldText(part, fields.distributorNumber) to fields.distributor,
            )
            for ((number, name) in offers) {
                if (number.isEmpty()) continue
                val offer = node.add("AvlVmpn", "qualified" to "false", "chosen" to "false")
                offer.add("AvlMpn", "name" to number)
                offer.add("AvlVendor", "enterpriseRef" to firm(name.ifEmpty { "UNKNOWN" }))
            }
        }
        val nodes = firms.map { (name, id) -> IpcNode("Enterprise").set("id", id).set("name", name).set("code", "NONE") }
        logistics.children.addAll(logistics.children.indexOf(enterprise) + 1, nodes)
        return list
    }

    private companion object {
        /** Fields that say what a part is and that the list has elsewhere. */
        val OWN_FIELDS = setOf(FootprintField.REFERENCE, FootprintField.DATASHEET, FootprintField.DESCRIPTION)
    }
}
