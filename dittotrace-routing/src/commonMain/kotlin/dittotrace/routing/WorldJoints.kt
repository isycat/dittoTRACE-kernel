package dittotrace.routing

import dittotrace.geometry.Point

fun World.joint(at: Point, item: RoutedItem): Joint? = joint(at, item.layers.start, item.net)

internal fun World.twin(piece: LinkedItem): LinkedItem? {
    val a = piece.anchor(0)
    val b = piece.anchor(1)
    return joint(a, piece)?.links?.firstNotNullOfOrNull {
        val isTwin = it.kind == piece.kind && it.layers.start == piece.layers.start &&
            ((it.anchor(0) == a && it.anchor(1) == b) || (it.anchor(0) == b && it.anchor(1) == a))
        if (isTwin) it as LinkedItem else null
    }
}

internal fun World.treeOf(item: RoutedItem): Int = if (item.layers.isSingle && item.hole == null) item.layers.start + 1 else World.SPANNING
