package dittotrace.board.fabrication

import dittotrace.board.rules.RuleBook
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DrillFilesTest {
    private val gerber = DrillOptions(excellon = null, listsMaskedVias = true)

    private fun files(book: RuleBook, options: DrillOptions = DrillOptions()) = drillFiles(book.facts, options, STAMP)

    private fun names(book: RuleBook, options: DrillOptions = DrillOptions()) = files(book, options).map { it.name }

    private val backDrilled = book(
        via(
            more = "(backdrill (size 0.2) (layers \"F.Cu\" \"In3.Cu\")) " +
                "(front_post_machining countersink (size 0.6) (depth 0.15) (angle 90))",
        ),
        copper = 6,
    )

    private fun twoDrills(first: String, second: String) = book(first + second, copper = 6)

    @Test
    fun anExcellonFileListsItsToolsThenTheirHoles() {
        val slot = "(pad \"1\" thru_hole oval (at 0 0) (size 3 2) (drill oval 2 1) (layers \"*.Cu\"))"
        val file = files(book(via(1, 2) + via(-3, 0) + footprint("J1", slot))).named("test-PTH.drl")
        val expected = """
            M48
            ; DRILL file dittoTRACE 1.2 date 2026-01-31T12:00:00+01:00
            ; FORMAT={-:-/ absolute / metric / decimal}
            ; #@! TF.CreationDate,2026-01-31T12:00:00+01:00
            ; #@! TF.GenerationSoftware,ditto,dittoTRACE,1.2
            ; #@! TF.FileFunction,Plated,1,2,PTH
            FMAT,2
            METRIC
            ; #@! TA.AperFunction,ViaDrill
            T1C0.300
            ; #@! TA.AperFunction,ComponentDrill
            T2C1.000
            %
            G90
            G05
            T1
            X-3.0Y0.0
            X1.0Y-2.0
            T2
            G00X49.5Y-50.0
            M15
            G01X50.5Y-50.0
            M16
            G05
            M30

        """.trimIndent()
        assertEquals(expected, file.text)
    }

    @Test
    fun zerosAreLeftOutAsAsked() {
        fun place(zeros: ExcellonFormat.Zeros, isMetric: Boolean = true, isMirrored: Boolean = false): String {
            val format = ExcellonFormat(isMetric, zeros, isMirrored, isMinimal = true, isMerged = true)
            return files(book(via(10, 2)), DrillOptions(format)).single().lines.dropWhile { it != "T1" }[1]
        }
        assertEquals("X10000Y-2000", place(ExcellonFormat.Zeros.NO_LEADING))
        assertEquals("X01Y-002", place(ExcellonFormat.Zeros.NO_TRAILING))
        assertEquals("X010000Y-002000", place(ExcellonFormat.Zeros.ALL))
        assertEquals("X010000Y002000", place(ExcellonFormat.Zeros.ALL, isMirrored = true))
        assertEquals("X0.3937Y-0.0787", place(ExcellonFormat.Zeros.DECIMAL, isMetric = false))
    }

    @Test
    fun slotsAreDrilledInOneWayWhereAsked() {
        val slot = "(pad \"\" np_thru_hole oval (at 0 0) (size 1 2) (drill oval 1 2) (layers \"*.Cu\"))"
        val options = DrillOptions(ExcellonFormat(millsSlots = false))
        assertContains(files(book(footprint("H1", slot)), options).named("test-NPTH.drl").text, "T1\nX50.0Y-49.5G85X50.0Y-50.5\nG05\n")
    }

    @Test
    fun boardDefaultsMakeProtectionFiles() {
        val files = files(kicadBook("drc_via_stack/FillFromBoardHonoursTheBoardDefault"), gerber)
        assertEquals(2, files.count { "-filling-" in it.name })
        val tenting = files.single { "-tenting-" in it.name }
        assertTrue(tenting.name.endsWith("-tenting-front.gbr"))
        assertContains(tenting.text, "%TF.FileFunction,Other,Tenting-Front*%")
    }

    private fun functions(path: String): Set<String> = files(kicadBook(path)).filter { it.name.endsWith(".drl") }.flatMap { it.lines }
        .filter { it.startsWith("; #@! TA.AperFunction,") }.map { it.substringAfter(',') }.toSet()

    @Test
    fun excellonToolsHaveTheFunctionsOfGerberDrills() {
        val roles = functions("odbpp/pad_roles")
        assertEquals(setOf("ViaDrill", "ComponentDrill", "ComponentDrill,PressFit", "MechanicalDrill"), roles)
        assertContains(functions("issue19325/issue19325"), "CastellatedDrill")
        assertContains(functions("odbpp/pad_backdrill"), "BackDrill")
    }

    @Test
    fun widenedPadsAreBackDrills() {
        val files = files(kicadBook("odbpp/pad_backdrill"), gerber).filter { "Backdrill" in it.name && it.name.endsWith("-drl.gbr") }
        assertTrue(files.isNotEmpty())
        for (file in files) {
            assertContains(file.text, "TA.AperFunction,BackDrill")
            assertFalse("TA.AperFunction,ComponentDrill" in file.text)
        }
    }

    @Test
    fun bareHolesAreMechanical() {
        val file = files(kicadBook("odbpp/pad_roles"), gerber).single { "NPTH" in it.name && it.name.endsWith("-drl.gbr") }
        assertContains(file.text, "TA.AperFunction,MechanicalDrill")
        assertFalse("TA.AperFunction,ComponentDrill" in file.text)
        assertEquals(1, file.lines.count { it == "G04 aperture for slot hole*" })
    }

    @Test
    fun widerHolesAreNotProtectedAsTheirViasAre() {
        val book = kicadBook("issue25021/backdrill")
        val names = names(book, gerber)
        assertEquals(1, names.count { it.endsWith("-tenting-front.gbr") })
        assertEquals(1, names.count { it.endsWith("-tenting-back.gbr") })
        assertFalse(names.any { "Backdrill" in it && "tenting" in it })
    }

    @Test
    fun backDrillsHaveFilesOfTheirOwn() {
        val files = files(backDrilled)
        assertEquals(listOf("test-PTH.drl", "test_Backdrills_Drill_1_4.drl", "test-NPTH.drl"), files.map { it.name })
        val wider = files.named("test_Backdrills_Drill_1_4.drl").text
        assertContains(wider, "TF.FileFunction,NonPlated,1,4,Blind")
        assertContains(wider, "; Backdrill")
        assertContains(wider, "post-machining")
        assertContains(files.named("test-PTH.drl").text, "; Post-machining front countersink dia 0.600mm depth 0.150mm angle 90deg")

        val drawn = files(backDrilled, gerber).named("test_Backdrills_Drill_1_4-drl.gbr").text
        assertContains(drawn, "%TA.AperFunction,BackDrill*%")
        assertContains(drawn, "%TF.FileFunction,NonPlated,1,4,Blind,Drill*%")
    }

    @Test
    fun backDrillsComeFromBothSides() {
        val front = "(backdrill (size 0.4) (layers \"F.Cu\" \"In1.Cu\"))"
        val back = "(tertiary_drill (size 0.4) (layers \"B.Cu\" \"In3.Cu\"))"
        val expected = listOf("test_Backdrills_Drill_1_2.drl", "test_Backdrills_Drill_6_4.drl")
        val two = names(twoDrills(via(more = front), via(5, more = back))).filter { "Backdrill" in it }
        val same = names(twoDrills(via(more = "$front $back"), "")).filter { "Backdrill" in it }
        assertEquals(expected, two.sorted())
        assertEquals(expected, same.sorted())
    }

    private fun widenedPad(x: Int, end: String) =
        "(pad \"1\" thru_hole circle (at $x 0) (size 2 2) (drill 1.475) (layers \"*.Cu\" \"*.Mask\") " +
            "(tertiary_drill (size 2) (layers \"B.Cu\" \"$end\")))"

    @Test
    fun padsAndViasShareABackDrillFile() {
        val via = "(via (at 0 0) (size 1.1) (drill 0.6) (layers \"F.Cu\" \"B.Cu\") (tertiary_drill (size 1.2) (layers \"B.Cu\" \"B.Cu\")))"
        val book = book(footprint("J1", widenedPad(5, "B.Cu"), at = "0 0") + via, copper = 4)
        val file = files(book).named("test_Backdrills_Drill_4_4.drl").text
        for (part in listOf("C2.000", "C1.200", "X5.0Y0.0")) assertContains(file, part)
        val drawn = files(book, gerber).named("test_Backdrills_Drill_4_4-drl.gbr").text
        for (part in listOf("C,2.000000", "C,1.200000")) assertContains(drawn, part)
    }

    @Test
    fun backDrillsToLayersThatAreNotThereAreLeftOut() {
        val pads = widenedPad(0, "In2.Cu") + widenedPad(5, "B.Cu")
        val names = names(book(footprint("J1", pads, at = "0 0")))
        assertContains(names, "test_Backdrills_Drill_2_2.drl")
        assertEquals(1, names.count { "Backdrill" in it })
    }

    @Test
    fun gerberDrillsHaveTheDigitsAskedFor() {
        for (digits in 5..6) {
            assertContains(files(book(via()), gerber.copy(gerberDecimals = digits)).named("test-PTH-drl.gbr").text, "Fmt 4.$digits")
        }
    }

    @Test
    fun onlyHolesThroughTheBoardAreOfBothKinds() {
        val blind = "(via blind (at 2 0) (size 0.6) (drill 0.3) (layers \"F.Cu\" \"In1.Cu\"))"
        val merged = files(book(via() + blind, copper = 4), DrillOptions(ExcellonFormat(isMerged = true)))
        assertContains(merged.named("test.drl").text, "TF.FileFunction,MixedPlating,1,4\n")
        assertContains(merged.named("test-front-in1.drl").text, "TF.FileFunction,Plated,1,2,Blind\n")
    }

    @Test
    fun layersInFileNamesGoFromTheTop() {
        val buried = "(via buried (at 0 0) (size 0.6) (drill 0.3) (layers \"B.Cu\" \"In2.Cu\"))"
        assertContains(names(book(buried, copper = 4)), "test-in2-back.drl")
    }

    @Test
    fun aReportCountsTheHoles() {
        assertContains(files(book(""), DrillOptions(hasReport = true)).last().text, "Total plated holes count 0")
        val report = files(book(via()), DrillOptions(hasReport = true)).last()
        assertEquals("test-drill.rpt", report.name)
        assertContains(report.text, "0.300mm")
        assertContains(report.text, "Total plated holes count 1")
    }

    @Test
    fun aReportCountsBackDrillsOnTheirOwn() {
        val report = files(kicadBook("issue25021/backdrill"), DrillOptions(hasReport = true)).last().text
        val counts = report.split("Drill file '").filter { "Total backdrilled" in it }.associate { section ->
            assertEquals(1, section.lines().count { it.trim().startsWith("T") && "0.330mm" in it })
            section.substringBefore('\'') to section.substringAfter("Total backdrilled holes count ").substringBefore('\n').trim().toInt()
        }
        val expected = mapOf(
            "backdrill_Backdrills_Drill_1_4.drl" to 2,
            "backdrill_Backdrills_Drill_10_4.drl" to 1,
            "backdrill_Backdrills_Drill_10_7.drl" to 1,
        )
        assertEquals(expected, counts)
        assertContains(report, "Total plated holes count 4")
        assertContains(report, "Total unplated holes count 0")
    }

    @Test
    fun aMapShowsASignForEachSize() {
        val edge = "(gr_rect (start -5 -5) (end 5 5) (stroke (width 0.1) (type solid)) (fill no) (layer \"Edge.Cuts\"))"
        val map = files(book(via() + edge), DrillOptions(hasMap = true)).named("test-PTH-drl_map.gbr")
        assertContains(map.text, "%TF.FileFunction,Drillmap*%")
        assertTrue(map.lines.count { it.endsWith("D01*") } > 4)
    }

    @Test
    fun placesCountFromTheOriginOfTheBoard() {
        val book = book(via(12, 8), setup = "(aux_axis_origin 10 10)")
        assertContains(files(book, DrillOptions(start = StartPoint.BOARD_ORIGIN)).named("test-PTH.drl").text, "X2.0Y2.0\n")
    }
}
