package dittotrace.board.sync

import dittotrace.board.Footprint
import dittotrace.board.FootprintVariant
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.netlist.PartVariant

/**
 * Tells the footprints of a part what differs in each variant of the design. Where variants ask for other footprints, all of them
 * are on the board, and each is only fitted in the variants that ask for it. [base] is that of the part itself.
 */
internal class VariantUpdate(
    private val part: DesignPart,
    private val slots: List<Slot>,
    private val base: Slot?,
    private val options: BoardUpdateOptions,
    private val log: UpdateLog,
) {
    private val hasOthers = slots.size > 1

    fun run() {
        for (slot in slots) log.within(slot.adding) { slot.footprint = updated(slot.footprint, slot === base) }
    }

    private fun updated(footprint: Footprint, isBase: Boolean): Footprint {
        val wasFitted = Footprint.Attribute.NOT_FITTED !in footprint
        var updated = footprint
        if (!isBase && wasFitted && hasOthers) {
            val text = "Added ${footprint.reference} 'Do not place' fabrication attribute."
            if (log.wants(footprint.change(Kind.ATTRIBUTE, "Do not place"), text)) {
                updated = updated.copy(attributes = updated.attributes + Footprint.Attribute.NOT_FITTED)
            }
        }
        val variants = variantsOf(footprint, updated, isBase)
        for ((name, old) in footprint.variants) {
            if (part.part.variants.any { it.name.equals(name, ignoreCase = true) } && name in variants) continue
            val text = "Removed variant ${footprint.reference}:$name no longer associated with footprint ${footprint.source}."
            if (!log.wants(footprint.change(Kind.VARIANT, name), text)) variants[name] = old
        }
        return if (variants == footprint.variants) updated else updated.copy(variants = variants)
    }

    private fun variantsOf(footprint: Footprint, updated: Footprint, isBase: Boolean): MutableMap<String, FootprintVariant> {
        val variants = LinkedHashMap<String, FootprintVariant>()
        val own = if (isBase) part.footprint else footprint.source
        for (variant in part.part.variants) {
            val isWanted = isSameFootprint(own, variant.footprint ?: part.footprint)
            if (!isWanted && !hasOthers) continue
            val name = footprint.variants.keys.find { it.equals(variant.name, ignoreCase = true) } ?: variant.name
            val before = footprint.variants[name]
            val after = ofVariant(updated, before, variant, name, isWanted)
            if (before != null || after != FootprintVariant()) variants[name] = after
        }
        return variants
    }

    private fun ofVariant(
        footprint: Footprint,
        before: FootprintVariant?,
        variant: PartVariant,
        name: String,
        isWanted: Boolean,
    ): FootprintVariant {
        val attributes = variant.attributes

        /** What the variant is to say of [attribute]: nothing new where it is so already. */
        fun flag(isTrue: Boolean, own: Boolean?, attribute: Footprint.Attribute, title: String): Boolean? {
            if ((own ?: (attribute in footprint)) == isTrue) return own
            val text = "${if (isTrue) "Added" else "Removed"} ${footprint.reference} '$title' attribute ${place(footprint, name, isTrue)}."
            return if (log.wants(footprint.change(Kind.VARIANT, name), text)) isTrue else own
        }
        return FootprintVariant(
            isNotFitted = flag(attributes.isNotFitted || !isWanted, before?.isNotFitted, Footprint.Attribute.NOT_FITTED, "Do not place"),
            isNotInBom = flag(attributes.isExcludedFromParts, before?.isNotInBom, Footprint.Attribute.NOT_IN_BOM, "exclude from BOM"),
            isNotInSimulation = flag(
                attributes.isExcludedFromSimulation,
                before?.isNotInSimulation,
                Footprint.Attribute.NOT_IN_SIMULATION,
                "exclude from simulation",
            ),
            isNotInPositionFiles = flag(
                attributes.isExcludedFromPositions,
                before?.isNotInPositionFiles,
                Footprint.Attribute.NOT_IN_POSITION_FILES,
                "exclude from position files",
            ),
            fields = if (options.updatesFields) fields(footprint, before, variant, name) else before?.fields.orEmpty(),
        )
    }

    private fun place(footprint: Footprint, variant: String, isAdded: Boolean = true) =
        "${if (isAdded) "to" else "from"} variant $variant" + if (hasOthers) " (footprint ${footprint.source})" else ""

    private fun fields(footprint: Footprint, before: FootprintVariant?, variant: PartVariant, name: String): Map<String, String> {
        val old = before?.fields.orEmpty()
        val wanted = variant.fields.filter { !it.name.equals(FOOTPRINT_FIELD, ignoreCase = true) }
        val fields = LinkedHashMap<String, String>()
        fun wants(text: String) = log.wants(footprint.change(Kind.VARIANT, name), text)
        for ((field, text) in wanted) {
            val shown = old[field] ?: footprint.field(field)?.value.orEmpty()
            val isNew = shown != text &&
                wants("Changed ${footprint.reference} field '$field' to '$text' on ${place(footprint, name).drop(TO)}.")
            if (isNew) fields[field] = text else old[field]?.let { fields[field] = it }
        }
        for ((field, text) in old) {
            if (field.equals(FOOTPRINT_FIELD, ignoreCase = true)) {
                fields[field] = text
            } else if (wanted.none { it.name == field }) {
                val isGone = wants("Removed ${footprint.reference} field '$field' override on ${place(footprint, name).drop(TO)}.")
                if (!isGone) fields[field] = text
            }
        }
        return fields
    }

    private companion object {
        const val TO = "to ".length
    }
}
