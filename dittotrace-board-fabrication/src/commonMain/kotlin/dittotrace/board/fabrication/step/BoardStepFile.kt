package dittotrace.board.fabrication.step

import dittotrace.board.ExtrudedModel
import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.FootprintItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.forgetArcs
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.step.Paint
import dittotrace.step.PaintedSlab
import dittotrace.step.Pose
import dittotrace.step.Slab
import dittotrace.step.StepAssembly
import dittotrace.step.StepHead
import dittotrace.work.StopSign

/** A STEP file of the board of [book] with its parts, whose models come from [models] where the board does not have them itself. */
fun boardStepFile(
    book: RuleBook,
    options: StepOptions,
    stamp: ExportStamp,
    models: ModelSource = ModelSource.NONE,
    stop: StopSign = StopSign.NEVER,
): BoardStep = StepMaker(book, options, models, stop).make(stamp)

private class StepMaker(
    private val book: RuleBook,
    private val options: StepOptions,
    private val models: ModelSource,
    private val stop: StopSign,
) {
    private val facts = book.facts
    private val board = facts.board
    private val name = facts.view.texts.project.name
    private val assembly = StepAssembly(name)
    private val heights = BoardHeights(board, isWhole = !options.copper.isShown && !options.hasMask)
    private val space = Space(options.start.on(board))
    private val colors = StepColors(board, options.hasMask)
    private val problems = LinkedHashSet<StepProblem>()

    fun make(stamp: ExportStamp): BoardStep {
        val holes = holes(facts.view, heights)
        val outline = outline()
        addBody(outline, holes)
        stop.check()
        addLayers(outline, holes)
        if (options.hasParts) facts.view.forEach { if (it is FootprintItem && isWanted(it.item)) addPart(it) }
        val head = StepHead("$name.step", stamp.time, "${stamp.application} ${stamp.version}", "A board with its parts")
        return BoardStep(ExportedFile(head.fileName, assembly.file(head)), problems.toList())
    }

    private fun outline(): PolygonSet {
        val outline = BoardOutline.of(board, keepsArcs = true)
        if (heights.isGuessed) problems += StepProblem(StepProblem.Kind.NO_THICKNESS)
        if (outline.isWhole && outline.area.isNotEmpty()) return outline.area
        problems += StepProblem(StepProblem.Kind.NO_OUTLINE)
        var box = Box.EMPTY
        facts.view.forEach { if (it.parent == null) box = box.merged(it.box) }
        if (box.width <= 0 || box.height <= 0) return PolygonSet()
        val corners = listOf(box.origin, Point(box.right, box.top), Point(box.right, box.bottom), Point(box.left, box.bottom))
        return PolygonSet().also { it.addOutline(Polyline(corners, closed = true)) }
    }

    private fun addBody(outline: PolygonSet, holes: List<DrilledHole>) {
        val drilling = Drilling(space, heights)
        val bodies = drilling.body(outline, if (options.hasViaHoles) holes else holes.filter { !it.isVia })
        for (hole in drilling.simplified) problems += StepProblem(StepProblem.Kind.PLAIN_HOLE, hole.reference)
        bodies.forEachIndexed { i, body -> add(if (bodies.size > 1) "PCB_${i + 1}" else "PCB", listOf(body), colors.body) }
    }

    private fun addLayers(outline: PolygonSet, holes: List<DrilledHole>) {
        if (!options.copper.isShown && !options.hasPrint && !options.hasMask) return
        val sheets = LayerSheets(book, space, heights, outline.copy().also { it.forgetArcs() }, holes)
        if (options.copper.isShown) addCopper(options.copper, sheets)
        if (options.hasPrint) PRINTS.forEach { add("silkscreen", sheets.print(it), colors.print(it)) }
        if (options.hasMask) MASKS.forEach { add("soldermask", sheets.mask(it), colors.mask(it)) }
    }

    private fun addCopper(copper: StepOptions.Copper, sheets: LayerSheets) {
        val layers = LayerSet.ALL_COPPER.filter { it in board.layers.enabled && (copper.inner || !it.isInnerCopper) }
        fun each(make: (Layer) -> List<Slab>) = layers.flatMap { layer ->
            stop.check()
            make(layer)
        }
        if (copper.tracks || copper.zones) add("copper", each { sheets.copper(it, copper.tracks, copper.zones) }, StepColors.COPPER)
        if (copper.pads) {
            val paint = if (options.hasParts) StepColors.PAD else StepColors.COPPER
            add("pad", each(sheets::pads) + sheets.barrels(isVia = false), paint)
        }
        if (copper.tracks) add("via", sheets.barrels(isVia = true), StepColors.COPPER)
    }

    private fun add(kind: String, slabs: List<Slab>, paint: Paint) {
        if (slabs.isEmpty()) return
        val title = "${name}_$kind"
        assembly.place(assembly.part(title, slabs.map { PaintedSlab(it, title, paint) }), title)
    }

    private fun isWanted(footprint: Footprint): Boolean {
        val isFitted = Footprint.Attribute.NOT_FITTED !in footprint.inVariant(facts.variant)
        return (options.hasUnfitted || isFitted) && (options.hasUnspecified || footprint.mounting != null)
    }

    private val shelf = ModelShelf(assembly, board.embedded, models)
    private val raised = RaisedBodies(space, heights)

    private fun addPart(footprint: FootprintItem) {
        stop.check()
        for (model in footprint.item.models) {
            when (model) {
                is FileModel -> if (model.isShown && model.path.isNotEmpty()) addModel(footprint.item, model)
                is ExtrudedModel -> if (model.isShown) addRaised(footprint, model)
            }
        }
    }

    private fun addRaised(footprint: FootprintItem, model: ExtrudedModel) {
        val reference = footprint.item.reference
        val bodies = raised.bodies(footprint, model)
        if (bodies.isNotEmpty()) assembly.place(assembly.part("$reference (extruded)", bodies), reference)
    }

    private fun addModel(footprint: Footprint, model: FileModel) {
        val found = shelf.find(model, footprint)
        found.problem?.let { problems += StepProblem(it, footprint.reference, model.path) }
        found.part?.let { assembly.place(it, footprint.reference, pose(footprint, model)) }
    }

    /** The model is turned, then moved on the footprint, then turned over for the back, then turned and moved with the footprint. */
    private fun pose(footprint: Footprint, model: FileModel): Pose {
        val (offset, _, rotation) = model.place
        val at = space.at(footprint.at)
        val surface = if (footprint.layer.isBack) -heights.outside.start else heights.outside.endInclusive
        val side = if (footprint.layer.isBack) Pose.aboutX(HALF_TURN) else Pose()
        return Pose.moved(at.x, at.y, 0.0) * Pose.aboutZ(footprint.transform.rotation.degrees) * side *
            Pose.moved(offset.x, offset.y, offset.z + STAND_OFF + surface) *
            Pose.aboutZ(-rotation.z) * Pose.aboutY(-rotation.y) * Pose.aboutX(-rotation.x)
    }

    private companion object {
        /** Models stand this far, in millimetres, over the copper, so that the two are not in the same plane. */
        const val STAND_OFF = 0.05
        const val HALF_TURN = 180.0
        val PRINTS = listOf(Layer.FRONT_SILK, Layer.BACK_SILK)
        val MASKS = listOf(Layer.FRONT_MASK, Layer.BACK_MASK)
    }
}
