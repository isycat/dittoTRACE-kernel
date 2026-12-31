package dittotrace.board.sync

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PartUnit
import dittotrace.board.SchematicOrigin
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.drawing.StyledText
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.netlist.PartVariant

/** Brings footprints up to date with the parts they are for, but for variants. */
internal class FootprintUpdates(private val log: UpdateLog, private val options: BoardUpdateOptions) {
    fun updated(footprint: Footprint, part: DesignPart): Footprint {
        // A footprint that only a variant asks for shows what that variant says.
        val variant = if (isSameFootprint(footprint.source, part.footprint)) {
            null
        } else {
            part.part.variants.find { it.text(FOOTPRINT_FIELD) == "${footprint.source}" }
        }
        var updated = named(footprint, part, variant)
        updated = withFields(updated, part, variant)
        updated = updated.copy(origin = origin(updated, part))
        updated = withAttributes(updated, part, variant)
        updated = connected(updated, part)
        updated = withClasses(updated, part)
        return if (updated == footprint) footprint else updated
    }

    private fun named(footprint: Footprint, part: DesignPart, variant: PartVariant?): Footprint {
        var updated = footprint
        val value = part.value(variant)
        fun wants(kind: Kind, text: String) = log.wants(footprint.change(kind), text)
        if (footprint.reference != part.reference &&
            wants(Kind.REFERENCE, "Changed ${footprint.reference} reference designator to ${part.reference}.")
        ) {
            updated = updated.withField(FootprintField.REFERENCE, part.reference)
        }
        if (footprint.value != value && wants(Kind.VALUE, "Changed ${part.reference} value from ${footprint.value} to $value.")) {
            updated = updated.withField(FootprintField.VALUE, value)
        }
        return updated
    }

    private fun Footprint.withField(name: String, value: String): Footprint {
        if (field(name) != null) {
            return copy(fields = fields.map { if (it.name == name) it.withValue(value) else it })
        }
        val layer = if (isOnBack) Layer.BACK_FABRICATION else Layer.FRONT_FABRICATION
        val format = options.fieldFormat.copy(isMirrored = isOnBack)
        val text = BoardText(Uuid.random(), StyledText(value, format), Point.ZERO, layer)
        return copy(fields = fields + FootprintField(name, text, isVisible = false))
    }

    private fun withFields(footprint: Footprint, part: DesignPart, variant: PartVariant?): Footprint {
        val wanted = part.fields(variant)
        val own = footprint.sharedFields.associate { it.name to it.value }
        fun wants(field: String, text: String) = log.wants(footprint.change(Kind.FIELD, field), text)
        var updated = footprint
        if (options.updatesFields) {
            for ((name, value) in wanted) {
                val old = own[name]
                // A field with nothing in it says no more than none does.
                if (old.orEmpty() == value) continue
                val text = "Changed ${footprint.reference} field '$name' from '${old.orEmpty()}' to '$value'."
                if (wants(name, text)) updated = updated.withField(name, value)
            }
        }
        val extra = own.keys.filter { it !in wanted && it != FootprintField.DATASHEET && it != FootprintField.DESCRIPTION }
        if (options.removesExtraFields) {
            val gone = extra.filter { wants(it, "Removed ${footprint.reference} field '$it', which its symbol does not have.") }
            if (gone.isNotEmpty()) updated = updated.copy(fields = updated.fields.filter { it.name !in gone })
        }
        return updated
    }

    private fun origin(footprint: Footprint, part: DesignPart): SchematicOrigin {
        val name = footprint.reference
        val old = footprint.origin
        fun ofSheet(property: String) = part.part.sheetProperties.find { it.name == property }?.text.orEmpty()
        val new = SchematicOrigin(
            path = part.path,
            sheetName = part.part.sheetName.ifEmpty { ofSheet("Sheetname") },
            sheetFile = ofSheet("Sheetfile"),
            filters = part.part.footprintFilters.joinToString(" "),
            units = part.part.units.map { PartUnit(it.name, it.pins) },
        )
        fun <T> chosen(old: T, new: T, detail: String, text: String): T =
            if (old == new || !log.wants(footprint.change(Kind.OTHER, detail), "Updated $name $text.")) old else new
        return SchematicOrigin(
            path = chosen(old.path, new.path, "symbol", "symbol association from ${old.path} to ${new.path}"),
            sheetName = chosen(old.sheetName, new.sheetName, "sheet", "sheetname to '${new.sheetName}'"),
            sheetFile = chosen(old.sheetFile, new.sheetFile, "sheet", "sheetfile to '${new.sheetFile}'"),
            filters = chosen(old.filters, new.filters, "filters", "footprint filters to '${new.filters}'"),
            units = chosen(old.units, new.units, "units", "unit metadata"),
        )
    }

    private fun withAttributes(footprint: Footprint, part: DesignPart, variant: PartVariant?): Footprint {
        if (!options.updatesFields) return footprint
        val attributes = footprint.attributes.toMutableSet()
        fun wants(name: String, text: String) = log.wants(footprint.change(Kind.ATTRIBUTE, name), text)
        fun updated(isWanted: Boolean, isSet: Boolean, name: String): Boolean {
            if (isWanted == isSet) return isSet
            return wants(name, "${if (isWanted) "Added" else "Removed"} ${footprint.reference} '$name' attribute.") == isWanted
        }
        fun update(isWanted: Boolean, attribute: Footprint.Attribute, name: String) {
            if (updated(isWanted, attribute in attributes, name)) attributes += attribute else attributes -= attribute
        }
        val wanted = part.attributes(variant)
        update(wanted.isExcludedFromParts, Footprint.Attribute.NOT_IN_BOM, "exclude from BOM")
        update(wanted.isExcludedFromSimulation, Footprint.Attribute.NOT_IN_SIMULATION, "exclude from simulation")
        // One that only a variant asks for is not fitted in the design itself.
        val isOnlyForVariant = variant != null && !part.footprint.isEmpty
        update(wanted.isNotFitted || isOnlyForVariant, Footprint.Attribute.NOT_FITTED, "Do not place")
        update(wanted.isExcludedFromPositions, Footprint.Attribute.NOT_IN_POSITION_FILES, "exclude from position files")
        val hasOtherJumpers = footprint.jumpers.toSet() != part.part.joinedPins.toSet()
        val getsJumpers = hasOtherJumpers && wants("jumpers", "Updated ${footprint.reference} jumper pad groups")
        return footprint.copy(
            attributes = attributes,
            sameNumbersAreJoined =
            updated(part.part.joinsPinsOfOneNumber, footprint.sameNumbersAreJoined, "duplicate pad numbers are jumpers"),
            jumpers = if (getsJumpers || !hasOtherJumpers) part.part.joinedPins else footprint.jumpers,
        )
    }

    private fun connected(footprint: Footprint, part: DesignPart): Footprint {
        val pads = footprint.pads.toTypedArray()
        val open = HashSet<String>()
        // In the order of their ids, so that pads of one pin that is left open get the same nets each time.
        for (i in pads.indices.sortedBy { pads[it].id }) pads[i] = connected(footprint, pads[i], part.pin(pads[i].number), open)
        return footprint.copy(pads = pads.toList())
    }

    private fun connected(footprint: Footprint, pad: Pad, pin: PartPin?, open: MutableSet<String>): Pad {
        val name = "${footprint.reference} pin ${pad.number}"
        val old = log.nets.name(pad.net)
        val typed = pad.copy(pinName = pin?.function.orEmpty(), pinType = pin?.type.orEmpty())
        val isOnCopper = pad.layers.copper.isNotEmpty()
        if (pin == null || !isOnCopper) {
            if (old.isNotEmpty()) {
                val isDone = log.wants(footprint.change(Kind.NET, pad.number), "Disconnected $name.")
                return if (isDone) typed.copy(net = Nets.NONE) else pad
            }
            if (isOnCopper && pad.number.isNotEmpty()) {
                val symbol = "no pin ${pad.number} in symbol"
                log.warn("No net found for component ${footprint.reference} pad ${pad.number} ($symbol).")
            }
            return typed.copy(net = Nets.NONE, pinName = "")
        }
        val net = if (typed.isLeftOpen) openNet(pin.net, open) else pin.net
        return if (net == old || !wantsNet(footprint, pad, old, net)) typed else typed.copy(net = log.net(net))
    }

    /** Whether [pad] is to go from the net called [old] to [new]. */
    private fun wantsNet(footprint: Footprint, pad: Pad, old: String, new: String): Boolean {
        // Where the whole net is called otherwise now, that is one change and not one for each pad.
        val isRenamed = old.isNotEmpty() && old !in log.design.nets
        val change = if (isRenamed) ChangeId(Kind.NET, old, new) else footprint.change(Kind.NET, pad.number)
        val name = "${footprint.reference} pin ${pad.number}"
        val isWanted = log.wants(change, if (old.isEmpty()) "Connected $name to $new." else "Reconnected $name from $old to $new.")
        if (isWanted && old.isNotEmpty()) log.renamed.moved(old, new)
        return isWanted
    }

    /** A net for one more pad of a pin that is left open, since such pads are not to be joined to each other. */
    private fun openNet(net: String, taken: MutableSet<String>): String {
        var name = net
        var i = 1
        while (!taken.add(name) || (name != net && name in log.design.nets)) name = "${net}_${i++}"
        return name
    }

    private fun withClasses(footprint: Footprint, part: DesignPart): Footprint {
        val old = footprint.componentClasses.sorted()
        val new = part.part.classes.distinct().sorted()
        if (old == new) return footprint
        val name = "${footprint.reference} component class"
        val text = when {
            old.isEmpty() -> "Changed $name to '${new.joinToString(",")}'."
            new.isEmpty() -> "Removed $name (was '${old.joinToString(",")}')."
            else -> "Changed $name from '${old.joinToString(",")}' to '${new.joinToString(",")}'."
        }
        return if (log.wants(footprint.change(Kind.ATTRIBUTE, "class"), text)) footprint.copy(componentClasses = new) else footprint
    }
}
