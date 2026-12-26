package dittotrace.board.fabrication.ipc

import dittotrace.board.fabrication.STAMP
import dittotrace.board.fabrication.book
import dittotrace.board.fabrication.footprint
import dittotrace.board.fabrication.kicadBook
import dittotrace.board.fabrication.text
import dittotrace.board.fabrication.via
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.work.StopSign
import dittotrace.work.Stopped
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IpcFileTest {
    private fun read(book: RuleBook, options: IpcOptions = IpcOptions()) = readElements(ipc2581File(book, options, STAMP).text)

    private fun Element.layer(name: String) = all("LayerFeature").single { it["layerRef"] == name }

    private fun Element.pins(layer: String) = layer(layer).all("PinRef").map { it["componentRef"] to it["pin"] }

    /** What [holder] refers to, as the dictionaries of this file have it. */
    private fun Element.shape(holder: Element): Element {
        val standard = holder.find("StandardPrimitiveRef")
        val entry = if (standard != null) {
            named("EntryStandard", standard["id"])
        } else {
            named("EntryUser", holder.child("UserPrimitiveRef")["id"])
        }
        return entry.children.single().let { if (it.name == "UserSpecial") it.children.single() else it }
    }

    private fun Element.isAt(x: Double, y: Double) = abs(number("x") - x) < NEAR && abs(number("y") - y) < NEAR

    private fun assertNear(expected: Double, actual: Double) = assertTrue(abs(expected - actual) < NEAR, "$actual instead of $expected")

    private fun part(reference: String, pad: String) = book(footprint(reference, pad))

    @Test
    fun holesOfPadsAreAsLargeAsTheDrillFilesHaveThem() {
        val pads = "(pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1) (layers \"*.Cu\"))" +
            "(pad \"\" np_thru_hole circle (at 5 1) (size 2 2) (drill 2) (layers \"*.Cu\"))" +
            "(pad \"2\" thru_hole oval (at 0 5) (size 3 2) (drill oval 2 1) (layers \"*.Cu\"))"
        val holes = read(part("J1", pads)).all("Hole").map { listOf(it["platingStatus"], it["x"], it["y"], it["diameter"]) }
        assertEquals(listOf(listOf("PLATED", "50.0", "-50.0", "1.0"), listOf("NONPLATED", "55.0", "-51.0", "2.0")), holes)
    }

    @Test
    fun aHoleTallerThanWideIsAsLargeAsTheDrill() {
        val file = read(part("J1", "(pad \"1\" thru_hole circle (at 0 0) (size 2 2) (drill 1 1.3) (layers \"*.Cu\"))"))
        for (hole in file.all("PadstackHoleDef") + file.all("Hole")) {
            assertEquals("PLATED", hole["platingStatus"])
            assertNear(1.0, hole.number("diameter"))
        }
        assertEquals(1, file.all("PadstackHoleDef").size)
        assertEquals(1, file.all("Hole").size)
    }

    @Test
    fun allLayersThatHaveSomethingAreDeclared() {
        val file = read(kicadBook("ipc2581/user10-content"))
        val layers = file.all("Layer").associateBy { it["name"] }
        val layer = layers.getValue("User.10")
        assertEquals(listOf("DOCUMENT", "NONE", "POSITIVE"), listOf(layer["layerFunction"], layer["side"], layer["polarity"]))
        assertTrue(file.layer("User.10").children.isNotEmpty())
        assertTrue(file.all("LayerFeature").all { it["layerRef"] in layers })
    }

    @Test
    fun pinsWithoutANumberAreCalledAlikeEverywhere() {
        val sections = IpcSection.entries.toSet() - IpcSection.PHYSICAL_NETS
        val file = read(kicadBook("ipc2581/netted_unnumbered"), IpcOptions(sections = sections))
        val net = file.named("LogicalNet", "AVDD")
        val pin = net.all("PinRef").map { it["pin"] }.single { it.startsWith("PAD") }
        assertTrue(file.all("Pin").any { it["number"] == pin })
        assertTrue(file.all("Pad").flatMap { it.all("PinRef") }.any { it["componentRef"] == "SMD1" && it["pin"] == pin })
    }

    @Test
    fun everyPinOfAPackageHasItsOwnName() {
        val hole = "(pad \"\" np_thru_hole circle (at 0 0) (size 1 1) (drill 1) (layers \"*.Cu\"))"
        val twice = "(pad \"1\" smd rect (at 0 3) (size 1 1) (layers \"F.Cu\"))"
        val pins = read(part("P2", hole + hole + twice + twice)).all("Pin").map { it["number"] }
        assertEquals(3, pins.size)
        assertEquals(pins.toSet().size, pins.size)
    }

    @Test
    fun viasAreProtectedAsTheBoardSaysWhereTheyDoNot() {
        val file = read(kicadBook("drc_via_stack/FillFromBoardHonoursTheBoardDefault"))
        val treated = file.all("Layer").filter { it["layerFunction"] == "HOLEFILL" || it["layerFunction"] == "COATINGNONCOND" }
        assertEquals(2, treated.count { it.find("Span") != null })
        assertEquals(1, treated.count { it.find("Span") == null })
        val inStacks = file.all("PadstackPadDef").map { it["layerRef"] }
        assertTrue(treated.all { it["name"] in inStacks })
    }

    @Test
    fun protectedViasAreDrawnWhereTheyAre() {
        val file = read(kicadBook("ipc2581/filled-tented-via"))
        val places = file.layer("F.Cu_2").child("Set").all("Location")
        assertTrue(places.isNotEmpty() && places.all { it.isAt(120.0, -115.0) })
    }

    @Test
    fun aFileNeedsSomethingInIt() {
        val nothing = IpcOptions(sections = emptySet())
        assertEquals(IpcProblem.NOTHING_CHOSEN, nothing.problem)
        assertFailsWith<IllegalArgumentException> { ipc2581File(book(""), nothing, STAMP) }
    }

    @Test
    fun componentsNeedCopperAndInRevisionBPackages() {
        fun problem(vararg sections: IpcSection, isRevisionB: Boolean = false) =
            IpcOptions(sections = sections.toSet(), isRevisionB = isRevisionB).problem
        assertEquals(IpcProblem.COMPONENTS_WITHOUT_OUTER_COPPER, problem(IpcSection.COMPONENTS))
        assertEquals(IpcProblem.PHYSICAL_NETS_WITHOUT_OUTER_COPPER, problem(IpcSection.PHYSICAL_NETS))
        assertNull(problem(IpcSection.COMPONENTS, IpcSection.OUTER_COPPER))
        assertEquals(
            IpcProblem.COMPONENTS_WITHOUT_PACKAGES,
            problem(IpcSection.COMPONENTS, IpcSection.OUTER_COPPER, isRevisionB = true),
        )
    }

    @Test
    fun aFileForOnePurposeHoldsWhatThatNeeds() {
        val board = kicadBook("custom_pads")
        fun file(purpose: IpcPurpose) = read(board, IpcOptions(purpose))
        val list = file(IpcPurpose.PARTS_LIST)
        assertNotNull(list.find("Bom"))
        assertEquals(emptyList(), list.all("CadData"))
        val stackup = file(IpcPurpose.STACKUP)
        assertNull(stackup.find("Bom"))
        assertNotNull(stackup.all("Stackup").singleOrNull())
        assertEquals(emptyList(), stackup.all("Component"))
        assertEquals("STENCIL", file(IpcPurpose.STENCIL).child("Content").child("FunctionMode")["mode"])
    }

    @Test
    fun variantsDecideWhatIsFittedAndWhatItIs() {
        val fields = IpcPartFields(number = "Datasheet", manufacturerNumber = "Datasheet")
        val base = kicadBook("variant_test/variant_test")
        val variant = kicadBook("variant_test/variant_test", "Variant A")
        val file = read(variant, IpcOptions(partFields = fields))
        assertTrue(file.all("RefDes").filter { it["name"] == "R2" }.all { it["populate"] == "true" })
        assertEquals("test", file.all("Component").single { it["refDes"] == "R1" }["part"])
        assertEquals(listOf("test"), file.all("AvlMpn").map { it["name"] })
        assertNotEquals("test", read(base, IpcOptions(partFields = fields)).all("Component").single { it["refDes"] == "R1" }["part"])
    }

    @Test
    fun blindHolesNameTheLayersThatTheyJoinInTheOrderOfTheBoard() {
        val layers = read(kicadBook("issue23451/3Rs_bv")).all("Layer").filter { it["layerFunction"] == "DRILL" }
        assertEquals(1, layers.count { it.child("Span")["fromLayer"] == "In2.Cu" && it.child("Span")["toLayer"] == "B.Cu" })
    }

    @Test
    fun theFinishOfTheCopperIsALayerOfItsOwn() {
        val file = read(kicadBook("issue3812"))
        assertEquals("ENIG-N", file.all("SurfaceFinish").first()["type"])
        val coatings = file.all("Layer").filter { it["layerFunction"] == "COATINGCOND" }.map { it["name"] }
        assertEquals(listOf("COATING_TOP", "COATING_BOTTOM"), coatings)
        val bare = read(kicadBook("via_stacks"))
        assertEquals(emptyList(), bare.all("SurfaceFinish"))
        assertFalse(bare.all("Layer").any { it["name"].startsWith("COATING") })
    }

    @Test
    fun anArcAsShortAsADotIsALine() {
        val arc = "(arc (start 110.737101 51.206997) (mid 110.737003 51.206898) (end 110.736905 51.206799) " +
            "(width 0.11684) (layer \"F.Cu\"))"
        val file = read(book(arc))
        assertEquals(1, file.all("Line").size)
        assertEquals(emptyList(), file.all("Arc"))
    }

    @Test
    fun textBoxesAreDrawnWhereTheyAre() {
        val box = "(gr_text_box \"IPC textbox\" (start 100 50) (end 120 60) (margins 0 0 0 0) (layer \"F.SilkS\") " +
            "(effects (font (size 1 1) (thickness 0.15)) (justify left top)) (border no) (stroke (width 0) (type solid)))"
        val layer = read(book(box)).layer("F.Silkscreen")
        assertTrue(layer.all("NonstandardAttribute").any { it["value"] == "IPC textbox" })
        val corners = layer.all.filter { it.has("x") }
        assertTrue(corners.any { abs(it.number("x") - 100) < 5 && abs(it.number("y") + 50) < 5 })
    }

    @Test
    fun onlyPadsWithAnOpeningAreOnTheMask() {
        val file = read(kicadBook("connect/connect"))
        assertEquals(1, file.pins("F.Mask").count { it == "U102" to "65" })
        assertEquals(0, file.pins("B.Mask").count { it == "U102" to "65" })
        assertFalse("J301" to "1" in file.pins("F.Mask"))
        assertFalse("U102" to "65" in file.pins("F.Paste"))
        assertTrue("U102" to "1" in file.pins("F.Paste"))
        assertFalse("J301" to "1" in file.pins("F.Paste"))
    }

    @Test
    fun aPadOpenOnTheBackIsNotOnTheFrontMask() {
        val pad = "(pad \"1\" thru_hole oval (at 0 0) (size 2.5 4) (drill 1.65) (layers \"F.Cu\" \"B.Cu\" \"B.Mask\"))"
        val file = read(part("J29", pad))
        assertTrue(file.all("LayerFeature").filter { it["layerRef"] == "F.Mask" }.all { it.all("PinRef").isEmpty() })
        assertEquals(listOf("J29" to "1"), file.pins("B.Mask"))
    }

    @Test
    fun partsWithoutAReferenceGetOne() {
        for (isRevisionB in listOf(false, true)) {
            val file = read(kicadBook("padstacks_complex"), IpcOptions(isRevisionB = isRevisionB))
            assertTrue(file.all("Component").all { it["refDes"].isNotEmpty() })
            assertTrue(file.all("RefDes").all { it["name"].isNotEmpty() })
            assertTrue(file.all("PinRef").all { it["componentRef"].isNotEmpty() })
        }
    }

    @Test
    fun partsOnTheBackAreMirroredBeforeTheyAreTurned() {
        val pad = "(pad \"1\" smd rect (at 0 0 30) (size 1 1) (layers \"F.Cu\"))"
        val items = footprint("U1", pad.replace("F.", "B."), "50 50 30", side = "B") + footprint("U2", pad, "60 60 30")
        val (back, front) = read(book(items)).all("Component").map { it.child("Xform") }
        assertEquals(listOf("true", "150.0"), listOf(back["mirror"], back["rotation"]))
        assertEquals(listOf("", "30.0"), listOf(front["mirror"], front["rotation"]))
        val turned = read(kicadBook("issue12609")).all("Component").single { it["refDes"] == "C5" }
        assertNear(90.0, turned.child("Xform").number("rotation"))
    }

    @Test
    fun theContentNamesThePartsListAndTheVendors() {
        val file = read(kicadBook("issue12609"))
        assertEquals(file.child("Bom")["name"], file.child("Content").child("BomRef")["name"])
        assertEquals(file.child("Avl")["name"], file.child("Content").child("AvlRef")["name"])
    }

    /** What the parts of [spec] say, by what they are called. */
    private fun machined(spec: Element) = spec.all("SecondaryDrill").associate { it["type"] to it.child("Property") }

    private fun checkMachined(specs: List<Map<String, Element>>) {
        val (front, back) = listOf("TOP", "BOTTOM").map { side -> specs.single { it.getValue("SIDE")["text"] == side } }
        assertNear(1.2, front.getValue("MAJOR_DIAMETER").number("value"))
        assertNear(90.0, front.getValue("ANGLE").number("value"))
        assertFalse("DEPTH" in front)
        assertNear(1.4, back.getValue("MAJOR_DIAMETER").number("value"))
        assertNear(0.3, back.getValue("DEPTH").number("value"))
        assertFalse("ANGLE" in back)
    }

    @Test
    fun countersinksAndCounterboresAreSpecifications() {
        val sections = setOf(IpcSection.PAD_STACKS, IpcSection.HOLES, IpcSection.OUTER_COPPER, IpcSection.INNER_COPPER)
        val file = read(kicadBook("odbpp/pad_backdrill"), IpcOptions(sections = sections))
        val specs = file.all("Spec").associate { it["name"] to machined(it) }
        val holes = file.all("Hole").map { hole -> hole.all("SpecRef").map { specs.getValue(it["id"]) }.filter { it.isNotEmpty() } }
        checkMachined(holes.single { it.isNotEmpty() })
        val older = read(kicadBook("odbpp/pad_backdrill"), IpcOptions(isRevisionB = true))
        assertEquals(emptyList(), older.all("SecondaryDrill"))
    }

    @Test
    fun slotsAreMachinedToo() {
        val file = read(kicadBook("odbpp/slot_machining"))
        val specs = file.all("Spec").associate { it["name"] to machined(it) }
        val slots = file.all.filter { it.find("SlotCavity") != null }
            .map { set -> set.children.filter { it.name == "SpecRef" }.map { specs.getValue(it["id"]) }.filter { it.isNotEmpty() } }
        checkMachined(slots.single { it.isNotEmpty() })
    }

    @Test
    fun aSlotIsWhereItsHoleIsAndNotItsPad() {
        val pad = "(pad \"1\" thru_hole oval (at 0 0) (size 3 2) (drill oval 2 1 (offset 0.5 0)) (layers \"*.Cu\"))"
        val slots = read(part("J1", pad)).all("SlotCavity").map { it.child("Location") }
        assertTrue(slots.isNotEmpty() && slots.all { it.isAt(50.0, -50.0) })
        val real = read(kicadBook("issue25101")).all("SlotCavity").map { it.child("Location") }
        assertTrue(real.size >= 4)
        val older = read(part("J1", pad), IpcOptions(isRevisionB = true)).all("SlotCavity").single()
        assertEquals(listOf("Outline"), older.children.map { it.name })
        assertTrue(older.all.filter { it.has("x") }.all { hypot(it.number("x") - 50, it.number("y") + 50) <= 1 + NEAR })
    }

    @Test
    fun aBackdrillNamesTheLayerThatItMustNotCut() {
        val drilled = via(
            5,
            5,
            more = "(backdrill (size 0.4) (layers \"F.Cu\" \"In3.Cu\")) (front_post_machining countersink)",
        )
        val file = read(book(drilled, copper = 6))
        val spec = file.all("Spec").single { it.find("Backdrill") != null }
        val said = spec.all("Backdrill").associate { it["type"] to it.child("Property") }
        assertEquals(setOf("START_LAYER", "MUST_NOT_CUT_LAYER", "MAX_STUB_LENGTH"), said.keys)
        assertEquals("F.Cu", said.getValue("START_LAYER")["layerOrGroupRef"])
        assertEquals("In4.Cu", said.getValue("MUST_NOT_CUT_LAYER")["layerOrGroupRef"])
        assertEquals(emptyList(), file.all("SecondaryDrill"))
    }

    @Test
    fun aRoundedRectangleKeepsItsCorners() {
        val outline = "(gr_rect (start 10 10) (end 11.5 17) (radius 0.75) (stroke (width 0.05) (type solid)) " +
            "(fill no) (layer \"Edge.Cuts\"))"
        val shape = read(book(outline)).all("RectRound").first()
        assertNear(0.75, shape.number("radius"))
        assertEquals(listOf("true", "true"), listOf(shape["upperRight"], shape["lowerLeft"]))
    }

    @Test
    fun theMaskOfARoundedPadShrinksItsCorners() {
        val pad = "(pad \"1\" smd roundrect (at 0 0) (size 0.45 0.3) (roundrect_rratio 0.3333333333) (layers \"F.Cu\" \"F.Mask\") " +
            "(solder_mask_margin -0.05))"
        val file = read(part("R1", pad))
        val (copper, mask) = listOf("F.Cu", "F.Mask").map { layer ->
            file.shape(file.all("PadstackPadDef").single { it["layerRef"] == layer })
        }
        assertNear(0.1, copper.number("radius"))
        assertNear(0.05, mask.number("radius"))
        assertNear(0.35, mask.number("width"))
        assertNear(0.2, mask.number("height"))
    }

    @Test
    fun theMaskOfARoundPadGrowsWithItsMargin() {
        val pad = "(pad \"1\" smd circle (at 0 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\") (solder_mask_margin 0.5))"
        val file = read(part("FID4", pad))
        assertNear(2.0, file.shape(file.all("PadstackPadDef").single { it["layerRef"] == "F.Mask" }).number("diameter"))
        assertNear(2.0, file.shape(file.layer("F.Mask").all("Pad").single()).number("diameter"))
    }

    @Test
    fun anOpeningAroundABareHoleIsAsLargeAsItWasDrawn() {
        val file = read(kicadBook("issue5990"))
        val stack = file.all("PadStackDef").single { stack ->
            stack.find("PadstackHoleDef")?.let { it["platingStatus"] == "NONPLATED" && abs(it.number("diameter") - 2.7) < NEAR } == true &&
                stack.all("PadstackPadDef").any { it["layerRef"] == "F.Mask" }
        }
        assertNear(5.0, file.shape(stack.all("PadstackPadDef").single { it["layerRef"] == "F.Mask" }).number("diameter"))
        val pads = file.layer("F.Mask").all("Pad").filter { it["padstackDefRef"] == stack["name"] }
        assertEquals(4, pads.size)
        for (pad in pads) assertNear(5.0, file.shape(pad).number("diameter"))
    }

    @Test
    fun drawingsOfFootprintsAreOnAllTheirLayers() {
        val area = "(fp_poly (pts (xy 0 0) (xy 1 0) (xy 1 1) (xy 0 1)) (stroke (width 0) (type solid)) (fill yes) " +
            "(layers \"F.Cu\" \"F.Mask\"))"
        val file = read(part("G1", area))
        for (layer in listOf("F.Cu", "F.Mask")) assertEquals(1, file.layer(layer).all("UserPrimitiveRef").size, layer)
    }

    @Test
    fun aBoardWithoutAClosedOutlineHasNoProfile() {
        assertEquals(emptyList(), read(kicadBook("ipc2581/edgecuts-circles-only")).all("Profile"))
    }

    @Test
    fun componentsAreNamedApartFromWhatTheyAre() {
        val board = kicadBook("variant_test/variant_test")
        val references = ArrayList<String>()
        board.facts.view.forEach { if (it is FootprintItem) references += it.item.reference }
        references.sort()
        assertEquals(2, references.count { it == "R2" })
        for (isRevisionB in listOf(false, true)) {
            val file = read(board, IpcOptions(isRevisionB = isRevisionB, partFields = IpcPartFields(number = "Reference")))
            val parts = file.all("Component").associate { it["refDes"] to it["part"] }
            assertEquals(references, parts.values.sorted())
            val listed = file.all("BomItem").flatMap { item -> item.all("RefDes").map { it["name"] to item["OEMDesignNumberRef"] } }
            assertEquals(parts, listed.toMap())
            assertEquals(parts.size, listed.size)
            assertEquals("2", file.all("BomItem").single { it["OEMDesignNumberRef"] == "R2" }["quantity"])
            assertEquals(references.toSet(), file.all("AvlItem").map { it["OEMDesignNumber"] }.toSet())
            assertTrue(file.all("PinRef").all { it["componentRef"] in parts })
        }
    }

    @Test
    fun referencesCanBeHidden() {
        val options = IpcOptions(hidesReferences = true, partFields = IpcPartFields(number = "Reference"))
        val board = kicadBook("variant_test/variant_test")
        val file = read(board, options)
        val numbered = file.all("RefDes").map { it["name"] }
        assertEquals(numbered.size, numbered.toSet().size)
        assertTrue(numbered.all { it.startsWith("CMP_") })
        assertFalse(file.all("Component").any { it.has("refDes") })
        assertFalse(file.all("PinRef").any { it.has("componentRef") })
        val older = read(board, options.copy(isRevisionB = true))
        assertEquals(older.all("RefDes").map { it["name"] }.toSet(), older.all("Component").map { it["refDes"] }.toSet())
    }

    @Test
    fun netNamesCanBeHidden() {
        val file = ipc2581File(kicadBook("ipc2581/netted_unnumbered"), IpcOptions(hidesNetNames = true), STAMP).text
        assertFalse("AVDD" in file)
    }

    @Test
    fun charactersThatNoFileCanHoldAreLeftOut() {
        val item = read(kicadBook("ipc2581/control-char-field")).all("BomItem").first()
        assertEquals("RES 10K OHM 1%0603", item["description"])
    }

    @Test
    fun eachSheetOfInsulationHasItsOwnThickness() {
        val setup = "(stackup (layer \"F.Cu\" (type \"copper\") (thickness 0.035)) " +
            "(layer \"dielectric 1\" (type \"core\") (thickness 1) (material \"FR4\") addsublayer (thickness 0.2) (material \"PTFE\")) " +
            "(layer \"B.Cu\" (type \"copper\") (thickness 0.035)))"
        val file = read(book("", setup = setup))
        val sheets = file.all("StackupLayer").filter { it["layerOrGroupRef"].contains("DIELECTRIC", ignoreCase = true) }
        assertEquals(listOf(1.0, 0.2), sheets.map { it.number("thickness") })
    }

    @Test
    fun allThatIsDrawnIsInTheFile() {
        val effects = "(effects (font (size 1 1) (thickness 0.15)))"
        val solid = "(stroke (width 0.1) (type solid))"
        fun count(item: String): Int {
            val layer = read(book(item)).all("LayerFeature").singleOrNull { it["layerRef"] == "F.Silkscreen" } ?: return 0
            return layer.all.count { it.name == "Line" || it.name == "Polyline" || it.name == "Polygon" || it.name.endsWith("Ref") }
        }
        val line = "(gr_text \"A\" (at 5 5) (layer \"F.SilkS\") $effects)"
        assertTrue(count(line.replace("A", "A\\nA")) > count(line))
        val square = "(gr_rect (start 0 0) (end 5 5) $solid (fill no) (layer \"F.SilkS\"))"
        assertTrue(count(square.replace("(fill no)", "(fill hatch)")) > count(square))
        val target = "(target plus (at 5 5) (size 5) (width 0.1) (layer \"F.SilkS\"))"
        assertTrue(count(target) > 0)
        val area =
            "(zone (net 0) (net_name \"\") (layer \"F.SilkS\") (hatch edge 0.5) (polygon (pts (xy 0 0) (xy 9 0) (xy 9 9))) (fill yes) " +
                "(filled_polygon (layer \"F.SilkS\") (pts (xy 0 0) (xy 9 0) (xy 9 9))))"
        assertTrue(count(footprint("Z1", area)) > 0)
    }

    @Test
    fun theSamePartOnBothSidesHasOnePackage() {
        fun part(reference: String, side: String) =
            footprint(reference, "(pad \"1\" smd rect (at -1 0) (size 1 1) (layers \"$side.Cu\"))", side = side)
        val file = read(book(part("U1", "F") + part("U2", "B")))
        assertEquals(1, file.all("Package").size)
        assertEquals(1, file.all("Component").map { it["packageRef"] }.toSet().size)
    }

    @Test
    fun packagesAreDescribedAsSeenFromTheFront() {
        fun pads(side: String) = "(pad \"1\" smd rect (at -1 0) (size 1 1) (layers \"$side.Cu\")) " +
            "(pad \"2\" smd circle (at 1 0.5) (size 1 1) (layers \"$side.Cu\"))"
        fun pins(side: String) = read(book(footprint("U1", pads(side), side = side))).all("Package").single().all("Pin")
            .map { it["number"] to it.child("Location")["x"] }
        assertEquals(listOf("1" to "-1.0", "2" to "1.0"), pins("F"))
        assertEquals(setOf("-1.0", "1.0"), pins("B").map { it.second }.toSet())
        assertTrue(read(book(footprint("U1", pads("B"), side = "B"))).all("Package").none { it.all("OtherSideView").isNotEmpty() })
    }

    @Test
    fun makingAFileCanBeStopped() {
        assertFailsWith<Stopped> { ipc2581File(kicadBook("custom_pads"), IpcOptions(), STAMP, stop = StopSign { true }) }
    }

    private companion object {
        const val NEAR = 0.001
    }
}
