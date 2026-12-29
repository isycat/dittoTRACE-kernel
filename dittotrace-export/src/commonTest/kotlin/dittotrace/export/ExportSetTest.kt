package dittotrace.export

import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.StartPoint
import dittotrace.board.fabrication.ipc.IpcOptions
import dittotrace.board.fabrication.step.StepOptions
import dittotrace.board.fabrication.step.StepProblem
import dittotrace.board.files.readBoard
import dittotrace.board.project.openBoard
import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.files.SeparatedText
import dittotrace.files.embeddedFile
import dittotrace.files.with
import dittotrace.model.Layer
import dittotrace.packing.Zip
import dittotrace.parts.AssemblyHouse
import dittotrace.parts.PartsSource
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.pdf.SchematicPdfOptions
import dittotrace.schematic.pdf.SchematicSource
import dittotrace.testkit.kicadFile
import dittotrace.work.StopSign
import dittotrace.work.Stopped
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportSetTest {
    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private val stamp = ExportStamp("2026-01-31T12:00:00Z", "1")

    private fun read(path: String) = runCatching { kicadFile(path) }.getOrNull()

    private val source: ExportSource by lazy {
        val path = "demos/pic_programmer/pic_programmer"
        val schematic = checkNotNull(loadSchematicProject("$path.kicad_sch", ::read)).schematic
        ExportSource(
            checkNotNull(openBoard("$path.kicad_pcb", StillWorld, read = ::read)).rules,
            PartsSource(SchematicTexts(PlacedSymbols(schematic, ""), StillWorld)),
            SchematicSource(schematic, StillWorld),
        )
    }
    private val board get() = source.board.facts.board

    @Test
    fun theWholeSetHasAFolderForEachPurpose() {
        val choice = ExportChoice.wholeSet(board).copy(schematicDrawing = SchematicPdfOptions(), ipc = IpcOptions(), model = StepOptions())
        val set = ExportSet(source, choice, stamp)
        val made = set.make()
        val files = made.files
        assertEquals(set.files.map { it.path }, files.map { it.name })
        assertEquals(files.size, files.map { it.name }.toSet().size)
        assertEquals(setOf("fabrication", "assembly", "drawings", "3d"), files.map { it.name.substringBefore('/') }.toSet())
        assertTrue(files.all { it.content.isNotEmpty() })
        val drills = set.files.indexOfFirst { it.path.endsWith(".drl") }
        assertTrue(files[drills].content.contentEquals(set.make(set.files[drills]).files.single().content))
        // The models are in a library that is not at hand.
        assertEquals(setOf(StepProblem.Kind.MODEL_MISSING), made.problems.map { it.kind }.toSet())
        for (path in listOf(
            "assembly/pic_programmer-parts.csv",
            "assembly/pic_programmer-all-pos.csv",
            "drawings/pic_programmer-board.pdf",
            "3d/pic_programmer.step",
        )) {
            assertTrue(files.any { it.name == path }, path)
        }
        val unpacked = Zip.read(zipped(files))
        assertEquals(files.map { it.name }, unpacked.map { it.name })
        for ((file, entry) in files.zip(unpacked)) assertContentEquals(file.content, entry.bytes)
    }

    @Test
    fun aBoardHouseGetsTheKindsOfLayersThatAreOn() {
        fun layers(kinds: Set<LayerKind>) = ExportSet(source, ExportChoice.forBoardHouse(board, kinds), stamp).files.mapNotNull { it.layer }
        assertEquals(
            setOf(Layer.FRONT_COPPER, Layer.BACK_COPPER, Layer.EDGE_CUTS),
            layers(setOf(LayerKind.COPPER, LayerKind.OUTLINE)).toSet(),
        )
        val all = layers(LayerKind.entries.toSet())
        assertTrue(Layer.FRONT_MASK in all && Layer.FRONT_SILK in all && Layer.FRONT_FABRICATION !in all)
    }

    @Test
    fun placesCanCountFromTheBottomLeftOfTheBoard() {
        val choice = ExportChoice.wholeSet(board).startingAt(StartPoint.BOTTOM_LEFT)
        val files = ExportSet(source, choice, stamp).make().files
        val outline = files.single { "Edge_Cuts" in it.name }.content.decodeToString()
        val places = Regex("X(-?\\d+)Y(-?\\d+)").findAll(outline).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        assertEquals(0 to 0, places.minOf { it.first } to places.minOf { it.second })
        val drills = files.single { it.name.endsWith("-PTH.drl") }.content.decodeToString()
        assertTrue(Regex("""\nX[\d.]+Y[\d.]+\n""") in drills && "X-" !in drills && "Y-" !in drills)
        val keys = files.filter {
            it.name.endsWith(".gbr")
        }.map { it.content.decodeToString().substringAfter("SameCoordinates,").substringBefore('*') }
        assertTrue(keys.distinct().single().startsWith("PX"))
    }

    @OptIn(ExperimentalAtomicApi::class)
    @Test
    fun theOneWhoWaitsHearsOfEachFileAndCanStop() {
        val set = ExportSet(source, ExportChoice.forBoardHouse(board).copy(drills = DrillOptions(hasReport = true)), stamp)
        val heard = AtomicInt(0)
        val finished = AtomicInt(0)
        set.make { step ->
            assertEquals(set.files.size, step.count)
            heard.incrementAndFetch()
            if (step.done == step.count) finished.incrementAndFetch()
        }
        assertEquals(set.files.size * 2, heard.load())
        assertEquals(1, finished.load())
        assertFailsWith<Stopped> { set.make(StopSign { true }) }
    }

    @Test
    fun theZipFileIsNamedAfterTheBoardAndItsRevision() {
        val revision = board.titleBlock.revision
        assertEquals("pic_programmer" + (if (revision.isEmpty()) "" else " rev $revision") + ".zip", archiveName(source))
    }

    @Test
    fun anAssemblyHouseGetsListsThatFitTogether() {
        for (house in AssemblyHouse.ALL) {
            val files = ExportSet(source, ExportChoice.forAssembly(board, house), stamp).make().files.associate {
                it.name to
                    it.content.decodeToString()
            }
            val list = SeparatedText(files.getValue("assembly/pic_programmer-parts.csv"))
            val places = SeparatedText(files.getValue("assembly/pic_programmer-all-pos.csv"))
            val listed = list.rows.flatMap { it["Designator"].split(',') }
            val placed = places.rows.map { it["Designator"] }
            val problems = source.assemblyProblems(house).associate { it.kind to it.references }
            assertEquals((listed - placed.toSet()).toSet(), problems[AssemblyProblem.Kind.NOT_PLACED].orEmpty().toSet())
            assertEquals((placed - listed.toSet()).toSet(), problems[AssemblyProblem.Kind.NOT_LISTED].orEmpty().toSet())
            // No part of this design names a number to order it by.
            assertEquals(listed.toSet() intersect placed.toSet(), problems.getValue(AssemblyProblem.Kind.NO_NUMBER).toSet())
        }
    }

    @Test
    fun aBoardIsNotMadeInAnotherFontUnlessThatIsWanted() {
        val font = embeddedFile("noto.ttf", kicadFile("qa/resources/fonts/NotoSans-Regular.ttf"))
        fun set(text: String, face: String, layer: String, takesOtherFonts: Boolean = false): ExportSet {
            val file = """(kicad_pcb (version 20241229) (generator "t") (layers (0 "F.Cu" signal) (2 "B.Cu" signal) (5 "F.SilkS" user) (35 "F.Fab" user))
                (gr_text "$text" (at 100 100) (layer "$layer") (uuid "00000000-0000-4000-8000-000000000001")
                  (effects (font (face "$face") (size 2 2)))))"""
            val board = readBoard(file.encodeToByteArray()).value.let { it.copy(embedded = it.embedded.with(font)) }
            val opened = openBoard(board, "a.kicad_pcb", Json.Object(emptyMap()), null, StillWorld)
            val choice = ExportChoice.forBoardHouse(board).copy(takesOtherFonts = takesOtherFonts)
            return ExportSet(ExportSource(opened.rules), choice, stamp)
        }
        fun ExportSet.print() = make().files.single { "F_Silk" in it.name }.content

        assertEquals(setOf("Lost Sans"), assertFailsWith<FontsMissing> { set("Ab", "Lost Sans", "F.SilkS").make() }.fonts)
        val replaced = set("Ab", "Lost Sans", "F.SilkS", takesOtherFonts = true).print()
        assertFalse(replaced.contentEquals(set("Ab", "Noto Sans", "F.SilkS").print()))
        // Nobody would see these on the board.
        assertEquals(emptySet(), set("", "Lost Sans", "F.SilkS").missingFonts)
        assertEquals(emptySet(), set("Ab", "Lost Sans", "F.Fab").missingFonts)
    }
}
