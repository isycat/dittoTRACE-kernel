package dittotrace.board.fabrication

import dittotrace.board.rules.RuleBook
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PlacementFileTest {
    private fun part(reference: String, attributes: String = "smd", at: String = "0 0", side: String = "F"): String {
        val pad = "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"$side.Cu\"))"
        return footprint(reference, pad, at, side, "(attr $attributes)")
    }

    private val mixed = book(
        part("R1") + part("R2", "smd dnp") + part("R3", "smd exclude_from_bom") + part("R4", "smd exclude_from_pos_files"),
    )

    private fun table(book: RuleBook, choice: PlacementChoice = PlacementChoice(), isBackSeenFromBehind: Boolean = false) =
        placementFile(book.facts, PlacementOptions(choice, isBackSeenFromBehind = isBackSeenFromBehind), STAMP)

    private fun references(file: ExportedFile) = file.lines.drop(1).filter { it.isNotEmpty() }.map { it.split('"')[1] }

    @Test
    fun aTableHasALineForEachPart() {
        val file = table(book(part("R10", at = "1.5 -2 90") + part("R2", at = "3 4 45", side = "B") + part("R9")))
        val expected = """
            Ref,Val,Package,PosX,PosY,Rot,Side
            "R2","10K","R",3.000000,-4.000000,45.000000,bottom
            "R9","10K","R",0.000000,0.000000,0.000000,top
            "R10","10K","R",1.500000,2.000000,90.000000,top

        """.trimIndent()
        assertEquals(expected, file.text)
        assertEquals("test-all-pos.csv", file.name)
    }

    @Test
    fun aTextHasColumns() {
        val options = PlacementOptions(PlacementChoice(hasBack = false), isTable = false, isMetric = false)
        val file = placementFile(
            book(part("R1", at = "25.4 0"))
                .facts,
            options,
            STAMP,
        )
        val expected = """
            ### Footprint positions - created on 2026-01-31T12:00:00+01:00 ###
            ### Printed by dittoTRACE version 1.2
            ## Unit = inches, Angle = deg.
            ## Side : top
            # Ref     Val       Package                PosX       PosY       Rot  Side
            R1        10K       R                    1.0000    -0.0000    0.0000  top
            ## End

        """.trimIndent()
        assertEquals("test-top.pos", file.name)
        assertEquals(expected.replace("-0.0000", " 0.0000"), file.text.replace("-0.0000", " 0.0000"))
    }

    @Test
    fun partsAreLeftOutAsAsked() {
        assertEquals(listOf("R1", "R2", "R3"), references(table(mixed, PlacementChoice(withoutUnfitted = false))))
        assertEquals(listOf("R1"), references(table(mixed, PlacementChoice(withoutUnlisted = true))))
        val pin = "(pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers \"*.Cu\"))"
        val book = book(part("R1") + footprint("J1", pin, more = "(attr through_hole)") + footprint("J2", pin, more = "(attr smd)"))
        assertEquals(listOf("J2", "R1"), references(table(book, PlacementChoice(onlySurface = true))))
        assertEquals(listOf("R1"), references(table(book, PlacementChoice(withoutHoles = true))))
    }

    @Test
    fun gerberPlacementLeavesOutTheSameParts() {
        fun places(choice: PlacementChoice) =
            gerberPlacementFiles(mixed, PlacementOptions(choice), hasOutline = false, STAMP).named("test-pnp_top.gbr").text
        val all = places(PlacementChoice(withoutUnfitted = false))
        assertEquals(listOf("R1", "R2", "R3"), listOf("R1", "R2", "R3", "R4").filter { it in all })
        val some = places(PlacementChoice(withoutUnlisted = true))
        assertEquals(listOf("R1"), listOf("R1", "R2", "R3", "R4").filter { it in some })
        assertContains(all, "%TF.FileFunction,Component,L1,Top*%")
    }

    @Test
    fun gerberPlacementMarksEachPin() {
        val book = book(part("R1") + footprint("M1", "", more = "(attr smd)"))
        val file = gerberPlacementFiles(book, PlacementOptions(), hasOutline = false, STAMP).named("test-pnp_top.gbr").lines
        val pin = file.indexOf("%TO.P,R1,1*%")
        assertContains(file.take(pin), "%TO.C,R1*%")
        assertFalse(file.subList(file.indexOf("%TO.C,R1*%"), pin).any { it.startsWith("%TD") })
        // A part without pads has a place, but no box around them.
        val places = file.drop(file.indexOf("%TO.C,M1*%")).filter { it.startsWith("X") }
        assertEquals(listOf("X50000000Y-50000000D03*"), places)
    }

    @Test
    fun partsSeenFromBehindTurnTheOtherWay() {
        val book = book(part("R1", at = "1 0 45") + part("R2", at = "1 0 45", side = "B") + part("R3", at = "1 0 -45", side = "B"))
        fun turns(isBackSeenFromBehind: Boolean) = table(book, isBackSeenFromBehind = isBackSeenFromBehind).lines
            .filter { it.startsWith("\"") }.associate { it.split('"')[1] to it.split(',')[5].toDouble() }
        assertEquals(mapOf("R1" to 45.0, "R2" to 45.0, "R3" to -45.0), turns(false))
        assertEquals(mapOf("R1" to 45.0, "R2" to 135.0, "R3" to -135.0), turns(true))
    }

    @Test
    fun aVariantFitsOtherParts() {
        val other = "(field (name \"Value\") (value \"22K\"))"
        val items = footprint("R1", "", more = "(attr smd) (variant (name \"small\") $other)") +
            footprint("R2", "", more = "(attr smd) (variant (name \"small\") (dnp yes))")
        assertEquals(listOf("R1", "R2"), references(table(book(items))))
        val small = table(book(items, variant = "small"))
        assertEquals(listOf("R1"), references(small))
        assertContains(small.text, "\"22K\"")
    }

    private fun lines(book: RuleBook, options: PlacementOptions) = placementFile(book.facts, options, STAMP).lines.drop(1).filter {
        it != ""
    }

    @Test
    fun theBackCanBeTurnedFromBehindWithPlacesFromTheFront() {
        val book = book(part("R1", at = "1 0 30") + part("R2", at = "1 0 30", side = "B"))
        val turned = lines(book, PlacementOptions(isBackTurnedFromBehind = true))
        assertEquals(
            listOf("\"R2\",\"10K\",\"R\",1.000000,0.000000,150.000000,bottom", "\"R1\",\"10K\",\"R\",1.000000,0.000000,30.000000,top"),
            turned.map { it.replace("-0.000000", "0.000000") },
        )
    }

    @Test
    fun partsCanBeAtTheMiddleOfTheirPads() {
        val pads = listOf("0 0", "4 0").joinToString("") { "(pad \"1\" smd rect (at $it) (size 1 1) (layers \"F.Cu\"))" }
        val file = lines(book(footprint("J1", pads, at = "10 10 90", more = "(attr smd)")), PlacementOptions(isAtMiddleOfPads = true))
        assertEquals("\"J1\",\"10K\",\"R\",10.000000,-8.000000,90.000000,top", file.single())
    }

    @Test
    fun onlySolderedPadsSayWhereTheMiddleIs() {
        val pads = "(pad \"1\" smd rect (at -2 0) (size 1 1) (layers \"B.Cu\")) (pad \"2\" smd rect (at 2 0) (size 1 1) (layers \"B.Cu\"))"
        val hole = "(pad \"\" np_thru_hole circle (at 0 4) (size 3 3) (drill 3) (layers \"*.Cu\"))"
        val paste = "(pad \"\" smd rect (at 8 0) (size 1 1) (layers \"B.Paste\"))"
        fun place(more: String) =
            lines(book(footprint("S1", more, "5 5", "B", "(attr smd)")), PlacementOptions(isAtMiddleOfPads = true)).single()
        assertEquals(place(pads), place("$pads $hole $paste"))
        // One with nothing to solder is where its footprint is.
        assertContains(place(hole), ",5.000000,-5.000000,")
    }

    @Test
    fun correctionsTurnAndMoveAsSeenFromTheSideOfThePart() {
        val book = book(part("R1", at = "10 -10 90") + part("R2", at = "10 -10 0", side = "B"))
        val correction = PlacementCorrection("^R$", turn = 90.0, right = 1.0, up = 2.0)
        fun corrected(isTurned: Boolean) =
            lines(book, PlacementOptions(isBackTurnedFromBehind = isTurned, corrections = listOf(correction)))
        // On the front, turned a quarter, what was right is up and what was up is left. On the back, right is left and up is down.
        assertEquals("\"R1\",\"10K\",\"R\",8.000000,11.000000,180.000000,top", corrected(true).last())
        assertEquals("\"R2\",\"10K\",\"R\",11.000000,8.000000,-90.000000,bottom", corrected(true).first())
        assertEquals("\"R2\",\"10K\",\"R\",11.000000,8.000000,-90.000000,bottom", corrected(false).first())
    }

    @Test
    fun aCorrectionForANumberComesFirst() {
        val number = "(property \"LCSC\" \"C7\" (at 0 0) (layer \"F.Fab\") (effects (font (size 1 1))))"
        val book = book(part("R1") + footprint("R2", "", more = "(attr smd) $number"))
        val corrections = listOf(PlacementCorrection("R", 90.0), PlacementCorrection("C7", 180.0, isForNumber = true))
        val file = lines(book, PlacementOptions(corrections = corrections, numberFields = listOf("LCSC Part #", "LCSC")))
        assertEquals(listOf("90.000000", "180.000000"), file.map { it.split(',')[5] })
    }

    @Test
    fun listsOfCorrectionsAreReadWholeOrNotAtAll() {
        val up = PlacementCorrection.read("\"Regex To Match\",\"Rotation\",\"Delta X\",\"Delta Y\"\n\"^SOP-(?!18_)\",270,0,1.5\n")
        assertEquals(listOf(PlacementCorrection("^SOP-(?!18_)", 270.0, 0.0, 1.5)), up)
        val down = PlacementCorrection.read("Footprint pattern,Rotation,Offset X,Offset Y\n^USB,-90,1,1.5\n^QFN,90\n")
        assertEquals(listOf(PlacementCorrection("^USB", -90.0, 1.0, -1.5), PlacementCorrection("^QFN", 90.0)), down)
        assertEquals(null, PlacementCorrection.read("Pattern,Rotation\n^A,90\n^B,47u\n"))
        assertEquals(null, PlacementCorrection.read("Pattern,Rotation\n(,90\n"))
        assertEquals(null, PlacementCorrection.read("Ref,Val\nR1,10k\n"))
    }
}
