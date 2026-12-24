package dittotrace.board.sync

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PartUnit
import dittotrace.board.SchematicOrigin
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
        if (footprint.reference != part.reference) {
            log.did("Changed ${footprint.reference} reference designator to ${part.reference}.")
            updated = updated.withField(FootprintField.REFERENCE, part.reference)
        }
        if (footprint.value != value) {
            log.did("Changed ${part.reference} value from ${footprint.value} to $value.")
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
        val changed = wanted.filter { (name, value) -> own[name] != value }
        var updated = footprint
        if (options.updatesFields && changed.isNotEmpty()) {
            log.did("Updated ${footprint.reference} fields.")
            for ((name, value) in changed) updated = updated.withField(name, value)
        }
        val extra = own.keys.filter { it !in wanted && it != FootprintField.DATASHEET && it != FootprintField.DESCRIPTION }.toSet()
        if (options.removesExtraFields && extra.isNotEmpty()) {
            log.did("Removed ${footprint.reference} footprint fields not in symbol.")
            updated = updated.copy(fields = updated.fields.filter { it.name !in extra })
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
        if (old.path != new.path) log.did("Updated $name symbol association from ${old.path} to ${new.path}.")
        if (old.sheetName != new.sheetName) log.did("Updated $name sheetname to '${new.sheetName}'.")
        if (old.sheetFile != new.sheetFile) log.did("Updated $name sheetfile to '${new.sheetFile}'.")
        if (old.filters != new.filters) log.did("Updated $name footprint filters to '${new.filters}'.")
        if (old.units != new.units) log.did("Updated $name unit metadata.")
        return new
    }

    private fun withAttributes(footprint: Footprint, part: DesignPart, variant: PartVariant?): Footprint {
        if (!options.updatesFields) return footprint
        val attributes = footprint.attributes.toMutableSet()
        fun update(isWanted: Boolean, isSet: Boolean, name: String) {
            if (isWanted != isSet) log.did("${if (isWanted) "Added" else "Removed"} ${footprint.reference} '$name' attribute.")
        }
        fun update(isWanted: Boolean, attribute: Footprint.Attribute, name: String) {
            update(isWanted, attribute in attributes, name)
            if (isWanted) attributes += attribute else attributes -= attribute
        }
        val wanted = part.attributes(variant)
        update(wanted.isExcludedFromParts, Footprint.Attribute.NOT_IN_BOM, "exclude from BOM")
        update(wanted.isExcludedFromSimulation, Footprint.Attribute.NOT_IN_SIMULATION, "exclude from simulation")
        update(wanted.isNotFitted, Footprint.Attribute.NOT_FITTED, "Do not place")
        update(wanted.isExcludedFromPositions, Footprint.Attribute.NOT_IN_POSITION_FILES, "exclude from position files")
        update(part.part.joinsPinsOfOneNumber, footprint.sameNumbersAreJoined, "duplicate pad numbers are jumpers")
        if (footprint.jumpers.toSet() != part.part.joinedPins.toSet()) log.did("Updated ${footprint.reference} jumper pad groups")
        return footprint.copy(
            attributes = attributes,
            sameNumbersAreJoined = part.part.joinsPinsOfOneNumber,
            jumpers = part.part.joinedPins,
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
                log.did("Disconnected $name.")
            } else if (isOnCopper && pad.number.isNotEmpty()) {
                val symbol = "no pin ${pad.number} in symbol"
                log.warn("No net found for component ${footprint.reference} pad ${pad.number} ($symbol).")
            }
            return typed.copy(net = Nets.NONE, pinName = if (old.isEmpty()) "" else typed.pinName)
        }
        val net = if (typed.isLeftOpen) openNet(pin.net, open) else pin.net
        if (net == old) return typed
        if (old.isEmpty()) {
            log.did("Connected $name to $net.")
        } else {
            log.renamed[old] = net
            log.did("Reconnected $name from $old to $net.")
        }
        return typed.copy(net = log.net(net))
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
        when {
            old.isEmpty() -> log.did("Changed $name to '${new.joinToString(",")}'.")
            new.isEmpty() -> log.did("Removed $name (was '${old.joinToString(",")}').")
            else -> log.did("Changed $name from '${old.joinToString(",")}' to '${new.joinToString(",")}'.")
        }
        return footprint.copy(componentClasses = new)
    }
}
