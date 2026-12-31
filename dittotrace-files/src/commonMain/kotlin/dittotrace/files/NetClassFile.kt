package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.drawing.LineStyle
import dittotrace.model.withBracedOverbars
import dittotrace.nets.EqualLengths
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern
import dittotrace.nets.forEachBusMember
import dittotrace.syntax.formatNumber
import kotlin.math.roundToInt
import kotlin.math.sign

/** Reads the `net_settings` of a project file, whichever version they are of. */
fun netClasses(settings: Json.Object): NetClasses {
    val version = settings.whole("meta.version") ?: NEWEST
    val entries = settings.list("classes").filterIsInstance<Json.Object>().filter { it.text("name") != null }
    val read = entries.mapIndexed { index, entry ->
        netClass(entry).let {
            if (version <
                WITH_PRIORITIES
            ) {
                it.copy(priority = index)
            } else {
                it
            }
        }
    }
    val classes = read.filter { !it.isDefault }.associateBy { it.name }
    val patterns = LinkedHashSet<NetPattern>()
    val saved = if (version <
        WITH_PATTERNS
    ) {
        netsOf(entries, version)
    } else {
        settings.list("netclass_patterns").filterIsInstance<Json.Object>().map(::pattern)
    }
    for ((pattern, name) in saved) if (pattern != null && name != null) forEachBusMember(pattern) { patterns += NetPattern(it, name) }
    return NetClasses(
        read.lastOrNull { it.isDefault }?.let { if (version < WITH_PRIORITIES) it.copy(priority = Int.MAX_VALUE) else it }
            ?: NetClass.DEFAULT,
        classes,
        settings.members("netclass_assignments").mapValues { (_, names) -> assigned(names) }.filterValues { it.isNotEmpty() },
        patterns.toList(),
        settings.members("net_colors").mapValues { (_, color) ->
            (color as? Json.Text)?.let { Color.parse(it.value) } ?: Color.UNSPECIFIED
        },
        texts(settings.members("net_chain_classes")),
        texts(settings.members("net_chain_netclasses")),
    )
}

private fun pattern(entry: Json.Object) = entry.text("pattern") to entry.text("netclass")

/** Old files named the nets of a class inside it. */
private fun netsOf(entries: List<Json.Object>, version: Int) = entries.flatMap { entry ->
    entry.list("nets").filterIsInstance<Json.Text>().map { net ->
        (if (version < WITH_BRACED_OVERBARS) withBracedOverbars(net.value) else net.value) to entry.text("name")
    }
}

private fun assigned(names: Json): Set<String> = when (names) {
    is Json.Text -> setOf(names.value).filterTo(HashSet()) { it.isNotEmpty() }
    is Json.Array -> names.items.mapNotNullTo(LinkedHashSet()) { (it as? Json.Text)?.value }
    else -> emptySet()
}

private fun texts(members: Map<String, Json>) =
    members.mapValues { (_, name) -> (name as? Json.Text)?.value.orEmpty() }.filterValues { it.isNotEmpty() }

private fun netClass(entry: Json.Object): NetClass {
    val name = entry.text("name").orEmpty()
    val base = if (name == NetClass.DEFAULT_NAME) NetClass.DEFAULT.copy(priority = -1) else NetClass(name)

    fun onBoard(key: String) = entry.number(key)?.let { rounded(it * NANOMETRES) }

    fun onSheet(key: String) = entry.number(key)?.let { rounded(it * MIL) }

    fun color(key: String) = entry.text(key)?.let(Color::parse) ?: Color.UNSPECIFIED
    return NetClass(
        name,
        entry.whole("priority") ?: base.priority,
        onBoard("clearance"),
        onBoard("track_width"),
        onBoard("via_diameter"),
        onBoard("via_drill"),
        onBoard("microvia_diameter"),
        onBoard("microvia_drill"),
        onBoard(BURIED_VIA),
        onBoard(BURIED_VIA_DRILL),
        onBoard("diff_pair_width"),
        onBoard("diff_pair_gap"),
        onBoard("diff_pair_via_gap"),
        (entry[NARROW] as? Json.Flag)?.value,
        onSheet("wire_width"),
        onSheet("bus_width"),
        entry.whole("line_style")?.let { LineStyle.entries.getOrNull(it + 1) },
        color("pcb_color"),
        color("schematic_color"),
        entry.text("tuning_profile").orEmpty(),
        equalLengths(entry),
    ).orElse(base)
}

private fun equalLengths(entry: Json.Object): EqualLengths {
    fun flag(key: String, usual: Boolean) = (entry[key] as? Json.Flag)?.value ?: usual

    fun limit(keys: LimitKeys, usual: EqualLengths.Limit) = EqualLengths.Limit(
        entry.number(keys.length)?.let { rounded(it * NANOMETRES) } ?: usual.length,
        entry.whole(keys.delay) ?: usual.delay,
        flag(keys.isOn, usual.isOn),
    )
    return EqualLengths.NONE.run {
        EqualLengths(limit(EQUAL, all), limit(EQUAL_IN_PAIRS, inPairs), flag(EQUAL_DELAYS, isInTime), flag(EQUAL_CHAINS, followsChains))
    }
}

/** What of this is not as usual, for the entry of a class. */
private fun EqualLengths.members(): Map<String, Json> = buildMap {
    fun put(keys: LimitKeys, limit: EqualLengths.Limit, usual: EqualLengths.Limit) {
        if (limit.isOn != usual.isOn) put(keys.isOn, Json.Flag(limit.isOn))
        if (limit.length != usual.length) put(keys.length, decimal(limit.length / NANOMETRES))
        if (limit.delay != usual.delay) put(keys.delay, Json.of(limit.delay))
    }
    val usual = EqualLengths.NONE
    put(EQUAL, all, usual.all)
    put(EQUAL_IN_PAIRS, inPairs, usual.inPairs)
    if (isInTime != usual.isInTime) put(EQUAL_DELAYS, Json.Flag(isInTime))
    if (followsChains != usual.followsChains) put(EQUAL_CHAINS, Json.Flag(followsChains))
}

private fun rounded(value: Double): Int = (value + value.sign / 2).toInt()

/** These `net_settings` in the form of the newest version. Those that are in it already stay as they are, with all that they say. */
fun newestNetSettings(settings: Json.Object): Json.Object =
    if ((settings.whole("meta.version") ?: NEWEST) >= NEWEST) settings else netClasses(settings).toJson()

/** The `net_settings` of a project file that say this. */
fun NetClasses.toJson(): Json.Object {
    fun texts(map: Map<String, String>) = Json.Object(map.mapValues { Json.Text(it.value) })
    return Json.Object(
        mapOf(
            "classes" to Json.Array((listOf(default) + classes.entries.sortedBy { it.key }.map { it.value }).map(::toJson)),
            "meta" to Json.Object(mapOf("version" to Json.of(NEWEST))),
            "net_colors" to Json.Object(netColors.mapValues { Json.Text(it.value.toCss()) }),
            "net_chain_classes" to texts(chainClasses),
            "net_chain_netclasses" to texts(chainNetClasses),
            "netclass_assignments" to Json.Object(labels.mapValues { (_, names) -> Json.Array(names.sorted().map(Json::Text)) }),
            "netclass_patterns" to
                Json.Array(
                    patterns.map { Json.Object(mapOf("netclass" to Json.Text(it.className), "pattern" to Json.Text(it.pattern))) },
                ),
        ),
    )
}

private fun toJson(netClass: NetClass): Json.Object = with(netClass) {
    val onBoard = mapOf(
        "clearance" to clearance,
        "track_width" to trackWidth,
        "via_diameter" to viaDiameter,
        "via_drill" to viaDrill,
        "microvia_diameter" to microviaDiameter,
        "microvia_drill" to microviaDrill,
        BURIED_VIA to buriedViaDiameter,
        BURIED_VIA_DRILL to buriedViaDrill,
        "diff_pair_width" to pairWidth,
        "diff_pair_gap" to pairGap,
        "diff_pair_via_gap" to pairViaGap,
    )
    val members = linkedMapOf<String, Json>(
        "name" to Json.Text(name),
        "priority" to Json.of(priority),
        "schematic_color" to Json.Text(schematicColor.toCss()),
        "pcb_color" to Json.Text(boardColor.toCss()),
        "tuning_profile" to Json.Text(tuningProfile),
    )
    for ((key, value) in onBoard) if (value != null) members[key] = decimal(value / NANOMETRES)
    wireWidth?.let { members["wire_width"] = Json.of((it.toDouble() / MIL).roundToInt()) }
    busWidth?.let { members["bus_width"] = Json.of((it.toDouble() / MIL).roundToInt()) }
    narrowsAtPads?.let { members[NARROW] = Json.Flag(it) }
    lineStyle?.let { members["line_style"] = Json.of(it.ordinal - 1) }
    members += equalLengths.members()
    Json.Object(members)
}

private fun decimal(value: Double): Json.Number = Json.Number(formatNumber(value).let { if ('.' in it || 'e' in it) it else "$it.0" })

// What net classes say here that KiCad has no place for, and passes over.
private const val BURIED_VIA = "buried_via_diameter"
private const val BURIED_VIA_DRILL = "buried_via_drill"
private const val NARROW = "narrow_at_pads"
private const val EQUAL_DELAYS = "equal_delays"
private const val EQUAL_CHAINS = "equal_through_parts"

private class LimitKeys(val isOn: String, val length: String, val delay: String)

private val EQUAL = LimitKeys("equal_lengths", "equal_within", "equal_within_delay")
private val EQUAL_IN_PAIRS = LimitKeys("equal_in_pairs", "equal_within_pairs", "equal_within_pairs_delay")

private const val WITH_BRACED_OVERBARS = 1
private const val WITH_PATTERNS = 3
private const val WITH_PRIORITIES = 4
private const val NEWEST = 5
private const val NANOMETRES = 1e6
private const val MIL = 254
