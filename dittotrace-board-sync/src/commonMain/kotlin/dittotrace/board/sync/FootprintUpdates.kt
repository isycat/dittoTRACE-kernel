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
internal class FootprintUpdates(
    private val log: UpdateLog,
    private val authors: Authors,
    private val options: BoardUpdateOptions,
    private val nets: () -> NetPlan,
) {
    /** Whether the [fact] of [footprint] is to be [wanted] from now on, and not [now]. */
    private inline fun <T> takes(footprint: Footprint, now: T, wanted: T, fact: () -> Fact<T>, text: () -> String): Boolean {
        // This is asked for every field of every part, of which hardly any are otherwise.
        if (now == wanted && !authors.hasChanged(footprint)) return false
        val it = fact()
        val isWanted = now != wanted && authors.isForSchematic(footprint, it, wanted) &&
            log.wants(footprint.change(it.kind, it.detail), text())
        if (isWanted || now == wanted) authors.settle(footprint, it)
        return isWanted
    }

    /** [footprint] as [part] says. [old] is what the board had for it, if anything. */
    fun updated(footprint: Footprint, old: Footprint?, part: DesignPart): Footprint {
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
        updated = connected(updated, old, part)
        updated = withClasses(updated, part)
        return if (updated == footprint) footprint else updated
    }

    private fun named(footprint: Footprint, part: DesignPart, variant: PartVariant?): Footprint {
        var updated = footprint
        val value = part.value(variant)
        val name = footprint.reference
        if (takes(footprint, name, part.reference, { Fact.REFERENCE }) { "Changed $name reference designator to ${part.reference}." }) {
            updated = updated.withField(FootprintField.REFERENCE, part.reference)
        }
        val isNew = takes(footprint, footprint.value, value, { Fact.field(FootprintField.VALUE) }) {
            "Changed ${part.reference} value from ${footprint.value} to $value."
        }
        if (isNew) {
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
                // A field with nothing in it says no more than none does.
                val old = own[name].orEmpty()
                val isNew = takes(footprint, old, value, { Fact.field(name) }) {
                    "Changed ${footprint.reference} field '$name' from '$old' to '$value'."
                }
                if (isNew) updated = updated.withField(name, value)
            }
        }
        val extra = own.keys.filter { it !in wanted && it != FootprintField.DATASHEET && it != FootprintField.DESCRIPTION }
        val (ofBoard, ofSchematic) = extra.partition { name ->
            options.updatesFields && own[name].orEmpty().isNotEmpty() && authors.isOfBoard(footprint, Fact.field(name)) &&
                !authors.isForSchematic(footprint, Fact.field(name), "")
        }
        if (options.removesExtraFields) {
            val gone = ofSchematic.filter { wants(it, "Removed ${footprint.reference} field '$it', which its symbol does not have.") }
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

    private fun wantedAttributes(part: DesignPart, variant: PartVariant?): Set<Footprint.Attribute> {
        val wanted = part.attributes(variant)
        // One that only a variant asks for is not fitted in the design itself.
        val isOnlyForVariant = variant != null && !part.footprint.isEmpty
        return buildSet {
            if (wanted.isExcludedFromParts) add(Footprint.Attribute.NOT_IN_BOM)
            if (wanted.isExcludedFromSimulation) add(Footprint.Attribute.NOT_IN_SIMULATION)
            if (wanted.isNotFitted || isOnlyForVariant) add(Footprint.Attribute.NOT_FITTED)
            if (wanted.isExcludedFromPositions) add(Footprint.Attribute.NOT_IN_POSITION_FILES)
        }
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
            val isNew = takes(footprint, attribute in attributes, isWanted, { Fact.attribute(attribute, name) }) {
                "${if (isWanted) "Added" else "Removed"} ${footprint.reference} '$name' attribute."
            }
            if (!isNew) return
            if (isWanted) attributes += attribute else attributes -= attribute
        }
        val wanted = wantedAttributes(part, variant)
        for ((attribute, name) in LINKED_NAMES) update(attribute in wanted, attribute, name)
        val hasOtherJumpers = footprint.jumpers.toSet() != part.part.joinedPins.toSet()
        val getsJumpers = hasOtherJumpers && wants("jumpers", "Updated ${footprint.reference} jumper pad groups")
        return footprint.copy(
            attributes = attributes,
            sameNumbersAreJoined =
            updated(part.part.joinsPinsOfOneNumber, footprint.sameNumbersAreJoined, "duplicate pad numbers are jumpers"),
            jumpers = if (getsJumpers || !hasOtherJumpers) part.part.joinedPins else footprint.jumpers,
        )
    }

    private fun connected(footprint: Footprint, old: Footprint?, part: DesignPart): Footprint {
        val names = footprint.wantedNets(part)
        val kept = if (old == null || !authors.hasChanged(old)) emptySet() else keptPads(footprint, old, names)
        return footprint.copy(
            pads = footprint.pads.mapIndexed { i, pad ->
                val pin = part.pin(pad.number)
                if (pad.number in kept) {
                    pad.copy(net = nets().nowByHand(pad.net), pinName = pin?.function.orEmpty(), pinType = pin?.type.orEmpty())
                } else {
                    connected(footprint, pad, pin, names[i])
                }
            },
        )
    }

    /** The numbers of the pads of [footprint] that were put on their nets on the board, and stay there for all that the schematic says. */
    private fun keptPads(footprint: Footprint, old: Footprint, names: List<String?>): Set<String> {
        val kept = HashSet<String>()
        for ((number, places) in footprint.pads.indices.groupBy { footprint.pads[it].number }) {
            val fact = Fact.pads(number)
            if (number.isEmpty() || !authors.isOfBoard(old, fact)) continue
            val wanted = places.sortedBy { footprint.pads[it].id }.mapTo(LinkedHashSet()) { names[it].orEmpty() }.toList()
            val now = places.sortedBy { footprint.pads[it].id }.mapTo(LinkedHashSet()) { nets().calls.successor(footprint.pads[it].net) }
            val isSame = now.toList() == wanted.map(nets().calls::plain)
            if (isSame) {
                authors.settle(old, fact)
            } else if (!authors.isForSchematic(old, fact, wanted, { nets().calls.isSame(it, wanted) }) { it.joinToString() }) {
                kept += number
            } else if (log.isChosen(footprint.change(Kind.NET, number))) {
                authors.settle(old, fact)
            }
        }
        return kept
    }

    /** [pad] on the net that is to be called [name], or on none where that is null. */
    private fun connected(footprint: Footprint, pad: Pad, pin: PartPin?, name: String?): Pad {
        val title = "${footprint.reference} pin ${pad.number}"
        val old = log.oldName(pad.net)
        val typed = pad.copy(pinName = pin?.function.orEmpty(), pinType = pin?.type.orEmpty())
        val change = footprint.change(Kind.NET, pad.number)
        // The net of a pad that stays can be one with another.
        val stay = nets().now(pad.net)
        if (name == null) {
            if (old.isNotEmpty()) {
                return if (log.wants(
                        change,
                        "Disconnected $title.",
                    )
                ) {
                    typed.copy(net = Nets.NONE)
                } else {
                    pad.copy(net = stay)
                }
            }
            if (pad.layers.copper.isNotEmpty() && pad.number.isNotEmpty()) {
                val symbol = "no pin ${pad.number} in symbol"
                log.warn("No net found for component ${footprint.reference} pad ${pad.number} ($symbol).")
            }
            return typed.copy(net = Nets.NONE, pinName = "")
        }
        val text = if (old.isEmpty()) "Connected $title to $name." else "Reconnected $title from $old to $name."
        return when (val way = nets().way(pad.net, name)) {
            is NetPlan.Way.Stay -> typed.also { if (way.change != null) log.within(way.change) { log.did(text) } }
            is NetPlan.Way.Merge -> typed.copy(net = way.net).also {
                log.within(way.change) { log.did(text) }
                if (way.hasCopper) log.mark(way.change, ChangeEffect.MOVES_COPPER)
            }
            is NetPlan.Way.Go -> typed.copy(net = if (log.wants(change, text)) way.net() else stay)
            NetPlan.Way.Wait -> typed.copy(net = if (log.nets.table.find(stay) == null) Nets.NONE else stay)
        }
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
