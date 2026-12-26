package dittotrace.routing

import dittotrace.board.project.openBoard
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PlacedItem
import dittotrace.files.Json
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.simplifyOnce
import dittotrace.model.Uuid
import dittotrace.testkit.kicadFile
import kotlin.time.Duration

/** One of the sessions with KiCad's router that its own tests replay, and what KiCad's router comes to. */
internal class RouteLog(private val name: String, private val board: String? = null) {
    private val folder = "qa/data/pcbnew/pns_regressions"
    private val base = "$folder/$name"
    private val log = json("log")
    private val events = log.list("events").map { it as Json.Object }

    private fun json(ending: String) = Json.parse(kicadFile("$base.$ending").decodeToString()) as Json.Object

    private fun openedRules(hasProject: Boolean, hasRules: Boolean): RuleBook {
        val opened = openBoard("$base.kicad_pcb", StillWorld) { path ->
            when {
                path.endsWith(".kicad_pcb") -> kicadFile(if (board == null) "$base.dump" else "$folder/boards/$board.kicad_pcb")
                path.endsWith(".kicad_pro") && hasProject -> kicadFile(path)
                path.endsWith(".kicad_dru") && hasRules -> kicadFile(path)
                else -> null
            }
        }
        return checkNotNull(opened).rules
    }

    private fun settings(): RoutingSettings {
        val json = json("settings")
        fun flag(name: String, usual: Boolean) = json.flag(name) ?: usual
        val usual = RoutingSettings()
        return RoutingSettings(
            RouteMode.entries[json.whole("mode") ?: 2],
            OptimizerEffort.entries[json.whole("effort") ?: 1],
            flag("remove_loops", usual.removesLoops),
            flag("smart_pads", usual.usesSmartPads),
            flag("shove_vias", usual.shovesVias),
            flag("suggest_finish", usual.suggestsFinish),
            flag("start_diagonal", usual.startsDiagonal),
            json.whole("shove_iteration_limit") ?: usual.shoveSteps,
            json.whole("walkaround_iteration_limit") ?: usual.walkaroundSteps,
            flag("jump_over_obstacles", usual.jumpsOverObstacles),
            flag("smooth_dragged_segments", usual.smoothsDragged),
            flag("optimize_dragged_track", usual.optimizesWholeDraggedTrack),
            flag("can_violate_drc", usual.keepsViolations),
            flag("free_angle_mode", usual.isFreeAngle),
            CornerMode.entries[json.whole("corner_mode") ?: 0],
            flag("auto_posture", usual.hasAutoPosture),
            flag("fix_all_segments", usual.fixesAllSegments),
            json.number("walkaround_hug_length_threshold") ?: usual.mostWalkaroundHugging,
            dragsWideCorners = flag("restrict_angles", usual.dragsWideCorners),
            keepsPairsTogether = flag("keep_dp_coupling_when_dragging", usual.keepsPairsTogether),
            shoveTime = Duration.INFINITE,
        )
    }

    /** What is different after all steps from what KiCad comes to; nothing where the two agree. */
    fun differences(hasProject: Boolean = true, hasRules: Boolean = false): List<String> {
        val book = openedRules(hasProject, hasRules)
        val router = Router(book, settings())
        val byId = HashMap<Uuid, PlacedItem>()
        book.facts.view.forEach { byId[it.item.id] = it }
        val notes = ArrayList<String>()
        for ((i, event) in events.withIndex()) {
            val items = event.list("uuids").mapNotNull { id -> byId[Uuid.parse((id as Json.Text).value)] }
            val item = items.firstNotNullOfOrNull(router::itemOf)
            val at = point(event["position"])
            val layer = checkNotNull(event.whole("layer")).let { item?.layers?.run { it.coerceIn(start, end) } ?: it }
            when (event.whole("type")) {
                0 -> start(router, event, item, at, layer)?.let { notes += "event $i: $it" }
                1, 7 -> router.startDrag(at, items)?.let { notes += "event $i: $it" }
                2 -> router.fix(at, item)
                3 -> router.move(at, item)
                5 -> router.toggleVia()
                6 -> router.undo()
                else -> notes += "event $i of an unknown kind"
            }
        }
        val changes = router.changes() ?: return notes + "nothing is routed"
        return notes + compare(
            "removed",
            log.list("removedItems").map { (it as Json.Text).value },
            changes.removed.map { it.toString() },
        ) +
            compare("added", log.list("addedItems").mapNotNull { told(it as Json.Object) }, changes.added.mapNotNull { told(it, book) }) +
            compare(
                "head",
                log.list("headItems").mapNotNull {
                    headTold(it as Json.Object)
                },
                changes.heads.map { headTold(it.width, it.path) },
            )
    }

    private fun start(router: Router, event: Json.Object, item: RoutedItem?, at: Point, layer: Int): RouteRefusal? {
        val sizes = event["sizes"] as Json.Object
        val choices = SizeChoices(
            followsTrack = event.flag("useConnectedTrackWidth") ?: true,
            viaLayers = LayerRange.of(sizes.whole("layerTop") ?: 0, sizes.whole("layerBottom") ?: 2),
        )
        val on = router.numbers.layer(layer)
        if (log.whole("mode") == 2) return router.startPair(at, item, on, router.sizes(choices, item, on, at))
        return router.startTrack(at, item, on, router.sizes(choices, item, on, at))
    }

    private fun compare(what: String, expected: List<String>, found: List<String>): List<String> {
        val missing = expected.toSet() - found.toSet()
        val extra = found.toSet() - expected.toSet()
        return missing.map { "$what is missing: $it" } + extra.map { "$what is not expected: $it" }
    }

    private fun point(json: Json?): Point = (json as Json.Object).let { Point(it.whole("x") ?: 0, it.whole("y") ?: 0) }

    private fun ends(a: Point, b: Point) = listOf(a, b).sorted().joinToString(" to ")

    private fun told(json: Json.Object): String? {
        val shape = json["shape"] as Json.Object
        val on = json.list("layers").joinToString("-") { (it as Json.Number).text } + " of " + json.text("net")
        return when (json.text("kind")) {
            "segment" -> "track ${ends(point(shape["start"]), point(shape["end"]))} wide ${shape.whole("width")} on $on"
            "arc" -> "arc ${ends(point(shape["start"]), point(shape["end"]))} by ${point(shape["mid"])} wide ${shape.whole("width")} on $on"
            "via" -> "via at ${point(shape["center"])} wide ${2 * (shape.whole("radius") ?: 0)} drilled ${json.whole("drill")} on $on"
            else -> null
        }
    }

    private fun told(item: RoutedItem, book: RuleBook): String? {
        val on = "${item.layers.start}-${item.layers.end} of ${if (item.net > 0) book.facts.netName(item.net) else ""}"
        return when (item) {
            is RoutedSegment -> "track ${ends(item.segment.a, item.segment.b)} wide ${item.width} on $on"
            is RoutedArc -> "arc ${ends(item.arc.start, item.arc.end)} by ${item.arc.mid} wide ${item.width} on $on"
            is RoutedVia -> if (item.isVirtual) null else "via at ${item.at} wide ${item.diameter(0)} drilled ${item.drill} on $on"
            else -> null
        }
    }

    private fun headTold(json: Json.Object): String? {
        val points = (json["shape"] as? Json.Object)?.list("points")?.map(::point) ?: return null
        return headTold(checkNotNull(json.whole("width")), Polyline(points))
    }

    private fun headTold(width: Int, path: Polyline): String {
        val corners = path.simplifyOnce().let { line -> line.indices.map { line[it] } }
        return "$width wide through ${corners.joinToString()}"
    }
}
