package dittotrace.board.files

import dittotrace.board.Conductor
import dittotrace.board.Drill
import dittotrace.board.HoleMouth
import dittotrace.board.PadStack
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.files.flag
import dittotrace.files.text
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.flag
import dittotrace.syntax.list

private const val TENTHS = 10.0

internal fun SyntaxWriter.conductor(item: Conductor, frame: WriteFrame) {
    when (item) {
        is Track -> track(item, frame)
        is Via -> via(item, frame)
    }
}

private fun SyntaxWriter.track(item: Track, frame: WriteFrame) = list(if (item is TrackArc) "arc" else "segment") {
    place("start", item.start)
    if (item is TrackArc) place("mid", item.mid)
    place("end", item.end)
    lengths("width", item.width)
    lockedFlag(item)
    val layers = item.layers
    if (layers.size > 1) layers(layers, frame) else layer(item.layer)
    maskMargin(item.maskMargin, item.hasMaskOpening, item.layer)
    text("net", frame.netName(item.net))
    ending(item)
}

private fun SyntaxWriter.via(item: Via, frame: WriteFrame) = list("via") {
    if (item.kind != Via.Kind.THROUGH) word(item.kind.name.lowercase())
    val stack = item.stack
    place("at", item.at)
    lengths("size", stack.main.size.x)
    lengths("drill", item.drill)
    extraDrills(stack)
    list("layers") {
        string(item.first.fileName)
        string(item.last.fileName)
    }
    when (stack.unusedRings) {
        UnusedRings.KEEP -> {}
        UnusedRings.ONLY_ENDS -> flag("start_end_only", true)
        else -> {
            flag("remove_unused_layers", true)
            flag("keep_end_layers", stack.unusedRings == UnusedRings.KEEP_ENDS)
        }
    }
    lockedFlag(item)
    if (item.isFree) flag("free", true)
    if (stack.unusedRings != UnusedRings.KEEP) zoneLayers(item.zoneLayers, frame)
    sides("tenting", stack.front.hasMask, stack.back.hasMask)
    stack.isCapped?.let { flag("capping", it) }
    sides("covering", stack.front.isCovered, stack.back.isCovered)
    sides("plugging", stack.front.isPlugged, stack.back.isPlugged)
    stack.isFilled?.let { flag("filling", it) }
    if (stack.mode != PadStack.Mode.SAME) viaShapes(stack, frame)
    teardrops(item.teardrops)
    text("net", frame.netName(item.net))
    ending(item)
}

private fun SyntaxWriter.viaShapes(stack: PadStack, frame: WriteFrame) = list("padstack") {
    fun size(name: String, layer: Layer) = list("layer") {
        string(name)
        lengths("size", stack.shape(layer).size.x)
    }
    if (stack.mode == PadStack.Mode.FRONT_INNER_BACK) {
        word("mode", "front_inner_back")
        size("Inner", PadStack.INNER)
        size("B.Cu", Layer.BACK_COPPER)
    } else {
        word("mode", "custom")
        for (layer in frame.copperStack) if (layer != Layer.FRONT_COPPER) size(layer.fileName, layer)
    }
}

/** Writes what holds of the front and the back where one of them is said. */
internal fun SyntaxWriter.sides(name: String, front: Boolean?, back: Boolean?) {
    if (front == null && back == null) return
    list(name) {
        list("front") { front?.let { flag(it) } ?: word("none") }
        list("back") { back?.let { flag(it) } ?: word("none") }
    }
}

internal fun SyntaxWriter.zoneLayers(layers: LayerSet?, frame: WriteFrame) = list("zone_layer_connections") {
    for (layer in frame.copperStack) if (layers != null && layer in layers) string(layer.fileName)
}

internal fun SyntaxWriter.extraDrills(stack: PadStack) {
    stack.secondDrill?.let { extraDrill("backdrill", it) }
    stack.thirdDrill?.let { extraDrill("tertiary_drill", it) }
    stack.front.mouth?.let { mouth("front_post_machining", it) }
    stack.back.mouth?.let { mouth("back_post_machining", it) }
}

private fun SyntaxWriter.extraDrill(name: String, drill: Drill) = list(name) {
    lengths("size", drill.size.x)
    list("layers") {
        string(drill.first.fileName)
        string(drill.last.fileName)
    }
}

private fun SyntaxWriter.mouth(name: String, mouth: HoleMouth) = list(name) {
    word(if (mouth.isCone) "countersink" else "counterbore")
    if (mouth.size > 0) lengths("size", mouth.size)
    if (mouth.depth > 0) lengths("depth", mouth.depth)
    if (mouth.tenthDegrees > 0) number("angle", mouth.tenthDegrees / TENTHS)
}

internal fun SyntaxWriter.teardrops(style: TeardropStyle) {
    if (style == TeardropStyle.DEFAULT) return
    list("teardrops") {
        number("best_length_ratio", style.lengthRatio)
        lengths("max_length", style.longest)
        number("best_width_ratio", style.widthRatio)
        lengths("max_width", style.widest)
        flag("curved_edges", style.isCurved)
        number("filter_ratio", style.filterRatio)
        flag("enabled", style.isOn)
        flag("allow_two_segments", style.spansTwoTracks)
        flag("prefer_zone_connections", !style.isOnPadsInZones)
    }
}
