package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.Conductor
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemOrder
import dittotrace.board.Net
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.Zone
import dittotrace.files.KicadFormat
import dittotrace.files.embeddedFiles
import dittotrace.files.flag
import dittotrace.files.paper
import dittotrace.files.text
import dittotrace.files.titleBlock
import dittotrace.model.Uuid
import dittotrace.model.compareNatural
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.flag
import dittotrace.syntax.list

/** Writes a `.kicad_pcb` file as [format] has it. [limitedTo] tells what that cannot hold. */
fun writeBoard(board: Board, format: KicadFormat = KicadFormat.KICAD_11): ByteArray =
    writeBoard(WriteFrame(board.limitedTo(format).board, format = format))

private fun writeBoard(frame: WriteFrame): ByteArray {
    val writer = SyntaxWriter()
    val board = checkNotNull(frame.board)
    writer.list("kicad_pcb") {
        version("pcbnew", frame.format.versionOf(board), frame.format)
        list("general") {
            lengths("thickness", board.setup.thickness)
            flag("legacy_teardrops", board.hasOldTeardrops)
        }
        paper(board.paper)
        titleBlock(board.titleBlock)
        layers(board.layers)
        setup(board, frame)
        variables(board.variables)
        variants(board.variants)
        val footprints = board.all<Footprint>().sortedWith(ItemOrder.byLayers)
        for (footprint in footprints) footprint(footprint, WriteFrame(board, footprint, frame.format))
        for (item in board.all<BoardDrawing>().sortedWith(ItemOrder.drawings)) drawing(item, frame)
        for (point in board.all<ReferencePoint>().sortedWith(ItemOrder.points())) referencePoint(point)
        for (item in board.all<Conductor>().sortedWith(ItemOrder.conductors(board.nets))) conductor(item, frame)
        for (zone in board.all<Zone>().sortedWith(ItemOrder.zones(board.nets))) zone(zone, frame)
        val groups = board.all<Group>()
        val generators = board.all<Generator>()
        val known = HashMap<Uuid, BoardItem>()
        if (groups.isNotEmpty() || generators.isNotEmpty()) {
            for (item in board.all<BoardItem>()) known[item.id] = item
            for (footprint in footprints) footprint.items.associateByTo(known) { it.id }
        }
        val order = ItemOrder.byMemberLayers(known::get)
        for (group in groups.sortedWith(order)) group(group) { it in known }
        for (generator in generators.sortedWith(order)) generator(generator, frame)
        for (constraint in board.all<Constraint>().sortedWith(ItemOrder.byLayers)) constraint(constraint)
        if (!frame.isOlder) netChains(board)
        flag("embedded_fonts", board.embedded.hasFonts)
        embeddedFiles(footprints.fold(board.embedded.files) { files, footprint -> files + footprint.embedded.files })
    }
    return writer.finish()
}

/**
 * Writes a `.kicad_mod` file as [format] has it. [limitedTo] tells what that cannot hold. It only names the library that the
 * footprint is from where it [keepsLibrary], for files that are kept apart from that.
 */
fun writeFootprint(footprint: Footprint, format: KicadFormat = KicadFormat.KICAD_11, keepsLibrary: Boolean = false): ByteArray {
    val limited = footprint.limitedTo(format).footprint.run { if (keepsLibrary) this else copy(source = source.copy(library = "")) }
    val frame = WriteFrame(null, limited, format)
    val writer = SyntaxWriter()
    if (format == KicadFormat.KICAD_11) {
        writer.list("kicad_footprint_lib") {
            version(FOOTPRINT_EDITOR, format.footprints, format)
            footprint(limited, frame)
        }
    } else {
        writer.footprint(limited, frame)
    }
    val comments = footprint.comments.joinToString("") { "$it\n" }
    return comments.encodeToByteArray() + writer.finish()
}

private const val FOOTPRINT_EDITOR = "kicad_footprint_editor"

/** Says which version a file is of. Before KiCad 11 the footprint in a file of its own said it itself. */
internal fun SyntaxWriter.versionOfFootprint(frame: WriteFrame) {
    if (frame.isOlder && frame.board == null) version(FOOTPRINT_EDITOR, frame.format.footprints, frame.format)
}

private fun SyntaxWriter.version(generator: String, version: Int, format: KicadFormat) {
    int("version", version)
    text("generator", generator)
    text("generator_version", format.generator)
}

/** Writes an item of any kind. */
internal fun SyntaxWriter.item(item: BoardItem, frame: WriteFrame) {
    when (item) {
        is BoardDrawing -> drawing(item, frame)
        is ReferencePoint -> referencePoint(item)
        is Conductor -> conductor(item, frame)
        is Zone -> zone(item, frame)
        is Pad -> pad(item, frame)
        is Footprint -> footprint(item, WriteFrame(frame.board, item, frame.format))
        is Group -> group(item)
        is Generator -> generator(item, frame)
        is Constraint -> constraint(item)
    }
}

private fun SyntaxWriter.variables(variables: Map<String, String>) {
    for (name in variables.keys.sorted()) {
        list("property") {
            string(name)
            string(variables.getValue(name))
        }
    }
}

private fun SyntaxWriter.variants(variants: Map<String, String>) {
    if (variants.isEmpty()) return
    list("variants") {
        for ((name, description) in variants) {
            list("variant") {
                text("name", name)
                if (description.isNotEmpty()) text("description", description)
            }
        }
    }
}

private fun SyntaxWriter.netChains(board: Board) {
    val chains = HashMap<String, MutableList<Net>>()
    board.nets.table.forEach { _, net ->
        val chain = net.chain.ifEmpty { net.name }
        if (net.isInChain && chain.isNotEmpty()) chains.getOrPut(chain) { mutableListOf() } += net
    }
    if (chains.isEmpty()) return
    list("net_chains") {
        for (name in chains.keys.sortedWith(::compareNatural)) {
            val nets = chains.getValue(name)
            list("net_chain") {
                text("name", name)
                list("members") { for (net in nets.sortedBy { it.name }) text("net", net.name) }
                nets.firstNotNullOfOrNull { it.firstEnd }?.let { text("terminal_pad", it.toString()) }
                nets.firstNotNullOfOrNull { it.lastEnd }?.let { text("terminal_pad", it.toString()) }
            }
        }
    }
}
