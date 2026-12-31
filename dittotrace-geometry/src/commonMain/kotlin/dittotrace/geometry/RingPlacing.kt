package dittotrace.geometry

private fun ClipRings.moveIntoSplit(ring: Ring, splits: MutableList<Ring>, skipped: Ring?): Boolean {
    // The list can grow while it is gone through.
    var i = 0
    while (i < splits.size) {
        val split = splits[i++]
        val inner = if (split.points == NONE) split.splits else null
        if (inner != null) {
            if (split.checkedFor === ring) continue
            split.checkedFor = ring
            if (moveIntoSplit(ring, inner, skipped)) return true
        }
        if (moveInto(ring, split, skipped)) return true
    }
    return false
}

/** Makes the ring that now stands for [split], or one that was split off it, the owner of [ring] where it holds it. */
private fun ClipRings.moveInto(ring: Ring, split: Ring, skipped: Ring?): Boolean {
    val owner = real(split)
    val isPassed = owner === ring || (split.isGivenUp && owner === skipped)
    if (owner == null || isPassed || owner.checkedFor === ring) return false
    owner.checkedFor = ring
    val inner = owner.splits
    if (inner != null && moveIntoSplit(ring, inner, skipped)) return true
    val isHolder = isHeld(owner) && ring.box in owner.box && contains(owner, ring)
    if (isHolder) {
        if (isOwnedBy(owner, ring)) {
            owner.owner = ring.owner
            owner.isSweepRing = false
        }
        ring.owner = owner
    }
    return isHolder
}

/** Whether a point of [inner] is on [side] of [outer], and so clearly that rounding cannot have moved it there. */
private fun ClipRings.hasPointClearly(inner: Int, outer: Int, side: Side): Boolean {
    val points = pointsOf(outer)
    forEachPoint(inner) {
        val p = point(it)
        if (points.sideOf(p) == side && ClipRings.CLEAR_OFFSETS.all { offset -> points.sideOf(p + offset) == side }) return true
    }
    return false
}

private fun ClipRings.isBesideOwner(owner: Ring, ring: Ring) =
    (owner.isSweepRing && owner.isSweepOuter == ring.isSweepOuter && (owner.node == null || owner.isPlacedBySweep)) || owner.isJoined

/** Whether a ring is where the sweep has it: at the root, or in the tree by the sweep's own word. */
private fun ClipRings.hasSweepPlace(ring: Ring): Boolean {
    val isAtRoot = ring.node == null && ring.owner == null && isHeld(ring)
    return isAtRoot || (ring.node != null && ring.isPlacedBySweep)
}

/** Where the ring closes, the sweep knows what is around it even where points cannot tell. */
private fun ClipRings.checkSweepOwner(ring: Ring, sweepOwner: Ring, roots: MutableList<RingNode>) {
    if (!sweepOwner.isSweepRing || !hasSweepPlace(sweepOwner)) return
    val isInside = sweepOwner.isSweepOuter != ring.isSweepOuter
    val expected = if (isInside) sweepOwner else sweepOwner.owner
    if (ring.owner !== expected) {
        if (!isInside && ring.owner !== sweepOwner) return
        if (hasPointClearly(ring.points, sweepOwner.points, if (isInside) Side.OUTSIDE else Side.INSIDE)) return
        ring.owner = expected
        if (expected != null && expected.node == null) place(expected, roots)
    }
    ring.isPlacedBySweep = true
}

/** The owner that the sweep gave a ring, or the one that this was joined to. */
private fun ClipRings.sweepOwnerOf(ring: Ring): Ring? {
    var owner = if (ring.isSweepRing) ring.owner else null
    while (owner != null && owner.isJoined) owner = owner.owner
    return owner
}

/** Puts a ring into the tree under the ring that holds it. */
internal fun ClipRings.place(ring: Ring, roots: MutableList<RingNode>) {
    if (ring.node != null || !ring.isBuilt) return
    val sweepOwner = sweepOwnerOf(ring)
    val holder = findHolder(ring)
    val isAsSwept = ring.isPlacedBySweep
    ring.owner?.let { if (it.node == null) place(it, roots) }
    ring.isPlacedBySweep = isAsSwept && (ring.owner == null || isParentBySweep(holder, ring))
    val isBeside = isAsSwept && holder != null && holder.isSweepRing && holder.isSweepOuter == ring.isSweepOuter
    val beside = if (isBeside) holder else sweepOwner
    if (beside != null) checkSweepOwner(ring, beside, roots)
    val parent = ring.owner?.node
    val node = RingNode(checkNotNull(ring.path), isHole = parent != null && !parent.isHole)
    ring.node = node
    if (parent != null) parent.children.add(node) else roots.add(node)
}

/**
 * Moves [ring] up from owner to owner until one holds it, and returns that one, or null where it went into a ring that was
 * split off or is at the root. Whether the ring is placed by the sweep then says whether all owners on the way are beside it.
 */
private fun ClipRings.findHolder(ring: Ring): Ring? {
    ring.isPlacedBySweep = ring.isSweepRing
    // Once the ring is in an owner's box but not inside it they may overlap by under a unit.
    var skipGivenUp = true
    var isDone = ring.isTwist
    var holder: Ring? = null
    while (!isDone) {
        val owner = ring.owner ?: break
        val splits = owner.splits
        isDone = splits != null && moveIntoSplit(ring, splits, if (skipGivenUp) real(owner.owner) else null)
        val isInBox = !isDone && owner.points != NONE && isHeld(owner) && ring.box in owner.box
        if (isInBox && contains(owner, ring)) {
            holder = owner
            isDone = true
        }
        if (!isDone) {
            skipGivenUp = skipGivenUp && !isInBox
            ring.isPlacedBySweep = ring.isPlacedBySweep && isBesideOwner(owner, ring)
            ring.owner = owner.owner
        }
    }
    return holder
}

private fun ClipRings.isParentBySweep(holder: Ring?, ring: Ring) = holder != null && ring.owner === holder && holder.isSweepRing &&
    holder.isSweepOuter != ring.isSweepOuter && holder.isPlacedBySweep
