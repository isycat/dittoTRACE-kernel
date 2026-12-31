package dittotrace.geometry

/**
 * The same area with better shaped triangles: the shared side of two triangles is flipped to the other diagonal where that
 * leaves fewer slivers, or as many and larger angles. Every flip improves the mesh, so this ends.
 */
internal fun refined(mesh: TriangleMesh): TriangleMesh {
    if (mesh.size < 2 || mesh.size > Int.MAX_VALUE / (2 * TRIANGLE_CORNERS)) return mesh
    return TriangleMesh(mesh.points, MeshRefinement(mesh).run(), mesh.sourceOutline)
}

/** Sides are numbered like the corners they start from: side 3·i + j goes from corner j of triangle i to the next one. */
private class MeshRefinement(mesh: TriangleMesh) {
    private val points = mesh.points
    private val from = IntArray(3 * mesh.size) { mesh.corner(it / 3, it % 3) }

    /** The same side in the triangle beyond it, or [NONE] on the boundary, which must not flip. */
    private val twin = IntArray(from.size) { NONE }
    private val waiting = IntList(from.size / 2)
    private val isWaiting = BooleanArray(from.size)

    private fun after(side: Int) = if (side % TRIANGLE_CORNERS == 2) side - 2 else side + 1
    private fun before(side: Int) = if (side % TRIANGLE_CORNERS == 0) side + 2 else side - 1

    fun run(): IntArray {
        pairSides()
        while (waiting.isNotEmpty()) {
            val side = waiting.removeLast()
            isWaiting[side] = false
            if (twin[side] != NONE && isBetterFlipped(side)) flip(side)
        }
        return from
    }

    private fun await(side: Int) {
        if (twin[side] == NONE || isWaiting[side]) return
        isWaiting[side] = true
        waiting.add(side)
    }

    /** Finds the twins with a table of sides by their two ends. A side of three triangles or more counts as boundary. */
    private fun pairSides() {
        var room = 1
        while (room < from.size * 2) room *= 2
        val slots = IntArray(room) { NONE }
        val isRetired = BooleanArray(room)
        for (side in from.indices) {
            val low = minOf(from[side], from[after(side)])
            val high = maxOf(from[side], from[after(side)])
            var slot = ((low * LOW_FACTOR) xor (high * HIGH_FACTOR)) and (room - 1)
            while (slots[slot] != NONE) {
                val other = slots[slot]
                if (minOf(from[other], from[after(other)]) == low && maxOf(from[other], from[after(other)]) == high) break
                slot = (slot + 1) and (room - 1)
            }
            val other = slots[slot]
            when {
                other == NONE -> slots[slot] = side
                isRetired[slot] -> Unit
                twin[other] == NONE -> {
                    twin[side] = other
                    twin[other] = side
                    await(other)
                }
                else -> {
                    twin[twin[other]] = NONE
                    twin[other] = NONE
                    isRetired[slot] = true
                }
            }
        }
    }

    private fun isBetterFlipped(side: Int): Boolean {
        val a = points[from[before(side)]]
        val start = points[from[side]]
        val end = points[from[after(side)]]
        val b = points[from[before(twin[side])]]
        // Where the four corners are not convex the other diagonal is outside.
        if (orientation(a, start, b) <= 0 || orientation(a, b, end) <= 0) return false
        val isRight = isDelaunay(a, start, end, b)
        val slivers = slivers(a, start, end) + slivers(b, end, start)
        if (isRight && slivers == 0) return false
        val flipped = slivers(a, start, b) + slivers(a, b, end)
        return if (flipped != slivers) flipped < slivers else !isRight
    }

    private fun slivers(a: Point, b: Point, c: Point) = if (isSliver(a, b, c)) 1 else 0

    private fun flip(side: Int) {
        val other = twin[side]
        val sideBefore = before(side)
        val otherBefore = before(other)
        val a = from[sideBefore]
        val b = from[otherBefore]
        from[side] = b
        from[other] = a
        val beyondB = twin[otherBefore]
        val beyondA = twin[sideBefore]
        twin[side] = beyondB
        if (beyondB != NONE) twin[beyondB] = side
        twin[other] = beyondA
        if (beyondA != NONE) twin[beyondA] = other
        twin[sideBefore] = otherBefore
        twin[otherBefore] = sideBefore
        await(side)
        await(other)
        await(after(side))
        await(after(other))
    }

    private companion object {
        const val LOW_FACTOR = -1640531535
        const val HIGH_FACTOR = -2048144789
    }
}
