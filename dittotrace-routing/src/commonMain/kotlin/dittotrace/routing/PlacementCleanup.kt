package dittotrace.routing

import dittotrace.board.view.PlacedItem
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
        for (other in linesBeside(piece, line)) {
            val isLoop = !other.isLinkedTo(piece) && other.segmentCount > 0 && !other.hasLockedPieces
            if (isLoop) other.links.filterTo(loops) { !line.isLinkedTo(it) }
        }
    }
    for (piece in loops) remove(piece)
    remove(line)
}

/** The lines between the ends of that of [piece], or of [line] where that is closed. */
private fun World.linesBeside(piece: LinkedItem, line: Line): List<Line> {
    var ends = endsOf(lineOf(piece))
    if (ends != null && ends.first.at == ends.second.at) ends = endsOf(line)
    return if (ends == null) emptyList() else linesBetween(ends.first, ends.second)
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
        val isAlike = other is RoutedSegment && other !== item && other.width == item.width
        if (!isAlike || !other.layers.overlaps(item.layers)) continue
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
    val segment = (end as? RoutedSegment)?.takeIf { !it.isLocked && it.parent != null } ?: return
    val junction = if (segment.endsAt(at)) null else joint(at, segment)
    if (junction == null || !isJoinedByNew(junction, segment.parent)) return
    val sides = junction.links.filter { it.isOf(Kinds.TRACK) && it.parent == segment.parent }
    val stubs = sides.filter { it.endsAt(at) }.map { side ->
        val far = if (side.anchor(0) == at) side.anchor(1) else side.anchor(0)
        if (isAnchored(joint(far, side), at) { it.parent != null }) null else stubFrom(side as LinkedItem, at)
    }
    val hasAnchoredSide = null in stubs
    if (sides.size == 1 || (sides.size == 2 && hasAnchoredSide)) for (piece in stubs.filterNotNull().flatten()) remove(piece)
}

private fun RoutedItem.endsAt(p: Point) = p == anchor(0) || p == anchor(1)

/** Whether a new track leads from [junction] to something that is not of [parent]. */
private fun World.isJoinedByNew(junction: Joint, parent: PlacedItem?): Boolean = junction.links.any { item ->
    item.isOf(Kinds.TRACK) && item.parent == null && (0..1).any { side ->
        item.anchor(side) != junction.at && isAnchored(joint(item.anchor(side), item), junction.at) { it.parent != parent }
    }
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
    while (piece != null && piece !in stub && piece.isPartOfStub(from)) {
        if (rules.touchesZone(piece)) return null
        stub += piece
        from = if (piece.anchor(0) == from) piece.anchor(1) else piece.anchor(0)
        val links = joint(from, piece)?.links.orEmpty()
        if (links.size == 1) return stub
        val last = piece
        piece = if (links.size == 2) links.lastOrNull { it !== last && it.isOf(Kinds.TRACK) } as LinkedItem? else null
    }
    return emptyList()
}

private fun LinkedItem.isPartOfStub(from: Point) = parent != null && !isLocked && endsAt(from)
