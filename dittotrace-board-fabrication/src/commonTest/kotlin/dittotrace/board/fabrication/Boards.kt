package dittotrace.board.fabrication

import dittotrace.board.files.readBoard
import dittotrace.board.project.openBoard
import dittotrace.board.rules.RuleBook
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.testkit.kicadFile

internal val STAMP = ExportStamp("2026-01-31T12:00:00+01:00", "1.2")

private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

/** The board of KiCad's tests at [path] from `qa/data/pcbnew`, as [variant] has it. */
internal fun kicadBook(path: String, variant: String = ""): RuleBook =
    checkNotNull(openBoard("qa/data/pcbnew/$path.kicad_pcb", StillWorld, variant) { runCatching { kicadFile(it) }.getOrNull() }).rules

/** A board called `test` of [copper] copper layers, with what [setup] and [items] say in the words of a board file. */
internal fun book(items: String, copper: Int = 2, setup: String = "", variant: String = ""): RuleBook {
    val inner = (1..copper - 2).joinToString("") { "(${2 * it + 2} \"In$it.Cu\" signal) " }
    val layers = "(0 \"F.Cu\" signal) $inner(2 \"B.Cu\" signal) (13 \"F.Paste\" user) (15 \"B.Paste\" user) (5 \"F.SilkS\" user) " +
        "(7 \"B.SilkS\" user) (1 \"F.Mask\" user) (3 \"B.Mask\" user) (25 \"Edge.Cuts\" user) (31 \"F.CrtYd\" user) " +
        "(29 \"B.CrtYd\" user) (35 \"F.Fab\" user) (33 \"B.Fab\" user)"
    val text = "(kicad_pcb (version 20261217) (generator \"test\") (layers $layers) (setup $setup) $items)"
    return openBoard(readBoard(text.encodeToByteArray()).value, "test.kicad_pcb", Json.Object(emptyMap()), null, StillWorld, variant).rules
}

/** A via through a board, 0.6 mm wide with a hole of 0.3 mm, with [more] said about it. */
internal fun via(x: Int = 0, y: Int = 0, layers: String = "\"F.Cu\" \"B.Cu\"", more: String = ""): String =
    "(via (at $x $y) (size 0.6) (drill 0.3) (layers $layers) $more)"

/** A footprint with [parts] at 50, 50 or wherever [at] says. */
internal fun footprint(reference: String, parts: String, at: String = "50 50", side: String = "F", more: String = ""): String {
    val fields = listOf("Reference" to reference, "Value" to "10K").joinToString("") { (name, text) ->
        "(property \"$name\" \"$text\" (at 0 0) (layer \"$side.SilkS\") (hide yes) (effects (font (size 1 1) (thickness 0.15))))"
    }
    return "(footprint \"lib:R\" (layer \"$side.Cu\") (at $at) $fields $more $parts)"
}

internal val ExportedFile.text: String get() = content.decodeToString()

internal val ExportedFile.lines: List<String> get() = text.lines()

internal fun List<ExportedFile>.named(name: String): ExportedFile =
    checkNotNull(find { it.name == name }) { "no $name among ${map { it.name }}" }
