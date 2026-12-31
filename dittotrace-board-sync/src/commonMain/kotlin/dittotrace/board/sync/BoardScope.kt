package dittotrace.board.sync

import dittotrace.board.FootprintField
import dittotrace.model.UuidPath
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistPart
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.PartVariant
import dittotrace.netlist.netlist

/** What one of several boards has of the design that they share. */
data class BoardScope(
    /** The variant that the board is laid out for, and is then the only one it can be built as. Empty where all variants share its layout. */
    val variant: String = "",

    /** The paths, without the topmost sheet, to the symbols of the parts that are not on the board on purpose. */
    val leftOut: Set<UuidPath> = emptySet(),

    /** Variants that the board is never built as, as another board is laid out for them. It needs no footprints for them. */
    val elsewhere: Set<String> = emptySet(),
) {
    companion object {
        /** A board that has all of the design. */
        val WHOLE: BoardScope = BoardScope()
    }
}

/** The netlist for a board with this [scope]. */
fun NetlistSource.boardNetlist(scope: BoardScope = BoardScope.WHOLE): Netlist =
    withVariant(scope.variant).netlist(NetlistUse.BOARD).within(scope)

/** This netlist for a board as a board with this [scope] needs it: without parts it leaves out, and with those of its variant as they are there. */
fun Netlist.within(scope: BoardScope): Netlist {
    if (scope == BoardScope.WHOLE) return this
    val absent = parts.filter { part -> part.paths.any { it in scope.leftOut } }.mapTo(HashSet()) { it.reference }
    val gone = HashSet<UuidPath>()
    val kept = parts.filter { part -> (part.reference !in absent).also { if (!it) gone += part.paths } }
    return copy(
        parts = when {
            scope.variant.isNotEmpty() -> kept.map { it.inVariant(scope.variant) }
            scope.elsewhere.isEmpty() -> kept
            else -> kept.map { part -> part.copy(variants = part.variants.filter { it.name !in scope.elsewhere }) }
        },
        groups = groups.map { group -> group.copy(members = group.members.filter { it !in gone }) },
        variants = if (scope.variant.isEmpty()) variants - scope.elsewhere else emptyMap(),
        nets = nets.map { net -> net.copy(nodes = net.nodes.filter { it.reference !in absent }) }.filter { it.nodes.isNotEmpty() },
    )
}

private val NetlistPart.paths: List<UuidPath> get() = (otherIds + id).map { sheet + it }

private fun NetlistPart.inVariant(name: String): NetlistPart {
    val variant = variants.find { it.name == name } ?: return copy(variants = emptyList())
    val own = fields.mapTo(HashSet()) { it.name }
    return copy(
        value = variant.text(FootprintField.VALUE) ?: value,
        footprint = variant.text(FOOTPRINT_FIELD) ?: footprint,
        datasheet = variant.text(FootprintField.DATASHEET) ?: datasheet,
        description = variant.text(FootprintField.DESCRIPTION) ?: description,
        fields = fields.map { field -> variant.text(field.name)?.let { field.copy(text = it) } ?: field } +
            variant.fields.filter { it.name !in own && it.name !in FIXED },
        source = variant.symbol ?: source,
        attributes = variant.attributes,
        variants = emptyList<PartVariant>(),
    )
}

private val FIXED =
    setOf(FootprintField.REFERENCE, FootprintField.VALUE, FOOTPRINT_FIELD, FootprintField.DATASHEET, FootprintField.DESCRIPTION)
