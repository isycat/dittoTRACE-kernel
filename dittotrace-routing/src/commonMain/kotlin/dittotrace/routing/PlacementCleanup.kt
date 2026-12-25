package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.contains
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.simplify

/** Takes out what [latest], which is not in this world, joins a second time. */
internal fun World.removeLoops(latest: Line) {
    val path = latest.path
    if (latest.segmentCount == 0 || path.first() == path.last()) return
    val line = latest.copy()
    line.clearLinks()
    add(line, allowsTwins = true)
    val loops = LinkedHashSet<LinkedItem>()
    for (piece in line.links) {
        val whole = lineOf(piece)
        var ends = endsOf(whole) ?: continue
        if (ends.first.at == ends.second.at) ends = endsOf(line) ?: continue
        for (other in linesBetween(ends.first, ends.second)) {
            if (other.isLinkedTo(piece) || other.segmentCount == 0 || other.hasLockedPieces) continue
            other.links.filterTo(loops) { !line.isLinkedTo(it) }
        }
    }
    for (piece in loops) remove(piece)
    remove(line)
}

/** Drops pieces that new ones lie on, and corners of the line of [latest] that are none. */
internal fun World.tidyNewLine(latest: LinkedItem) {
    val covered = LinkedHashSet<RoutedItem>()
    for (item in added) {
        if (item is RoutedSegment && item !in covered) {
            for (end in 0..1) coveredAt(joint(item.anchor(end), item) ?: continue, item)?.let(covered::addAll)
        }
    }
    for (item in covered) remove(item)
    if (latest in covered) return
    val old = assembleLine(latest, allowsWidthChange = false).line
    val new = old.copy()
    val isSimpler = Optimizer(this, Effort.MERGE_IN_LINE).optimize(new)
    val path = new.path.copy().also { it.simplify() }
    if (!isSimpler && path.size == new.path.size) return
    remove(old)
    new.path = path
    add(new)
}

/** The loose pieces at [joint] that lie on [item], or that itself where it is loose and lies on one of them. */
private fun World.coveredAt(joint: Joint, item: RoutedSegment): List<RoutedItem>? {
    if (joint.isCorner()) return null
    fun isLoose(piece: RoutedSegment): Boolean {
        val far = if (piece.segment.a == joint.at) piece.segment.b else piece.segment.a
        return joint(far, piece)?.links?.size == 1
    }
    val found = ArrayList<RoutedItem>()
    for (other in joint.links) {
        if (other === item || other !is RoutedSegment || !other.layers.overlaps(item.layers) || other.width != item.width) continue
        if (item.segment.contains(other.segment)) {
            if (isLoose(other)) found += other
        } else if (other.segment.contains(item.segment) && isLoose(item)) {
            found += item
            return found
        }
    }
    return found
}

/**
 * Takes out what is left of the track [end] beyond [at], where a new track has joined it, if that leads nowhere. Only new
 * things have no thing of the board that they stand for.
 */
internal fun World.removeStubs(end: RoutedItem?, at: Point) {
    val parent = end?.parent ?: return
    if (end !is RoutedSegment || end.isLocked || at == end.anchor(0) || at == end.anchor(1)) return
    val junction = joint(at, end) ?: return
    val isAnchored = junction.links.any { item ->
        item.isOf(Kinds.TRACK) && item.parent == null && (0..1).any { side ->
            item.anchor(side) != at && isAnchored(joint(item.anchor(side), item), at) { it.parent != parent }
        }
    }
    if (!isAnchored) return
    val sides = junction.links.filter { it.isOf(Kinds.TRACK) && it.parent == parent }
    val stubs = ArrayList<LinkedItem>()
    var hasAnchoredSide = false
    for (side in sides) {
        if (side.anchor(0) != at && side.anchor(1) != at) continue
        val far = if (side.anchor(0) == at) side.anchor(1) else side.anchor(0)
        if (isAnchored(joint(far, side), at) { it.parent != null }) {
            hasAnchoredSide = true
            continue
        }
        val stub = stubFrom(side as LinkedItem, at)
        if (stub == null) hasAnchoredSide = true else stubs += stub
    }
    if (sides.size == 1 || (sides.size == 2 && hasAnchoredSide)) for (piece in stubs) remove(piece)
}

/** Whether tracks for which [counts] is true lead from [start] to a pad or via without going through [at]. */
private fun World.isAnchored(start: Joint?, at: Point, counts: (RoutedItem) -> Boolean): Boolean {
    val pending = ArrayList<Joint?>()
    val seen = HashSet<Joint>()
    pending += start
    while (pending.isNotEmpty()) {
        val joint = pending.removeLast()
        if (joint == null || joint.at == at || !seen.add(joint)) continue
        for (item in joint.links) {
            if (item.isVirtual || !counts(item)) continue
            if (item.isOf(Kinds.SOLID or Kinds.VIA)) return true
            for (end in 0..1) if (item.anchor(end) != joint.at) pending += joint(item.anchor(end), item)
        }
    }
    return false
}

/** The pieces from [first] on to a loose end, none where there is no such end, or null where a zone joins them. */
private fun World.stubFrom(first: LinkedItem, at: Point): List<LinkedItem>? {
    val stub = ArrayList<LinkedItem>()
    var from = at
    var piece: LinkedItem? = first
    while (piece != null && piece.parent != null && !piece.isLocked && piece !in stub) {
        if (piece.anchor(0) != from && piece.anchor(1) != from) break
        if (rules.touchesZone(piece)) return null
        stub += piece
        from = if (piece.anchor(0) == from) piece.anchor(1) else piece.anchor(0)
        val links = joint(from, piece)?.links ?: break
        if (links.size == 1) return stub
        if (links.size != 2) break
        val last = piece
        piece = links.lastOrNull { it !== last && it.isOf(Kinds.TRACK) } as LinkedItem?
    }
    return emptyList()
}
