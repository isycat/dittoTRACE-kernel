package dittotrace.geometry

private fun ClipSweep.levelRunAt(op: Int): LevelRun? {
    val held = out.ringAt(op)
    val y = out.point(op).y
    var from = op
    var to = op
    if (held.frontEdge != NONE) {
        val front = held.points
        val back = out.next[front]
        while (from != back && out.point(out.previous[from]).y == y) from = out.previous[from]
        while (to != front && out.point(out.next[to]).y == y) to = out.next[to]
    } else {
        while (out.previous[from] != to && out.point(out.previous[from]).y == y) from = out.previous[from]
        while (out.next[to] != from && out.point(out.next[to]).y == y) to = out.next[to]
    }
    val fromX = out.point(from).x
    val toX = out.point(to).x
    if (fromX == toX) return null
    val run = if (fromX < toX) LevelRun(from, to, true) else LevelRun(to, from, false)
    return if (usedLefts.add(run.left)) run else null
}

internal fun ClipSweep.joinLevelRuns() {
    val runs = mutableListOf<LevelRun>()
    levelRuns.forEach { op -> levelRunAt(op)?.let { runs.add(it) } }
    if (runs.size < 2) return
    runs.sortBy { out.point(it.left).x }
    for (i in runs.indices) {
        val first = runs[i]
        for (k in i + 1 until runs.size) {
            val second = runs[k]
            if (xOf(second.left) >= xOf(first.right)) continue
            if (second.goesRight == first.goesRight || xOf(second.right) <= xOf(first.left)) continue
            val y = out.point(first.left).y
            first.left = walk(first.left, xOf(second.left), y, isForward = first.goesRight)
            second.left = walk(second.left, xOf(first.left), y, isForward = !first.goesRight)
            val (forward, backward) = if (first.goesRight) first to second else second to first
            joinFirsts.add(duplicate(forward.left, isAfter = true))
            joinSeconds.add(duplicate(backward.left, isAfter = false))
        }
    }
}

private fun ClipSweep.xOf(op: Int) = out.point(op).x

/** Goes along a level run as far as [limit]. */
private fun ClipSweep.walk(from: Int, limit: Int, y: Int, isForward: Boolean): Int {
    var op = from
    while (true) {
        val after = if (isForward) out.next[op] else out.previous[op]
        if (out.point(after).y != y || xOf(after) > limit) return op
        op = after
    }
}

private fun ClipSweep.duplicate(op: Int, isAfter: Boolean): Int {
    val copy = addPoint(out.point(op), out.mark[op], out.rings[out.ringOf[op]])
    val before = if (isAfter) op else out.previous[op]
    val after = if (isAfter) out.next[op] else op
    out.previous[copy] = before
    out.next[copy] = after
    out.next[before] = copy
    out.previous[after] = copy
    return copy
}

internal fun ClipSweep.joinRuns() {
    for (j in 0 until joinFirsts.size) {
        val op1 = joinFirsts[j]
        val op2 = joinSeconds[j]
        val first = out.ringAt(op1)
        val second = out.ringAt(op2)
        val after = out.next[op1]
        val before = out.previous[op2]
        out.next[op1] = op2
        out.previous[op2] = op1
        out.previous[after] = before
        out.next[before] = after
        if (first === second) splitRing(first, op1, after) else mergeRing(first, second)
    }
}

/** Linking two places of one ring makes two rings of it. */
private fun ClipSweep.splitRing(first: Ring, op1: Int, after: Int) {
    first.isSweepRing = false
    val second = out.addRing()
    second.points = after
    out.setRing(second)
    if (out.ringOf[first.points] == second.number) {
        first.points = op1
        out.ringOf[op1] = first.number
    }
    second.owner = first
    if (!isTree) return
    if (out.contains(outer = second.points, inner = first.points)) {
        first.points = second.points.also { second.points = first.points }
        out.setRing(first)
        out.setRing(second)
    } else if (!out.contains(outer = first.points, inner = second.points)) {
        second.owner = first.owner
    }
    first.splits = (first.splits ?: mutableListOf()).also { it.add(second) }
}

private fun ClipSweep.mergeRing(first: Ring, second: Ring) {
    if (!second.isSweepRing || first.isSweepOuter != second.isSweepOuter) first.isSweepRing = false
    // What the sweep found beside the second ring tells nothing about the first.
    second.isSweepRing = false
    second.points = NONE
    if (!isTree) {
        second.owner = first
        return
    }
    out.setOwner(second, first)
    val splits = second.splits ?: return
    val all = first.splits ?: mutableListOf<Ring>().also { first.splits = it }
    splits.filterTo(all) { it !== first }
    splits.clear()
}

private class LevelRun(var left: Int, val right: Int, val goesRight: Boolean)
