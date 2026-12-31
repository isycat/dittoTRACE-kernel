package dittotrace.board.tables

import dittotrace.board.DrillFilter
import dittotrace.board.DrillMark
import dittotrace.board.DrillSymbols
import dittotrace.board.GeneratedTable
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.TableColumn
import dittotrace.board.TableUnit
import dittotrace.board.Tolerance
import dittotrace.board.rules.BoardFacts
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.syntax.formatPlaces

/** A row of a table: what it is about, for a row with a [key] of its own, and its texts by column. [mark] is a shape drawn in it. */
internal class TableRow(val key: String, val texts: List<String>, val mark: Int? = null)

/** What a table says below its headings: [rows], and then the text of a last row where there is one. */
internal class TableTexts(val rows: List<TableRow>, val last: String?)

/** Writes the lengths of a table. */
internal class LengthWriter(private val unit: TableUnit, private val places: Int, private val isPlain: Boolean = false) {
    /** How wide and how long a slot is. */
    fun write(size: Point): String =
        if (isPlain) "${plain(size.x)} \u00d7 ${plain(size.y)} ${unitInWords()}" else "${write(size.x)} x ${write(size.y)}"

    private fun unitInWords() = when (unit) {
        TableUnit.MILLIMETRE -> "mm"
        TableUnit.INCH -> "inch"
        TableUnit.MIL -> "mil"
    }

    /** The length in as few digits as tell it. */
    private fun plain(length: Int): String {
        val millimetres = length / NANOMETRES
        val text = when (unit) {
            TableUnit.MILLIMETRE -> formatPlaces(millimetres, places)
            TableUnit.INCH -> formatPlaces(millimetres / INCH, places + 1)
            TableUnit.MIL -> formatPlaces(millimetres / INCH * MILS, 1)
        }
        return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    }

    fun write(length: Int): String {
        if (isPlain) return "${plain(length)} ${unitInWords()}"
        val millimetres = length / NANOMETRES
        return when (unit) {
            TableUnit.MILLIMETRE -> formatPlaces(millimetres, places) + " mm"
            TableUnit.INCH -> formatPlaces(millimetres / INCH, places) + "\u2033"
            TableUnit.MIL -> formatPlaces(millimetres / INCH * MILS, places) + " mil"
        }
    }

    private companion object {
        const val NANOMETRES = 1e6
        const val INCH = 25.4
        const val MILS = 1000.0
    }
}

/** What [table] has to say about the board, where holes have the marks of [symbols]. */
internal fun BoardFacts.textsFor(table: GeneratedTable, holes: List<MachinedHole>, symbols: DrillSymbols): TableTexts {
    val lengths = LengthWriter(table.unit, table.precision, table.isPlain)
    val columns = table.shownColumns
    return when (val source = table.source) {
        is GeneratedTable.Holes -> HoleTexts(this, symbols, lengths, table.isPlain).of(holes, source, columns)
        is GeneratedTable.Stack -> TableTexts(if (table.isPlain) plainStackRows(columns, lengths) else stackRows(columns, lengths), null)
    }
}

internal val GeneratedTable.shownColumns: List<TableColumn> get() = columns.filter { it.isShown }

private const val NO_VALUE = "\u2014"

private class HoleTexts(
    private val facts: BoardFacts,
    private val symbols: DrillSymbols,
    private val lengths: LengthWriter,
    private val isPlain: Boolean,
) {
    fun of(holes: List<MachinedHole>, source: GeneratedTable.Holes, columns: List<TableColumn>): TableTexts {
        val filter: DrillFilter = source.filter
        val groups = holeGroups(holes, symbols, filter).let { all -> if (isPlain) all.sortedByDescending { it.holes.size } else all }
        val rows = groups.map { group ->
            val mark = symbols.marks[group.key]
            TableRow(group.key, columns.map { text(it.kind.word, group, mark) }, (mark?.sign as? DrillMark.Shape)?.number)
        }
        if (!source.hasTotals) return TableTexts(rows, null)
        // A hole that is widened is drilled more than once at one place.
        val sites = groups.flatMap { group -> group.holes.map { it.at } }.distinct().size
        return TableTexts(rows, "${groups.sumOf { it.holes.size }} OPS / $sites SITES")
    }

    private fun text(column: String, group: HoleGroup, mark: DrillMark?): String = when (column) {
        "symbol" -> sign(group.first, mark)
        "description" -> mark?.description.orEmpty()
        "tolerance" -> tolerance(group)
        "operation_count" -> "${group.holes.size}"
        "site_count" -> "${group.holes.distinctBy { it.at }.size}"
        else -> text(column, group.first)
    }

    private fun text(column: String, hole: MachinedHole): String = when (column) {
        "drill_diameter" -> if (isPlain && hole.isSlot) lengths.write(hole.size) else lengths.write(hole.diameter)
        "slot_size" -> if (hole.isSlot) lengths.write(hole.size) else NO_VALUE
        "plating" -> plating(hole.isPlated)
        "layer_span" -> "${facts.layerName(hole.top)} / ${facts.layerName(hole.bottom)}"
        "operation" -> if (hole.run != MachinedHole.Run.FIRST) {
            "Backdrill"
        } else if (hole.isSlot) {
            "Slot"
        } else {
            "Drill"
        }
        "protection" -> protection(hole.finish)
        "backdrill_stub" -> hole.depth?.let(lengths::write) ?: NO_VALUE
        "aspect_ratio" -> aspectRatio(hole)
        else -> ""
    }

    private fun plating(isPlated: Boolean) = when {
        isPlain -> if (isPlated) "Plated" else "Bare"
        else -> if (isPlated) "Yes" else "No"
    }

    private fun sign(hole: MachinedHole, mark: DrillMark?): String = when (val sign = mark?.sign) {
        is DrillMark.Letter -> sign.text
        is DrillMark.SizeText -> lengths.write(hole.diameter)
        else -> ""
    }

    private fun protection(finish: MachinedHole.Finish): String = listOfNotNull(
        "filled".takeIf { finish.isFilled },
        "capped".takeIf { finish.isCapped },
        "plugged".takeIf { finish.isFrontPlugged || finish.isBackPlugged },
        "covered".takeIf { finish.isFrontCovered || finish.isBackCovered },
        "tented".takeIf { finish.hasFrontMask || finish.hasBackMask },
    ).joinToString(",").ifEmpty { NO_VALUE }

    /** How deep the hole is for its width, by which it is seen how hard it is to plate. */
    private fun aspectRatio(hole: MachinedHole): String {
        val depth = facts.board.stackup.distance(hole.top, hole.bottom)
        return if (depth > 0 && hole.diameter > 0) formatPlaces(depth.toDouble() / hole.diameter, 1) + ":1" else NO_VALUE
    }

    private fun tolerance(group: HoleGroup): String {
        val tolerances: List<Tolerance?> = group.holes.map { it.tolerance(symbols) }.distinct()
        if (tolerances.size > 1) return if (isPlain) "Varies" else "VARIES"
        val (plus, minus) = tolerances.single() ?: return if (isPlain) NO_VALUE else "UNSPECIFIED"
        return if (plus == minus) "\u00B1" + lengths.write(plus) else "+${lengths.write(plus)} / -${lengths.write(minus)}"
    }
}

private fun BoardFacts.stackRows(columns: List<TableColumn>, lengths: LengthWriter): List<TableRow> {
    var above = Layer.UNDEFINED
    val stackup = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness)
    return stackup.layers.flatMap { layer ->
        if (layer.kind == StackLayer.Kind.COPPER) above = layer.layer
        layer.sheets.mapIndexed { i, sheet ->
            val isDielectric = layer.kind == StackLayer.Kind.DIELECTRIC
            // By the names that no user changes, so that a row stays the same row.
            val key = if (isDielectric) "D:${above.fileName}:$i" else "L:${layer.layer.fileName}"
            val name = if (isDielectric) layer.dielectricName(i) else layerName(layer.layer)
            TableRow(key, columns.map { if (it.kind.word == "layer") name else stackText(it.kind.word, layer, sheet, lengths) })
        }
    }
}

/** The copper of the board and what lies between it, each by its plain name. */
private fun BoardFacts.plainStackRows(columns: List<TableColumn>, lengths: LengthWriter): List<TableRow> {
    var above = 0
    val stackup = board.stackup.fittedTo(board.layers.enabled, board.setup.thickness)
    val count = board.layers.copperCount
    return stackup.layers.filter { it.kind == StackLayer.Kind.COPPER || it.kind == StackLayer.Kind.DIELECTRIC }.flatMap { layer ->
        val isCopper = layer.kind == StackLayer.Kind.COPPER
        if (isCopper) above++
        layer.sheets.mapIndexed { i, sheet ->
            val name = when {
                !isCopper -> layer.typeName.lowercase().replaceFirstChar(Char::uppercase)
                above == 1 -> "Front copper"
                above == count -> "Back copper"
                else -> "Inner ${above - 1}"
            }
            val texts = columns.map {
                when (it.kind.word) {
                    "layer" -> name
                    "material" -> if (isCopper) "Copper" else sheet.material
                    else -> stackText(it.kind.word, layer, sheet, lengths)
                }
            }
            TableRow(if (isCopper) "L:${layer.layer.fileName}" else "D:$above:$i", texts)
        }
    }
}

private fun StackLayer.dielectricName(sheet: Int): String =
    if (sheets.size < 2) "Dielectric $dielectric" else "Dielectric $dielectric (${sheet + 1}/${sheets.size})"

private fun stackText(column: String, layer: StackLayer, sheet: StackSheet, lengths: LengthWriter): String = when (column) {
    "type" -> layer.typeName.lowercase().replaceFirstChar(Char::uppercase)
    "material" -> sheet.material
    // A layer without a thickness of its own is not one of no thickness.
    "thickness" -> if (layer.hasThickness) lengths.write(sheet.thickness) else StackLayer.NOT_SPECIFIED
    "color" -> sheet.color
    "epsilon_r" -> written(sheet.epsilon)
    "loss_tangent" -> written(sheet.lossTangent)
    else -> ""
}

private fun written(value: Double): String = formatPlaces(value, DIGITS).trimEnd('0').trimEnd('.')

private const val DIGITS = 10
