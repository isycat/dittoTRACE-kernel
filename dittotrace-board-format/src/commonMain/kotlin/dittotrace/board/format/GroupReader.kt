package dittotrace.board.format

import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Nets
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.ItemName
import dittotrace.drawing.format.only
import dittotrace.drawing.format.outline
import dittotrace.drawing.format.values
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.id
import dittotrace.yaml.read

/** Reads what is about several [items] of a board, once all of those are there. */
internal class GroupReader(private val nets: Nets.Editor, private val ids: GivenIds, private val items: NamedItems) {
    private fun YamlNode.member(): Uuid = items.idOf(ItemName.parse(text()) ?: fail("'${text()}' is no id of an item"))

    private fun Entries.members(): List<Uuid> = take(MEMBERS)?.list { it.member() }.orEmpty()

    /** The id that is written, or one that follows from the [name] and the [members]. */
    private fun Entries.id(kind: IdMixer.Kind, name: String, members: List<Uuid>): Uuid = ids.unique(
        take("id")?.only { id() } ?: members.sorted().fold(IdMixer(kind).add(name)) { mixer, id -> mixer.add(id) }.id(),
    )

    fun groups(node: YamlNode): List<BoardItem> = node.list { item ->
        val entries = Entries(item)
        val name = entries.need("group").text()
        val members = entries.members()
        val source = entries.take("block")
        Group(
            entries.id(IdMixer.Kind.GROUP, name, members),
            name,
            members,
            source?.let { LibraryId.parse(it.text()) ?: it.fail("This is no name of a block in a library") },
            entries.flag("locked"),
            entries.notes(),
        ).also { entries.finish() }
    }

    fun generated(node: YamlNode): List<BoardItem> = node.list { item ->
        val entries = Entries(item)
        val type = entries.need("generated").text()
        val name = entries.text("name")
        val members = entries.members()
        Generator(
            entries.id(IdMixer.Kind.GENERATED, "$type $name", members),
            type,
            name,
            entries.need("layer").layer(),
            values(entries),
            entries.take("templates")?.list(::template).orEmpty(),
            members,
            entries.flag("locked"),
            entries.notes(),
        ).also { entries.finish() }
    }

    private fun values(entries: Entries): Map<String, Generator.Value> {
        val values = LinkedHashMap<String, Generator.Value>()
        fun all(key: String, read: (YamlNode) -> Generator.Value) = entries.take(key)?.entries { name, node -> values[name] = read(node) }
        all("numbers") { node -> Generator.Number(node.only { number() }) }
        all("flags") { Generator.Flag(it.flag()) }
        all("texts") { Generator.Text(it.text()) }
        all("places") { node -> Generator.Place(node.only { point() }) }
        all("paths") { Generator.Path(it.outline(isClosed = false)) }
        all("cells") { cells -> Generator.Cells(cells.list { node -> node.only { Point(whole().toInt(), whole().toInt()) } }) }
        return values
    }

    private fun template(node: YamlNode): Generator.Template {
        val entries = Entries(node)
        val name = entries.need("template").text()
        val net = entries.text("net")
        val via = ConductorReader(nets, GivenIds()) {}.readTemplate(entries.need("via"), net)
        entries.finish()
        return Generator.Template(name, via)
    }

    fun constraints(node: YamlNode): List<BoardItem> = node.list { item ->
        val entries = Entries(item)
        val line = entries.need("constraint").line()
        val form = ConstraintForm.ALL.values.find { line.startsWith(it.start) } ?: line.fail("'${line.word()}' is no constraint")
        val values = line.read(LineValues(form))
        line.finish()
        val members = entries.take(MEMBERS)?.list { member ->
            val said = member.values(LineValues(MemberForm))
            Constraint.Member(
                items.idOf(checkNotNull(said[MemberForm.item])),
                said[MemberForm.anchor] ?: Constraint.Anchor.WHOLE,
                said[MemberForm.corner] ?: 0,
            )
        }.orEmpty()
        val id =
            values[form.id] ?: members.fold(IdMixer(IdMixer.Kind.CONSTRAINT).add(form.start)) { mixer, member -> mixer.add(member.id) }.id()
        Constraint(
            ids.unique(id),
            form.kind,
            members,
            values[form.value]?.let { if (form.kind.hasLength) it * ConstraintForm.UNITS_PER_MILLIMETRE else it },
            form.onlyMeasures !in values,
            entries.notes(),
        ).also { entries.finish() }
    }

    /** Reads which nets are one chain through parts, and at which pads each chain ends. */
    fun chains(node: YamlNode) = node.entries { name, chain ->
        val entries = Entries(chain)
        val first = entries.take(CHAIN_START)?.member()
        val last = entries.take(CHAIN_END)?.member()
        for (net in entries.need("nets").texts()) {
            val handle = nets.named(net)
            nets[handle] = nets[handle].copy(chain = name, firstEnd = first, lastEnd = last)
        }
        entries.finish()
    }
}
