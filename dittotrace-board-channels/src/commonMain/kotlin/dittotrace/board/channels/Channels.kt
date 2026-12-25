package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.RepeatOptions
import dittotrace.board.RuleArea
import dittotrace.board.RuleArea.PlacementSource.ComponentClass
import dittotrace.board.RuleArea.PlacementSource.OfGroup
import dittotrace.board.RuleArea.PlacementSource.Sheet
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.editing.withoutUnusedNets
import dittotrace.board.find
import dittotrace.board.members
import dittotrace.board.placed
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleCondition
import dittotrace.board.uniqueZoneName
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.intersect
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import kotlin.random.Random

/** Whether one channel can take on the layout of another. */
sealed interface ChannelMatch {
    /** The handles of the footprints of the target by those of the reference that they stand for. */
    data class Same(val pairs: Map<Int, Int>) : ChannelMatch

    data class Different(val reasons: List<String>) : ChannelMatch
}

/** What footprints can be told by to belong together: [source], for a sheet the [file] it is read from, and their handles. */
class ChannelSource(val source: RuleArea.PlacementSource, val parts: Set<Int>, val file: String = "")

/** A [board] with the layouts of linked areas brought up to date, or null where none changed, and what kept others from it. */
class LinkedUpdate(val board: Board?, val problems: Map<Int, List<String>>)

/** The channels of a board: parts of it that have the same circuit and should have the same layout. */
class Channels(facts: BoardFacts, private val random: Random) {
    private val on = ChannelBoard(facts)
    private val board: Board get() = on.board

    /** A channel for each rule area that places footprints. */
    val areas: List<Channel> by lazy {
        val found = ArrayList<Channel>()
        board.items.forEach { handle, item ->
            val source = (item as? Zone)?.rule?.takeIf { it.placesFootprints }?.source
            val outline = (item as? Zone)?.outline?.outline
            if (source != null && outline != null) {
                val group = if (source is OfGroup) on.groupsNamed(source.name).singleOrNull() else null
                found += Channel(on, partsPlacedBy(source), outline, item.layers, handle, group)
            }
        }
        found
    }

    private val netsOfMany: Set<Int> by lazy { netsInside(areas) }

    /** The channel of the rule area at [handle]. */
    fun area(handle: Int): Channel? = areas.find { it.area == handle }

    /** The sheets, component classes and groups with footprints that areas could be made for. */
    fun sources(): List<ChannelSource> {
        val files = HashMap<String, String>()
        val classes = HashMap<String, MutableSet<Int>>()
        val groups = HashMap<String, MutableSet<Int>>()
        for (handle in on.footprints) {
            val footprint = on.footprint(handle)
            files[footprint.origin.sheetName] = footprint.origin.sheetFile
            for (name in on.facts.componentClasses(footprint)) classes.getOrPut(name) { LinkedHashSet() } += handle
            for (group in on.groupsAround(handle)) {
                val name = (board.items[group] as Group).name
                if (name.isNotEmpty()) groups.getOrPut(name) { LinkedHashSet() } += handle
            }
        }
        val known = files.keys.mapTo(HashSet()) { it.removeSuffix("/") }
        for (sheet in on.partsOfSheets.keys) if (sheet.isNotEmpty() && known.add(sheet)) files["$sheet/"] = ""
        return files.keys.sorted().map { ChannelSource(Sheet(it), on.partsOfSheets.getValue(it.removeSuffix("/")), files.getValue(it)) } +
            classes.keys.sorted().map { ChannelSource(ComponentClass(it), classes.getValue(it)) } +
            groups.keys.sorted().map { ChannelSource(OfGroup(it), groups.getValue(it)) }
    }

    /** The footprints that a rule area with this [source] places. */
    private fun partsPlacedBy(source: RuleArea.PlacementSource): Set<Int> {
        val function = when (source) {
            is Sheet -> "memberOfSheetOrChildren"
            is ComponentClass -> "hasComponentClass"
            is OfGroup -> "memberOfGroup"
        }
        val condition = RuleCondition.parse("A.$function('${source.name.replace("'", "\\'")}')").condition ?: return emptySet()
        return on.footprints.filterTo(LinkedHashSet()) { handle -> on.placed(handle)?.let { on.holds(condition, it) } == true }
    }

    /**
     * The board with a rule area around the footprints of each of [sources] and what is wired between them. Areas that are there
     * for the same source stay, or go with [replacesOld]. With [groupsParts] each area is put in a group with its footprints.
     */
    fun withAreas(sources: List<ChannelSource>, replacesOld: Boolean = false, groupsParts: Boolean = false): Board {
        val edit = LayoutCopying(on, random)
        val made = ArrayList<Pair<Int, ChannelSource>>()
        for (source in sources) {
            val old = oldAreas.filter { (_, own) -> own == source.source }.keys
            if (source.parts.isEmpty() || (old.isNotEmpty() && !replacesOld)) continue
            val outline = AreaOutline(on, source, old).outline() ?: continue
            old.forEach(edit::remove)
            made += edit.add(placementArea("auto-placement-area-${source.source.name}", outline, source.source)) to source
        }
        if (groupsParts) {
            for ((area, source) in made) {
                edit.takeOut(source.parts.map { board.items[it].id })
                edit.put(listOf(area) + source.parts, edit.add(Group(Uuid.random(random), "", emptyList())))
            }
        }
        return edit.board()
    }

    private val oldAreas: Map<Int, RuleArea.PlacementSource> by lazy {
        val found = LinkedHashMap<Int, RuleArea.PlacementSource>()
        board.items.forEach { handle, item ->
            val rule = (item as? Zone)?.rule
            if (rule != null && rule.placesFootprints) found[handle] = rule.source
        }
        found
    }

    private fun placementArea(name: String, outline: Polyline, source: RuleArea.PlacementSource) = Zone(
        id = Uuid.random(random),
        outline = Polygon(outline),
        layers = LayerSet.ALL_COPPER,
        name = name,
        style = ZoneStyle(edge = ZoneStyle.Edge.PLAIN),
        rule = RuleArea(forbidsTracks = false, forbidsVias = false, forbidsPads = false, placesFootprints = true, source = source),
    )

    /** Which footprint of [target] does what each of [reference] does, or why the layout of one does not suit the other. */
    fun match(reference: Channel, target: Channel): ChannelMatch = match(reference, target, netsOfMany)

    /**
     * The board with the layout of [reference] repeated for each of [targets], whose footprints are paired as [match] says. With
     * [isLinked] they are repeated again when [withLinkedUpdated] is asked to.
     */
    fun withRepeated(
        reference: Channel,
        targets: Map<Channel, ChannelMatch.Same>,
        options: RepeatOptions = RepeatOptions(),
        isLinked: Boolean = false,
    ): Board {
        val edit = LayoutCopying(on, random)
        edit.repeat(reference, targets, options)
        if (isLinked && targets.isNotEmpty()) {
            edit.link(
                reference.area,
                targets.map { (target, match) ->
                    target.area to linkAnchor(reference, target, match, options)
                },
                options,
            )
        }
        return edit.board().withoutLoneLinks(linksOf(targets.keys + reference))
    }

    private fun LayoutCopying.repeat(reference: Channel, targets: Map<Channel, ChannelMatch.Same>, options: RepeatOptions) {
        val copies = targets.map { (target, match) -> target to copy(reference, target, match.pairs, options) }
        for ((target, copy) in copies) {
            if (target.group != null) {
                put(copy.made, target.group)
            } else if (options.groupsItems && copy.made.size >= 2) {
                takeOut(copy.changed)
                put(copy.made, add(Group(Uuid.random(random), "", emptyList())))
            }
        }
    }

    private fun linkAnchor(reference: Channel, target: Channel, match: ChannelMatch.Same, options: RepeatOptions): Uuid? =
        Way.anchorPair(reference, match.pairs, options.anchor)?.let { (_, own) -> target.on.footprint(own).id }

    /** Gives the areas a link of their own. */
    private fun LayoutCopying.link(reference: Int?, targets: List<Pair<Int?, Uuid?>>, options: RepeatOptions) {
        val link = Uuid.random(random)
        for ((area, anchor) in targets + (reference to options.anchor)) {
            if (area != null) change(area) { (it as Zone).withRepetition(RuleArea.Repetition(link, options.copy(anchor = anchor))) }
        }
    }

    private fun linksOf(channels: Collection<Channel>): Set<Uuid> = channels.mapNotNullTo(HashSet()) { it.rule?.repetition?.link }

    /**
     * The board with the layout of the rule area at [source] repeated for those that are linked to it. An area is left as it is where
     * its circuit is another by now, or where it shares footprints or its place with another linked area.
     */
    fun withLinkedUpdated(source: Int): LinkedUpdate {
        val linked = areas.filter { it.rule?.repetition != null }
        val reference = linked.find { it.area == source } ?: return LinkedUpdate(null, emptyMap())
        val repetition = checkNotNull(reference.rule?.repetition)
        val overlaps = listOf("The area overlaps another linked one.")
        val room = Room(linked, reference.linkedGroup != null)
        if (!room.isAlone(reference)) return LinkedUpdate(null, mapOf(source to overlaps))
        val problems = LinkedHashMap<Int, List<String>>()
        val targets = LinkedHashMap<Channel, ChannelMatch.Same>()
        for (target in linked.filter { it !== reference && it.rule?.repetition?.link == repetition.link }) {
            val area = target.area ?: continue
            when (val match = match(reference, target)) {
                is ChannelMatch.Different -> problems[area] = match.reasons
                is ChannelMatch.Same -> {
                    val outline = Way.between(reference, target, match.pairs, repetition.options.anchor).of(reference.outline)
                    if (room.takes(target, outline)) targets[target] = match else problems[area] = overlaps
                }
            }
        }
        return LinkedUpdate(if (targets.isEmpty()) null else withRepeated(reference, targets, repetition.options), problems)
    }

    /** Which of the [linked] areas overlap. If [isGrouped], those of groups can. */
    private class Room(private val linked: List<Channel>, private val isGrouped: Boolean) {
        private val uses = linked.flatMap { it.parts }.groupingBy { it }.eachCount()
        private val taken = ArrayList<Polyline>()

        private fun sharesParts(channel: Channel) = channel.parts.any { uses.getValue(it) > 1 }

        private fun isFree(outline: Polyline, own: Channel) = linked.none { it !== own && it.outline.overlaps(outline) }

        fun isAlone(channel: Channel): Boolean = !sharesParts(channel) && (isGrouped || isFree(channel.outline, channel))

        /** Gives [target] the new [outline] if nothing else is there. */
        fun takes(target: Channel, outline: Polyline): Boolean {
            val isOfGroup = isGrouped && target.linkedGroup != null
            val isFree = isOfGroup || (taken.none { it.overlaps(outline) } && isFree(target.outline, target) && isFree(outline, target))
            return (isFree && !sharesParts(target)).also { if (it) taken += outline }
        }
    }

    /** What [handles] of footprints and other items could be repeated for elsewhere on the board. */
    fun selection(handles: Collection<Int>): ChannelSelection = ChannelSelection(on, handles)

    /**
     * The board with groups and linked areas made for the channels of [plan], and the layout of its reference repeated for the
     * others.
     */
    fun withRepeated(plan: ChannelPlan, options: RepeatOptions = RepeatOptions(), isLinked: Boolean = false): Board {
        val reference = plan.reference
        if (plan.targets.isEmpty()) return board
        val edit = LayoutCopying(on, random)
        val names = board.all<Group>().mapTo(HashSet()) { it.name }
        val own = options.copy(anchor = plan.anchor, groupsItems = true)
        val anchors = plan.targets.mapValues { (target, match) -> linkAnchor(reference, target, match, own) }
        val areas = HashMap<Channel, Int>()
        fun framed(channel: Channel, anchor: Uuid): Channel {
            val part = channel.parts.first { on.footprint(it).id == anchor }
            val name = uniqueZoneName("${on.footprint(part).reference} channel", names::contains).also(names::add)
            val sheet = on.footprint(part).origin.sheetName
            val isSheet = on.partsOfSheets[sheet.removeSuffix("/")] == channel.parts
            val area = edit.add(placementArea(name, channel.outline, if (isSheet) Sheet(sheet) else OfGroup(name)))
            val group = edit.add(Group(Uuid.random(random), name, emptyList()))
            edit.put(channel.parts + area, group)
            areas[channel] = area
            return Channel(on, channel.parts, channel.outline, channel.layers, null, group, channel.chosen)
        }
        val framed = framed(reference, plan.anchor)
        val group = checkNotNull(framed.group)
        edit.put(reference.chosen.orEmpty().filter { board.items[it] !is Footprint }, group)
        val wiring = if (own.routing) reference.wiring(on.nets(reference.parts), own.onlyConnectedRouting) else emptySet()
        val others = if (own.otherItems) reference.others() else emptySet()
        edit.put((wiring + others).filter { on.holder(it) == null }, group)
        val targets = plan.targets.entries.associate { (target, match) -> framed(target, checkNotNull(anchors[target])) to match }
        if (isLinked) edit.link(areas[reference], plan.targets.keys.map { areas[it] to anchors[it] }, own)
        edit.repeat(reference, targets, own)
        return edit.board()
    }

    /**
     * The board with the group at [group] laid out like [block], the board of the design block that it was placed from, or the
     * reasons why that cannot be.
     */
    fun withBlockLayout(group: Int, block: BoardFacts): BlockLayout {
        val source = ChannelBoard(block)
        val all = ArrayList<Int>().also { list -> block.board.items.forEach { handle, _ -> list += handle } }
        val members = board.items[group].members.mapNotNull(board.handles::get)
        val lack = if (all.isEmpty()) "The layout of the design block is empty." else "The group has no items."
        if (all.isEmpty() || members.isEmpty()) return BlockLayout.Failed(listOf(lack))
        val parts = source.footprints.toSet()
        val reference = Channel(source, parts, source.outlineOf(all), chosen = all.toSet(), takesInside = false)
        val target = Channel(on, members.filterTo(LinkedHashSet()) { board.items[it] is Footprint }, on.outlineOf(members), group = group)
        val match = if (parts.isEmpty() && target.parts.isEmpty()) ChannelMatch.Same(emptyMap()) else match(reference, target, emptySet())
        if (match !is ChannelMatch.Same) return BlockLayout.Failed((match as ChannelMatch.Different).reasons)
        val anchor = if (match.pairs.isEmpty()) null else source.footprint(Way.first(reference, match.pairs.keys)).id
        val edit = LayoutCopying(on, random)
        edit.put(edit.copy(reference, target, match.pairs, RepeatOptions(anchor = anchor)).made, group)
        val lacksNets = parts.isEmpty() && all.any { block.board.items[it].isWiring }
        return BlockLayout.Done(edit.board().withoutUnusedNets(), lacksNets)
    }
}

/** What became of the layout of a design block. */
sealed interface BlockLayout {
    /** The [board] with the layout. It [lacksNets] where copper came with it that no footprint gives a net. */
    class Done(val board: Board, val lacksNets: Boolean) : BlockLayout

    class Failed(val reasons: List<String>) : BlockLayout
}

/** The board without the links of the rule areas at [areas]. Where that leaves an area linked to no other, its link goes too. */
fun Board.withUnlinked(areas: Collection<Int>): Board {
    val links = areas.mapNotNullTo(HashSet()) { (items.find(it) as? Zone)?.rule?.repetition?.link }
    return edited { areas.forEach { area -> (get(area) as? Zone)?.let { set(area, it.withRepetition(null)) } } }.withoutLoneLinks(links)
}

private fun Board.withoutLoneLinks(links: Set<Uuid>): Board {
    if (links.isEmpty()) return this
    val linked = HashMap<Uuid, MutableList<Int>>()
    items.forEach { handle, item ->
        val link = (item as? Zone)?.rule?.repetition?.link
        if (link != null && link in links) linked.getOrPut(link) { ArrayList() } += handle
    }
    val alone = linked.values.mapNotNull { it.singleOrNull() }
    return if (alone.isEmpty()) this else edited { alone.forEach { set(it, (get(it) as Zone).withRepetition(null)) } }
}

private fun Zone.withRepetition(repetition: RuleArea.Repetition?): Zone = copy(rule = rule?.copy(repetition = repetition))

private fun Polyline.overlaps(other: Polyline): Boolean {
    if (!box.intersects(other.box)) return false
    val common = PolygonSet(mutableListOf(Polygon(copy())))
    common.intersect(PolygonSet(mutableListOf(Polygon(other.copy()))))
    return common.polygons.isNotEmpty()
}
