package dittotrace.board.connectivity

/** All that is joined to the items under [handles] other than by areas, each piece of it once. Areas themselves are in none. */
fun Connectivity.pieces(handles: Iterable<Int>): List<List<Node>> {
    val seen = HashSet<Node>()
    val pieces = ArrayList<List<Node>>()
    for (handle in handles) {
        for (node in nodesOfItem(handle)) if (node !is Node.Island && seen.add(node)) pieces += pieceOf(node, seen)
    }
    return pieces
}

private fun Connectivity.pieceOf(node: Node, seen: MutableSet<Node>): List<Node> {
    val piece = arrayListOf(node)
    var next = 0
    while (next < piece.size) neighbours(piece[next++]).filterTo(piece) { it !is Node.Island && seen.add(it) }
    return piece
}
