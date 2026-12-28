package dittotrace.board.fabrication.step

import dittotrace.board.ExtrudedModel
import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.ModelPlace
import dittotrace.board.PartModel
import dittotrace.board.Vector
import dittotrace.board.fabrication.STAMP
import dittotrace.board.fabrication.book
import dittotrace.board.fabrication.footprint
import dittotrace.board.fabrication.kicadBook
import dittotrace.board.fabrication.text
import dittotrace.board.fabrication.via
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.files.embeddedFile
import dittotrace.geometry.Point
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoardStepFileTest {
    private val resistor = "R_1206_3216Metric"
    private val packed = kicadFile("qa/data/pcbnew/step_embedded_alternates/$resistor.step.gz")
    private val drawn = kicadFile("qa/data/pcbnew/step_embedded_alternates/$resistor.wrl")
    private val otherModel = kicadFile("qa/data/pcbnew/step_model_colors/TO-252-2.step")
    private val part = "PRODUCT('$resistor'"

    /** KiCad's board with one resistor, which has [model], and with [files] kept in it. */
    private fun board(model: PartModel, files: Map<String, ByteArray> = emptyMap()): RuleBook {
        val book = kicadBook("issue16566")
        val board = book.facts.board
        val changed = board.edited {
            board.items.forEach { handle, item -> if (item is Footprint) this[handle] = item.copy(models = listOf(model)) }
        }
        val embedded = EmbeddedFiles(files.mapValues { (name, content) -> embeddedFile(name, content) })
        return RuleBook(book.facts.after(changed.copy(embedded = embedded)), book.settings, book.userRules)
    }

    private fun made(book: RuleBook, options: StepOptions = StepOptions(), files: Map<String, ByteArray> = emptyMap()): BoardStep =
        boardStepFile(book, options, STAMP, { files[it] })

    private fun problems(model: FileModel, files: Map<String, ByteArray> = emptyMap()) = made(board(model), files = files).problems

    @Test
    fun aPackedModelStandsForADrawnOneInTheBoard() {
        val files = mapOf(
            "$resistor.wrl" to drawn,
            "$resistor.gz" to otherModel,
            "$resistor.step.gz" to packed,
            "$resistor.rev2.step" to otherModel,
        )
        val step = made(board(FileModel("kicad-embed://$resistor.wrl"), files))
        assertContains(step.file.text, part)
        assertTrue(step.problems.isEmpty(), "${step.problems}")
        assertEquals("issue16566.step", step.file.name)
    }

    @Test
    fun theEndingMayBeInCapitals() {
        val files = mapOf("$resistor.wrl" to drawn, "$resistor.STEP.GZ" to packed)
        assertContains(made(board(FileModel("kicad-embed://$resistor.wrl"), files)).file.text, part)
        val folder = files.mapKeys { "/models/${it.key}" }
        assertContains(made(board(FileModel("/models/$resistor.wrl")), files = folder).file.text, part)
    }

    @Test
    fun aBrokenModelGivesWayToTheNext() {
        val files = mapOf(
            "/models/$resistor.wrl" to drawn,
            "/models/$resistor.stp" to otherModel.copyOf(60_000),
            "/models/$resistor.step.gz" to packed,
        )
        val step = made(board(FileModel("/models/$resistor.wrl")), files = files)
        assertContains(step.file.text, part)
        assertFalse("TO-252" in step.file.text)
        assertTrue(step.problems.isEmpty())
    }

    @Test
    fun theColoursOfAModelStay() {
        val color = Regex("COLOUR_RGB\\s*\\(\\s*'[^']*'\\s*,([^)]*)\\)")
        fun colors(text: String) = color.findAll(text).map { it.groupValues[1].filter { c -> !c.isWhitespace() } }.toSet()
        val wanted = colors(otherModel.decodeToString())
        assertTrue(wanted.size > 1)
        val step = made(board(FileModel("TO-252-2.step")), files = mapOf("TO-252-2.step" to otherModel))
        assertEquals(emptySet(), wanted - colors(step.file.text))
    }

    @Test
    fun whatIsWrongWithModelsIsReported() {
        fun kinds(model: FileModel, vararg files: Pair<String, ByteArray>) = problems(model, mapOf(*files)).map { it.kind }
        assertEquals(listOf(StepProblem.Kind.MODEL_MISSING), kinds(FileModel("a.step")))
        assertEquals(listOf(StepProblem.Kind.MODEL_UNREADABLE), kinds(FileModel("a.step"), "a.step" to byteArrayOf(1, 2, 3)))
        assertEquals(listOf(StepProblem.Kind.MODEL_NOT_SOLID), kinds(FileModel("a.wrl"), "a.wrl" to drawn))
        val stretched = ModelPlace(scale = Vector(1.0, 2.0, 1.0))
        assertEquals(listOf(StepProblem.Kind.MODEL_STRETCHED), kinds(FileModel("a.step", stretched), "a.step" to packed))
        val rounded = ModelPlace(scale = Vector(0.393701, 0.3937, 0.393701))
        assertEquals(emptyList(), kinds(FileModel("a.step", rounded), "a.step" to packed))
        // Only the solid model beside a drawn one is shown, in its own size.
        assertEquals(emptyList(), kinds(FileModel("a.wrl", stretched), "a.step" to packed))
        assertEquals(listOf(StepProblem.Kind.MODEL_NOT_SOLID), kinds(FileModel("a.wrl", stretched), "a.wrl" to drawn))
        assertEquals(emptyList(), kinds(FileModel("a.step", isShown = false)))
        val problem = problems(FileModel("a.step")).single()
        assertEquals("a.step", problem.path)
        assertTrue(problem.reference.isNotEmpty())
    }

    @Test
    fun aRaisedBodyStandsOnPins() {
        val pads = listOf(-2, 2).joinToString("") { "(pad \"1\" thru_hole circle (at $it 0) (size 2 2) (drill 1) (layers \"*.Cu\"))" }
        val outline = "(gr_rect (start 0 0) (end 20 20) (stroke (width 0.1) (type default)) (fill no) (layer \"Edge.Cuts\"))"
        val model = ExtrudedModel(Uuid.NIL, height = 5_000_000, gap = 1_000_000, outline = ExtrudedModel.Outline.PadBox)
        for (side in listOf("F", "B")) {
            val facts = book(outline + footprint("U1", pads, at = "10 10", side = side)).facts
            val item = ArrayList<FootprintItem>().also { list -> facts.view.forEach { if (it is FootprintItem) list += it } }.single()
            val heights = BoardHeights(facts.board)
            val bodies = RaisedBodies(Space(Point.ZERO), heights).bodies(item, model)
            assertEquals(listOf("U1_body", "U1_pin_1", "U1_pin_2"), bodies.map { it.name })
            val (body, pin) = bodies.map { it.slab }
            if (side == "F") {
                assertEquals(listOf(2.545, 6.545, -1.035, 2.545), listOf(body.bottom, body.top, pin.bottom, pin.top).map { round(it) })
            } else {
                assertEquals(listOf(-5.035, -1.035, -1.035, 2.545), listOf(body.bottom, body.top, pin.bottom, pin.top).map { round(it) })
            }
        }
    }

    private fun round(value: Double) = kotlin.math.round(value * 1e6) / 1e6

    @Test
    fun copperPrintAndMaskAreThereWhereWanted() {
        val line = "(stroke (width 0.2) (type default))"
        val items = "(gr_rect (start 0 0) (end 20 20) $line (fill no) (layer \"Edge.Cuts\"))" +
            "(gr_line (start 2 15) (end 9 15) $line (layer \"F.SilkS\"))(segment (start 2 2) (end 8 2) (width 0.3) (layer \"F.Cu\"))" +
            via(8, 2) + footprint("R1", "(pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\" \"F.Mask\"))", at = "10 10")
        val whole = StepOptions(copper = StepOptions.Copper.ALL, hasPrint = true, hasMask = true)
        val names = Regex("PRODUCT\\('([^']*)'")
        fun products(options: StepOptions) = names.findAll(made(book(items), options).file.text).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("test", "test_PCB"), products(StepOptions()))
        val all = setOf("copper", "pad", "via", "silkscreen", "soldermask", "PCB").map { "test_$it" }.toSet()
        assertEquals(all + "test", products(whole))
    }

    @Test
    fun aBoardWithoutAnOutlineGetsOne() {
        val step = made(book(via(8, 2) + via(12, 9)))
        assertEquals(listOf(StepProblem.Kind.NO_OUTLINE), step.problems.map { it.kind })
        assertContains(step.file.text, "test_PCB")
    }

    @Test
    fun theColourOfTheMaskIsThatOfTheBody() {
        val stack = "(stackup (layer \"F.Mask\" (type \"Top Solder Mask\") (color \"Red\") (thickness 0.01)) " +
            "(layer \"F.Cu\" (type \"copper\") (thickness 0.035)) (layer \"dielectric 1\" (type \"core\") (thickness 1.51)) " +
            "(layer \"B.Cu\" (type \"copper\") (thickness 0.035)))"
        val colors = StepColors(book("", setup = stack).facts.board, hasMask = false)
        assertEquals(181 / 255.0 * 0.8, colors.body.red, 1e-9)
        assertEquals(1.0, colors.body.alpha)
        assertEquals(0.83, colors.mask(Layer.FRONT_MASK).alpha)
        assertEquals(0.2, colors.mask(Layer.BACK_MASK).green)
    }
}
