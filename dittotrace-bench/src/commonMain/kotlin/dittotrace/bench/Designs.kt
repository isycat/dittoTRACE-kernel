package dittotrace.bench

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.BoardSurroundings
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.files.readBoard
import dittotrace.board.files.writeBoard
import dittotrace.board.moved
import dittotrace.board.project.OpenedBoard
import dittotrace.board.project.openBoard
import dittotrace.board.zones.ZoneFiller
import dittotrace.expressions.Surroundings
import dittotrace.files.usualDrawingSheet
import dittotrace.geometry.Point
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.files.NetlistOrigin
import dittotrace.netlist.files.toKicad
import dittotrace.netlist.netlist
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.checks.CheckSettings
import dittotrace.schematic.checks.SchematicChecks
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.files.saveSchematic
import dittotrace.testkit.kicadFile
import dittotrace.schematic.connectivity.Connectivity as SchematicConnectivity

/** A design of KiCad's, from a small one to the largest there are, or one of anybody's where [path] begins with a `/`. */
internal class Design(val name: String, private val path: String) {
    private val files = HashMap<String, ByteArray?>()

    /** The bytes of a file, kept, so that no reading of files is timed. */
    fun file(path: String): ByteArray? =
        files.getOrPut(path) { if (path.startsWith("/")) readWhole(path) else runCatching { kicadFile(path) }.getOrNull() }

    val boardPath: String get() = "$path.kicad_pcb"
    val schematicPath: String get() = "$path.kicad_sch"

    fun board(): Board = readBoard(checkNotNull(file(boardPath))).value

    fun openedBoard(): OpenedBoard = checkNotNull(openBoard(boardPath, StillWorld, read = ::file))

    fun schematic(): Schematic = checkNotNull(loadSchematicProject(schematicPath, ::file)).schematic
}

internal val BOARDS = listOf(
    Design("pic_programmer", "demos/pic_programmer/pic_programmer"),
    Design("video", "demos/video/video"),
    Design("cm5_minima", "demos/cm5_minima/CM5_MINIMA_3"),
    Design("jetson", "demos/jetson-agx-thor-baseboard/jetson-agx-thor-baseboard"),
    Design("vme-wren", "demos/vme-wren/vme-wren"),
)

internal val OPERATIONS = setOf(
    "board open", "board save", "board open of the same", "board save of the same", "board open from one file", "board save to one file",
    "own board open", "own board open without copper", "own board first save", "own board save", "own board open from one file",
    "own board save to one file", "board nets", "board nets after edit", "zone fill", "board check", "board check after edit",
    "schematic open", "schematic save", "schematic nets", "schematic nets after edit", "schematic check", "schematic check after edit",
    "netlist", "board compare after edit", "board compare after a wire was moved",
    "project open as KiCad's", "project open", "project open from one file", "project save as KiCad's", "project save",
    "project save to one file",
)

internal object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

private val STEP = Point(100_000, 0)

/** This after a small move of its first part. */
internal fun Board.stepped(): Board {
    val handle = items.handles.first { items[it] is Footprint }
    return edited { set(handle, checkNotNull(items[handle]).moved(STEP)) }
}

internal fun boardCases(design: Design): List<Case> {
    val board by lazy { design.board() }
    val surroundings = BoardSurroundings(usualDrawingSheet())
    return listOf(
        Case("board open") { { design.board() } },
        Case("board save") { { writeBoard(board) } },
        Case("board nets") { { Connectivity.of(board).also { it.gapCount } } },
        Case("board nets after edit") {
            val before = Connectivity.of(board).also { it.gapCount }
            val after = board.stepped();
            { before.after(after).also { it.gapCount } }
        },
        Case("zone fill") {
            val opened = design.openedBoard();
            { ZoneFiller(opened.rules).fill() }
        },
        Case("board check") {
            val opened = design.openedBoard();
            { BoardReport.of(opened.rules, surroundings).violations.size }
        },
        Case("board check after edit") {
            val opened = design.openedBoard()
            val report = BoardReport.of(opened.rules, surroundings)
            report.violations.size
            val after = opened.rules.facts.board.stepped();
            { report.after(opened.rules.after(after)).violations.size }
        },
    )
}

internal fun schematicCases(design: Design): List<Case> {
    val schematic by lazy { design.schematic() }
    val nets by lazy { SchematicConnectivity(StillWorld).update(schematic, "") }
    val settings = CheckSettings()
    fun Schematic.stepped(): Schematic {
        val (path, file) = files.entries.first { (_, file) -> file.items.handles.any { file.items[it] is Symbol } }
        val handle = file.items.handles.first { file.items[it] is Symbol }
        val moved = (file.items[handle] as Symbol).let { it.copy(at = it.at + STEP) }
        return withFile(path, file.copy(items = file.items.edited { set(handle, moved) }))
    }
    return listOf(
        Case("schematic open") { { design.schematic() } },
        Case("schematic save") { { saveSchematic(schematic) } },
        Case("schematic nets") { { SchematicConnectivity(StillWorld).update(schematic, "") } },
        Case("schematic nets after edit") {
            val connectivity = SchematicConnectivity(StillWorld).also { it.update(schematic, "") }
            val after = schematic.stepped();
            { connectivity.update(after, "") }
        },
        Case("schematic check") { { SchematicChecks(StillWorld).check(schematic, nets, settings, "") } },
        Case("schematic check after edit") {
            val connectivity = SchematicConnectivity(StillWorld)
            val checks = SchematicChecks(StillWorld)
            checks.check(schematic, connectivity.update(schematic, ""), settings, "")
            val after = schematic.stepped();
            { checks.check(after, connectivity.update(after, ""), settings, "") }
        },
        Case("netlist") {
            {
                NetlistSource(
                    schematic,
                    nets,
                    StillWorld,
                    "",
                ).netlist(NetlistUse.BOARD).toKicad(NetlistOrigin(design.schematicPath, "", ""))
            }
        },
    )
}
