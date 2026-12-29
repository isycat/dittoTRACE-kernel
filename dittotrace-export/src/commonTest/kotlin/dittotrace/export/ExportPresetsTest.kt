package dittotrace.export

import dittotrace.board.Board
import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.ExcellonFormat
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.PlacementColumn
import dittotrace.board.fabrication.PlacementCorrection
import dittotrace.board.fabrication.StartPoint
import dittotrace.board.files.readBoard
import dittotrace.board.project.openBoard
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.files.Preset
import dittotrace.files.Presets
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportPresetsTest {
    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private val board: Board by lazy { readBoard(kicadFile("demos/pic_programmer/pic_programmer.kicad_pcb")).value }

    private fun files(settings: ExportSettings, kinds: Set<ExportKind> = settings.files): Map<String, String> {
        val opened = openBoard(board, "a.kicad_pcb", Json.Object(emptyMap()), null, StillWorld)
        val set = ExportSet(ExportSource(opened.rules), settings.choice(board, kinds), ExportStamp("2026-01-31T12:00:00Z", "1"))
        return set.make().files.associate { it.name to it.content.decodeToString() }
    }

    private val inches = ExportPresets.JLCPCB.settings.run {
        copy(drills = drills.copy(excellon = checkNotNull(drills.excellon).copy(isMetric = false)))
    }

    @Test
    fun theFilesForJlcpcbAreAsItsGuideHasThem() {
        assertTrue(ExportPresets.JLCPCB.settings.gerbers.plot.keepsSilkOffOpenings)
        val files = files(ExportPresets.JLCPCB.settings)
        assertTrue(listOf("gtl", "gbl", "gts", "gto", "gm1").all { end -> files.keys.any { it.endsWith(".$end") } }, files.keys.toString())
        assertTrue(files.entries.single { it.key.endsWith(".gtl") }.value.contains("\n%TF.FileFunction,"))
        val drills = files.filterKeys { it.endsWith(".drl") }
        assertEquals(2, drills.size)
        assertTrue(drills.values.all { "\nMETRIC\n" in it })
    }

    @Test
    fun theFilesForPcbwayAreAsItsPagesShowThem() {
        val files = files(ExportPresets.PCBWAY.settings)
        val copper = files.entries.single { "TF.FileFunction,Copper,L1,Top" in it.value && it.key.endsWith(".gbr") }.value
        assertTrue("%TF" !in copper && "%TO" !in copper && "G04 #@! TF.FileFunction," in copper)
        assertTrue(files.filterKeys { it.endsWith(".drl") }.values.all { "\nMETRIC\n" in it })
        assertTrue(files.keys.none { it.endsWith(".gtl") })
    }

    @Test
    fun drillFilesCanBeInInches() {
        val drills = files(inches, setOf(ExportKind.DRILLS))
        assertEquals(2, drills.size)
        assertTrue(drills.values.all { "\nINCH\n" in it && "METRIC" !in it })
    }

    @Test
    fun onlyWhatIsAskedForIsMade() {
        val settings = ExportPresets.DITTOTRACE.settings.copy(start = StartPoint.BOTTOM_LEFT, hasFolders = false)
        val corrections = listOf(PlacementCorrection("SO", 90.0))
        val choice = settings.choice(board, setOf(ExportKind.PLACEMENT, ExportKind.LAYERS_PDF), corrections)
        assertEquals(ExportChoice(placement = choice.placement, layersDrawing = choice.layersDrawing), choice)
        assertEquals(corrections, choice.placement?.corrections)
        assertEquals(StartPoint.BOTTOM_LEFT, choice.placement?.start)
        assertEquals(setOf("a-all-pos.csv", "a-layers.pdf"), files(settings, setOf(ExportKind.PLACEMENT, ExportKind.LAYERS_PDF)).keys)
    }

    @Test
    fun changedSettingsAreToldFromThoseOfThePreset() {
        val preset = ExportPresets.JLCPCB.settings
        assertFalse(preset.copy().isChangedFrom(preset))
        assertTrue(inches.isChangedFrom(preset))
        assertTrue(preset.copy(drills = DrillOptions(excellon = null)).isChangedFrom(preset))
        val layout = preset.placement.layout
        val retitled = layout.copy(
            columns = layout.columns.map { (column, title) ->
                column to
                    if (column == PlacementColumn.X) "X" else title
            },
        )
        assertTrue(preset.copy(placement = preset.placement.copy(layout = retitled)).isChangedFrom(preset))
        // These are for the board and the person, and not for the preset.
        val corrected = preset.placement.copy(corrections = listOf(PlacementCorrection("SO", 90.0)), start = StartPoint.BOTTOM_LEFT)
        assertFalse(preset.copy(placement = corrected).isChangedFrom(preset))
    }

    @Test
    fun shippedPresetsStayAsTheyAre() {
        val presets = ExportPresets.none()
        assertEquals(listOf("dittoTRACE", "LCSC parts", "PCBWay"), presets.all.map { it.name })
        assertTrue(presets.all.all { presets.isShipped(it.name) })
        assertFailsWith<IllegalArgumentException> { presets.without("LCSC parts") }
        assertFailsWith<IllegalArgumentException> { presets.withRenamed("LCSC parts", "Mine") }
        assertFailsWith<IllegalArgumentException> { presets.withChanged("LCSC parts", inches) }
        assertFailsWith<IllegalArgumentException> { presets.withNew("lcsc parts ", inches) }
    }

    @Test
    fun aCopyCanBeChangedRenamedAndRemoved() {
        val name = ExportPresets.none().nameForCopy("LCSC parts")
        assertEquals("LCSC parts 2", name)
        val presets = ExportPresets.none().withNew(name, inches)
        assertEquals("LCSC parts 3", presets.nameForCopy(name))
        assertFalse(presets.isShipped(name))
        assertEquals(Presets.NameProblem.TAKEN, presets.nameProblem("lcsc parts 2"))
        assertNull(presets.nameProblem("lcsc parts 2", current = name))
        assertEquals(Presets.NameProblem.EMPTY, presets.nameProblem(" "))
        val renamed = presets.withRenamed(name, " In inches ").withChanged("In inches", ExportSettings())
        assertEquals(listOf(Preset("In inches", ExportSettings())), renamed.own)
        assertEquals(emptyList(), renamed.without("In inches").own)
    }

    @Test
    fun presetsAreReadAsTheyWereWritten() {
        val presets = ExportPresets.shipped.fold(ExportPresets.none().withNew("In inches", inches)) { all, preset ->
            all.withNew(all.nameForCopy(preset.name), preset.settings)
        }.withNew("Gerber drills", ExportSettings(drills = DrillOptions(excellon = null)))
        val text = presets.write()
        val read = assertNotNull(ExportPresets.read(text))
        assertEquals(presets.own, read.own)
        assertEquals(text, read.write())
    }

    /** Saved presets have to be read by later versions, so no word of these may change. */
    @Test
    fun theWordsOfAFileStayTheSame() {
        val text = """{"export presets": [{"name": "Mine", "settings": {
            "files": ["gerbers", "ipc 2581", "drawing for making"], "house": "PCBWay", "start": "bottom left", "layers": ["copper", "outline"],
            "gerbers": {"protel endings": true, "x2": false, "on all layers": ["Edge.Cuts"]},
            "drills": {"metric": false, "zeros": "no trailing", "milled slots": false},
            "ipc-2581": {"purpose": "assembly", "sections": ["pad stacks"]},
            "parts list": {"most on line": 20, "filter for": "all columns", "columns": [{"field": "Value", "title": "Comment", "shown": true,
                "grouping": true, "other fields": ["Val"], "without library": false}]},
            "placement": {"columns": [{"shows": "turn", "title": "Rotation"}]},
            "pdf": {"paper": "A4", "holes": "small"}}}]}"""
        val settings = assertNotNull(ExportPresets.read(text)).own.single().settings
        assertEquals(setOf(ExportKind.GERBERS, ExportKind.IPC_2581, ExportKind.DRAWING_FOR_MAKING), settings.files)
        assertEquals(
            ExcellonFormat(isMetric = false, zeros = ExcellonFormat.Zeros.NO_TRAILING, millsSlots = false),
            settings.drills.excellon,
        )
        assertEquals(listOf(PlacementColumn.TURN to "Rotation"), settings.placement.layout.columns)
        assertEquals("Comment", settings.parts.options.columns.single().title)
        assertEquals(20, settings.parts.options.mostOnLine)
        // What the file does not say is as usual.
        assertTrue(settings.gerbers.hasJobFile)
    }

    @Test
    fun aPresetThatIsNotUnderstoodIsKeptButNotUsed() {
        fun file(settings: String) =
            """{"export presets": [{"name": "Newer", "settings": $settings}, {"name": "pcbway", "settings": {}}]}"""
        for (settings in listOf(
            """{"gerbers": {"x3": true}}""",
            """{"start": "middle"}""",
            """{"gerbers": {"decimals": 9}}""",
            """{"gerbers": true}""",
            """{"files": [1]}""",
            """{"start": null}""",
            "[]",
        )) {
            val read = assertNotNull(ExportPresets.read(file(settings)), settings)
            assertEquals(listOf("Newer"), read.unreadable, settings)
            // A name that is shipped by now makes way.
            assertEquals(listOf("pcbway 2"), read.own.map { it.name })
            assertEquals(Presets.NameProblem.TAKEN, read.nameProblem("newer"))
            assertEquals(read.unreadable, ExportPresets.read(read.write())?.unreadable)
            assertEquals(emptyList(), read.without("Newer").unreadable)
        }
        for (text in listOf("", "{", "{}", "[]", """{"export presets": [1]}""")) assertNull(ExportPresets.read(text), text)
    }
}
