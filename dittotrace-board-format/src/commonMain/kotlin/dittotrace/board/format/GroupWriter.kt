package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Net
import dittotrace.board.Nets
import dittotrace.board.Via
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.outline
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.write

/** Writes what is about several items of a board, which it calls by their [names]. */
internal class GroupWriter(private val board: Board, private val names: ItemNames) {
    fun write(writer: YamlWriter) = with(writer) {
        list("groups", board.all<Group>().inOrder { group(it) }) { item { group(it) } }
        list("generated", board.all<Generator>().inOrder { generator(it) }) { item { generator(it) } }
        list("constraints", board.all<Constraint>().inOrder { constraint(it) }) { item { constraint(it) } }
        section("chains") { chains() }
    }

    /** These in the order of what [write] writes of them, so that no id that is not written has a part in it. */
    private fun <T> List<T>.inOrder(write: YamlWriter.(T) -> Unit): List<T> {
        if (size < 2) return this
        return map { it to YamlWriter(PLACES).apply { write(it) }.toByteArray().decodeToString() }.sortedBy { it.second }.map { it.first }
    }

    private fun YamlWriter.head(item: BoardItem) {
        if (item.id in names.named) line("id") { id(item.id) }
        if (item.isLocked) flag("locked", true)
    }

    private fun YamlWriter.members(members: List<Uuid>) {
        val known = members.map(names::nameOf).filter { it.part != null || it.id in board.handles }
        list(MEMBERS, known.sorted()) { textItem(it.toString()) }
    }

    private fun YamlWriter.group(group: Group) {
        text("group", group.name)
        head(group)
        group.source?.let { text("block", it.toString()) }
        members(group.members)
        notes(group.properties)
    }

    private fun YamlWriter.generator(item: Generator) {
        text("generated", item.type)
        if (item.name.isNotEmpty()) text("name", item.name)
        head(item)
        text("layer", LayerWords.of(item.layer))
        settings(item)
        list("templates", item.templates) { template ->
            val via = template.item as? Via ?: error("Only vias can be templates")
            item {
                text("template", template.name)
                if (via.net != Nets.NONE) text("net", board.nets.name(via.net))
                via("via", via)
            }
        }
        members(item.members)
        notes(item.properties)
    }

    /** What the generator is set to, by the kind of value. */
    private fun YamlWriter.settings(item: Generator) {
        val byKey = item.values.toList().sortedBy { it.first }
        fun values(kind: String, write: YamlWriter.(String, Generator.Value) -> Unit) =
            section(kind) { for ((key, value) in byKey) write(key, value) }
        values("numbers") { key, value -> if (value is Generator.Number) line(key) { number(value.value) } }
        values("flags") { key, value -> if (value is Generator.Flag) flag(key, value.value) }
        values("texts") { key, value -> if (value is Generator.Text) text(key, value.text) }
        values("places") { key, value -> if (value is Generator.Place) line(key) { point(value.at) } }
        values("paths") { key, value -> if (value is Generator.Path) outline(key, value.line) }
        values("cells") { key, value ->
            if (value is Generator.Cells) list(key, value.cells) { lineItem { whole(it.x.toLong()).whole(it.y.toLong()) } }
        }
    }

    private fun YamlWriter.constraint(item: Constraint) {
        val form = ConstraintForm.ALL.getValue(item.kind)
        val values = LineValues(form)
        values[form.value] = item.value?.let { if (item.kind.hasLength) it / ConstraintForm.UNITS_PER_MILLIMETRE else it }
        values.say(form.onlyMeasures, !item.isDriving)
        values[form.id] = item.id.takeIf { it in names.named }
        line("constraint") { write(values) }
        val member = LineValues(MemberForm)
        list(MEMBERS, item.members) {
            member.clear()
            member[MemberForm.item] = names.nameOf(it.id)
            member.say(MemberForm.anchor, it.anchor, Constraint.Anchor.WHOLE)
            member.say(MemberForm.corner, it.index, 0)
            lineItem { write(member) }
        }
        notes(item.properties)
    }

    private fun YamlWriter.chains() {
        val chains = HashMap<String, MutableList<Net>>()
        board.nets.table.forEach { _, net ->
            // A net that has ends and names no chain is one by itself.
            val chain = net.chain.ifEmpty { if (net.firstEnd != null || net.lastEnd != null) net.name else "" }
            if (chain.isNotEmpty()) chains.getOrPut(chain) { ArrayList() } += net
        }
        for (name in chains.keys.sortedWith(NATURAL_ORDER)) {
            val nets = chains.getValue(name)
            section(name) {
                texts("nets", nets.map { it.name }.sortedWith(NATURAL_ORDER))
                nets.firstNotNullOfOrNull { it.firstEnd }?.let { text(CHAIN_START, names.nameOf(it).toString()) }
                nets.firstNotNullOfOrNull { it.lastEnd }?.let { text(CHAIN_END, names.nameOf(it).toString()) }
            }
        }
    }
}
