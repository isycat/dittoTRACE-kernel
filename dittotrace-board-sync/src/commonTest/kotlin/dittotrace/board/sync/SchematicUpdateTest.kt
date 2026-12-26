package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.files.text
import dittotrace.model.LibraryId
import dittotrace.model.Severity
import dittotrace.model.StackedPins
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.netlist
import dittotrace.netlist.text
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.Spin
import dittotrace.schematic.connectivity.Connectivity
import dittotrace.schematic.files.loadSchematicProject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchematicUpdateTest {
    private fun pin(number: String, x: Int, y: Int, turn: Int = 0) =
        "(pin passive line (at $x $y $turn) (length 2.54) (name \"\") (number \"$number\"))"

    private val library = """
        (symbol "T:R" (in_bom yes) (on_board yes) (property "Reference" "R" (at 0 0 0)) (property "Value" "R" (at 0 0 0))
          (symbol "R_1_1" ${pin("1", -10, 0)} ${pin("2", 10, 0, 180)}))
        (symbol "T:DUAL" (in_bom yes) (on_board yes) (property "Reference" "U" (at 0 0 0)) (property "Value" "DUAL" (at 0 0 0))
          (symbol "DUAL_1_1" ${pin("1", -10, 0)} ${pin("2", 10, 0, 180)})
          (symbol "DUAL_2_1" ${pin("3", -10, 0)} ${pin("4", 10, 0, 180)}))
    """.trimIndent()

    private fun symbol(
        source: String,
        id: Int,
        reference: String,
        y: Int,
        sheets: List<String> = listOf("/${id(900)}"),
        unit: Int = 1,
        extra: String = "",
    ) = """
        (symbol (lib_id "T:$source") (at 100 $y 0) (unit $unit) (in_bom yes) (on_board yes) (dnp no) (uuid "${id(id)}")
          (property "Reference" "$reference" (at 100 $y 0)) (property "Value" "1k" (at 100 $y 0))
          (property "Footprint" "TestLib:R_0603" (at 100 $y 0)) $extra
          (instances (project "t" ${sheets.joinToString("") { "(path \"$it\" (reference \"$reference\") (unit $unit))" }})))
    """.trimIndent()

    private fun label(kind: String, name: String, x: Int, y: Int, id: Int): String {
        val shape = if (kind == "label") "" else "(shape input)"
        return "($kind \"$name\" $shape (at $x $y 0) (effects (font (size 1.27 1.27))) (uuid \"${id(id)}\"))"
    }

    private fun sheet(id: Int, items: String) =
        "(kicad_sch (version 20250114) (generator \"t\") (uuid \"${id(id)}\") (paper \"A4\") (lib_symbols $library) $items)"

    private fun source(vararg files: Pair<String, String>): NetlistSource {
        val byName = files.toMap()
        val schematic = checkNotNull(loadSchematicProject("t.kicad_sch") { byName[it]?.encodeToByteArray() }).schematic
        return source(schematic)
    }

    private fun source(schematic: Schematic) =
        NetlistSource(schematic, Connectivity(StillWorld).update(schematic, ""), StillWorld, "", { emptySet() })

    private fun NetlistSource.onBoard(): Board = board("").updatedBy(netlist(NetlistUse.BOARD)).board

    private fun NetlistSource.symbol(reference: String): PlacedSymbol = symbols.all.single { symbols.reference(it) == reference }

    private fun NetlistSource.after(board: Board, options: SchematicUpdateOptions = SchematicUpdateOptions(updatesNets = true)) =
        updatedFrom(board, options, Random(1))

    private fun Board.with(reference: String, change: (Footprint) -> Footprint): Board {
        val footprint = footprint(reference)
        return edited { set(handles.getValue(footprint.id), change(footprint)) }
    }

    /** This with the nets of the pads of a footprint exchanged for others, by number. */
    private fun Board.wired(reference: String, vararg nets: Pair<String, String>): Board {
        val names = nets.toMap()
        val all = this.nets.edited { for (name in names.values) named(name) }
        return copy(nets = all).with(reference) { footprint ->
            footprint.copy(
                pads = footprint.pads.map { pad ->
                    names[pad.number]?.let { pad.copy(net = checkNotNull(all.find(it))) } ?: pad
                },
            )
        }
    }

    private val plain = source(
        "t.kicad_sch" to sheet(
            900,
            symbol(
                "R",
                1,
                "R1",
                100,
            ) + symbol("R", 2, "R2", 120) + label("label", "IN", 90, 100, 11) + label("label", "OUT", 110, 100, 12) +
                label("label", "OUT", 90, 120, 13) + label("global_label", "GND", 110, 120, 14),
        ),
    )

    private fun Schematic.labels(file: String = "t.kicad_sch") = files.getValue(file).items.items.filterIsInstance<Label>().associate {
        it.id to
            it.text
    }

    @Test
    fun whatIsAsOnTheBoardStays() {
        val update = plain.after(plain.onBoard(), SchematicUpdateOptions(updatesNets = true, updatesFields = true, swapsPins = true))
        assertEquals(emptyList(), update.notes)
        assertEquals(
            plain.symbols.schematic.files.getValue("t.kicad_sch").items.items,
            update.schematic.files.getValue("t.kicad_sch").items.items,
        )
    }

    @Test
    fun whatTheBoardSaysOfAPartIsTakenOver() {
        val board = plain.onBoard().with("R1") { footprint ->
            val fields = footprint.fields.map {
                when (it.name) {
                    "Reference" -> it.withValue("R7")
                    "Value" -> it.withValue("22k")
                    else -> it
                }
            }
            footprint.copy(
                source = checkNotNull(LibraryId.parse("TestLib:R_0805")),
                fields = fields + fields[1].copy(name = "MPN", text = fields[1].text.copy(id = uuid(77))).withValue("X1"),
                attributes = footprint.attributes + Footprint.Attribute.NOT_FITTED,
            )
        }
        val update = plain.after(board, SchematicUpdateOptions(updatesFields = true))
        assertEquals(5, update.changeCount)
        val after = source(update.schematic)
        val symbol = after.symbol("R7")
        assertEquals("22k", after.text(symbol, FieldKind.VALUE))
        assertEquals("TestLib:R_0805", after.text(symbol, FieldKind.FOOTPRINT))
        assertTrue(symbol.symbol.attributes.isNotFitted)
        assertEquals("X1", symbol.symbol.fields.single { it.name == "MPN" }.text)
        assertEquals(emptyList(), board.differencesFrom(after.netlist(NetlistUse.BOARD)))
    }

    @Test
    fun aNetIsRenamedAllOverTheSheet() {
        val board = plain.onBoard().wired("R1", "2" to "MIDDLE").wired("R2", "1" to "MIDDLE", "2" to "Net-(R2-Pad2)")
        val update = plain.after(board)
        assertEquals(1, update.changeCount + update.errorCount)
        assertEquals(mapOf(uuid(11) to "IN", uuid(12) to "MIDDLE", uuid(13) to "MIDDLE", uuid(14) to "GND"), update.schematic.labels())
        val apart = plain.after(plain.onBoard().wired("R1", "2" to "MIDDLE"))
        assertEquals(0 to 1, apart.changeCount to apart.errorCount)
    }

    @Test
    fun aNetWithoutANameGetsALabel() {
        val bare = source("t.kicad_sch" to sheet(900, symbol("R", 1, "R1", 100) + label("label", "IN", 90, 100, 11)))
        val update = bare.after(bare.onBoard().wired("R1", "2" to "NEW"))
        assertEquals(1, update.changeCount)
        val label = update.schematic.files.getValue("t.kicad_sch").items.items.filterIsInstance<Label>().single { it.text == "NEW" }
        assertEquals(Spin.RIGHT, label.spin)
        assertEquals(listOf("/IN", "/NEW"), source(update.schematic).netlist(NetlistUse.BOARD).nets.map { it.name }.sorted())
    }

    @Test
    fun aNetIsRenamedInAllSheets() {
        val paths = listOf("/${id(900)}/${id(901)}", "/${id(900)}/${id(902)}")
        fun shown(id: Int, y: Int, net: Int) = """
            (sheet (at 50 $y) (size 20 10) (uuid "${id(
            id,
        )}") (property "Sheetname" "S$id" (at 50 $y 0)) (property "Sheetfile" "s.kicad_sch" (at 50 $y 0))
              (pin "PORT" input (at 70 ${y + 5} 0) (uuid "${id(
            id + 10,
        )}")) (instances (project "t" (path "/${id(900)}" (page "${id - 899}")))))
            ${symbol("R", net, "R$net", y + 5).replace("(at 100 ${y + 5} 0)", "(at 80 ${y + 5} 0)")}
        """.trimIndent()
        val part = symbol(
            "R",
            5,
            "R5",
            100,
            sheets = paths,
        ).replaceFirst("(path \"${paths[1]}\" (reference \"R5\")", "(path \"${paths[1]}\" (reference \"R6\")")
        val source = source(
            "t.kicad_sch" to sheet(900, shown(901, 20, 1) + shown(902, 60, 2)),
            "s.kicad_sch" to sheet(903, part + label("hierarchical_label", "PORT", 90, 100, 21)),
        )
        val board = source.onBoard()
        assertEquals("/S901/PORT", board.netOf("R5", "1"))
        assertEquals("/S901/PORT", board.netOf("R1", "1"))
        val update = source.after(
            board.wired("R5", "1" to "/S901/DATA").wired("R1", "1" to "/S901/DATA").wired("R6", "1" to "/S902/DATA").wired(
                "R2",
                "1" to "/S902/DATA",
            ),
        )
        assertEquals(0, update.errorCount)
        assertEquals(mapOf(uuid(21) to "DATA"), update.schematic.labels("s.kicad_sch"))
        val pins = update.schematic.files.getValue("t.kicad_sch").items.items.filterIsInstance<Sheet>().flatMap { it.pins }
        assertEquals(listOf("DATA", "DATA"), pins.map { it.name })
        assertEquals("/S902/DATA", source(update.schematic).onBoard().netOf("R2", "1"))
    }

    private fun dual(extra: String = "") = source(
        "t.kicad_sch" to sheet(
            900,
            symbol("DUAL", 1, "U1", 100) + symbol("DUAL", 2, "U1", 120, unit = 2) + label("label", "A", 90, 100, 11) +
                label("label", "B", 110, 100, 12) + label("label", "C", 90, 120, 13) + label("label", "D", 110, 120, 14) + extra,
        ),
    )

    private val dualLibrary = libraries(resistor("REF**", "1" to "", "2" to "", "3" to "", "4" to ""))

    private fun NetlistSource.dualBoard() = board("").updated(netlist(NetlistUse.BOARD), dualLibrary, random = Random(1)).board

    @Test
    fun unitsTakeEachOthersPlace() {
        val source = dual()
        val board = source.dualBoard().wired("U1", "1" to "/C", "2" to "/D", "3" to "/A", "4" to "/B")
        val update = source.after(board)
        assertEquals(2 to 0, update.changeCount to update.errorCount)
        val after = source(update.schematic)
        assertEquals(mapOf(uuid(1) to 2, uuid(2) to 1), after.symbols.all.associate { it.symbol.id to it.unit })
        assertEquals(emptyList(), board.differencesFrom(after.netlist(NetlistUse.BOARD)))
        assertEquals(4, source.after(board, SchematicUpdateOptions(updatesNets = true, swapsUnits = false)).changeCount)
    }

    @Test
    fun pinsTakeEachOthersPlaceWhereThatIsAllowed() {
        val source = dual()
        val board = source.dualBoard().wired("U1", "1" to "/B", "2" to "/A")
        val swapped = source.after(board, SchematicUpdateOptions(updatesNets = true, swapsPins = true))
        assertEquals(1 to 0, swapped.changeCount to swapped.errorCount)
        val after = source(swapped.schematic)
        assertEquals(emptyList(), board.differencesFrom(after.netlist(NetlistUse.BOARD)))
        assertEquals(setOf("T:R", "T:DUAL", "DUAL_1"), swapped.schematic.files.getValue("t.kicad_sch").symbols.keys)
        val renamed = source.after(board)
        assertEquals(2, renamed.changeCount)
        assertEquals("B", renamed.schematic.labels()[uuid(11)])
    }

    @Test
    fun padsAreThoseThatPinsAreMappedTo() {
        val source = dual()
        fun mapped(edits: Map<String, String>): PlacedSymbol =
            source.symbol("U1A").let { it.copy(symbol = it.symbol.copy(pinMap = PinMapChoice(edits = edits))) }
        val nets = mapOf("3" to "A_IN", "4" to "A_OUT", "5" to "A_IN")
        assertEquals(mapOf("1" to "A_IN", "2" to "A_OUT"), source.boardNets(mapped(mapOf("1" to "[3,5]", "2" to "4")), nets))
        assertNull(source.boardNets(mapped(mapOf("1" to "[3,5]")), nets + ("5" to "OTHER")))
        assertNull(source.boardNets(mapped(mapOf("1" to "[3,5]")), nets - "5"))
        val identity = source.symbol("U1A").let {
            it.copy(symbol = it.symbol.copy(pinMap = PinMapChoice(PinMapChoice.Mode.IDENTITY, edits = mapOf("1" to "3"))))
        }
        assertEquals(mapOf("1" to "X", "2" to ""), source.boardNets(identity, mapOf("1" to "X", "3" to "Y")))
        assertEquals(listOf("1", "2"), StackedPins.parse("[1,2]").expanded())
    }

    @Test
    fun whatOnlyOneSideHasIsReported() {
        val alone = plain.after(board(resistor("R1", "1" to "IN", symbol = 1) + resistor("X1", symbol = 50) + resistor("X2")))
        assertEquals(1, alone.errorCount)
        assertEquals(2, alone.notes.count { it.severity == Severity.WARNING })
        val byReference = plain.after(board(resistor("R1") + resistor("R2")), SchematicUpdateOptions(matchesBySymbol = false))
        assertEquals(0, byReference.errorCount)
    }

    @Test
    fun changesOfTheBoardAreTakenOverOneByOne() {
        val board = plain.onBoard().wired("R1", "2" to "MID").wired("R2", "1" to "MID")
            .with("R1") { it.copy(fields = it.fields.map { field -> if (field.name == "Value") field.withValue("2k") else field }) }
            .with("R2") { it.copy(fields = it.fields.map { field -> if (field.name == "Reference") field.withValue("R5") else field }) }
        val options = SchematicUpdateOptions(updatesNets = true)
        val changes = plain.after(board, options).notes.changes()
        assertEquals(setOf(ChangeId.Kind.VALUE, ChangeId.Kind.REFERENCE, ChangeId.Kind.NET), changes.map { it.id.kind }.toSet())
        assertEquals(3, changes.size)
        val none = plain.updatedFrom(board, options, Random(1)) { false }
        assertEquals(plain.symbols.schematic.files, none.schematic.files)
        var schematic = plain
        for (change in changes) schematic = source(schematic.updatedFrom(board, options, Random(1)) { it == change.id }.schematic)
        assertEquals(emptyList(), schematic.after(board, options).notes)
        assertEquals("2k", schematic.symbol("R1").symbol.field(FieldKind.VALUE)?.text)
        schematic.symbol("R5")
    }
}
