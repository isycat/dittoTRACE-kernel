package dittotrace.board.rules

import dittotrace.board.view.ZoneItem
import dittotrace.model.LayerSet
import dittotrace.nets.NetClass
import dittotrace.nets.NetClassSum
import kotlin.math.max

/** A rule that also has a net class or an area by which it is found sooner than by asking its condition. */
internal class SourcedRule(val rule: Rule, val netClass: String? = null, val area: ZoneItem? = null)

/** The rules that follow from the settings, the net classes and the keepout areas of a board. Later ones win over earlier ones. */
internal class ImplicitRules(private val facts: BoardFacts, private val settings: RuleSettings) {
    private val least = settings.least
    private val rules = ArrayList<SourcedRule>()

    fun all(): List<SourcedRule> {
        addSettings()
        val classes = facts.netClassSums
        val clearances = ArrayList<SourcedRule>()
        for (sum in classes) {
            val values = sum.values
            values.clearance?.let { clearances += ofClass(sum, "", NetClass::clearance, ConstraintKind.CLEARANCE, Limits(least = it)) }
            values.trackWidth?.let {
                rules += ofClass(sum, "", NetClass::trackWidth, ConstraintKind.TRACK_WIDTH, Limits(least.trackWidth, it))
            }
        }
        // The widest clearance goes last, so it is the one that holds between two classes.
        rules += clearances.sortedBy { it.rule.constraints[0].limits.least }
        classes.forEach(::addSizes)
        classes.forEach(::addTuning)
        addEqualLengths(classes)
        facts.zones.forEach(::addKeepout)
        return rules
    }

    private fun setting(
        name: String,
        vararg limits: Pair<ConstraintKind, Int>,
        condition: String? = null,
        layers: LayerSet = LayerSet.ALL,
    ) {
        val constraints = limits.map { (kind, least) -> Constraint(kind, Limits(least = least)) }
        rules +=
            SourcedRule(Rule("board setup constraints$name", constraints, condition?.let(::parsed), layers, origin = Rule.Origin.SETTINGS))
    }

    private fun addSettings() {
        setting(
            "",
            ConstraintKind.TRACK_WIDTH to least.trackWidth,
            ConstraintKind.CONNECTION_WIDTH to least.connection,
            ConstraintKind.HOLE_SIZE to least.hole,
            ConstraintKind.ANNULAR_WIDTH to least.viaRing,
            ConstraintKind.VIA_DIAMETER to least.viaDiameter,
            ConstraintKind.HOLE_TO_HOLE to least.holeToHole,
        )
        setting(" zone fill strategy", ConstraintKind.LEAST_SPOKES to least.spokes)
        setting(" silk", ConstraintKind.SILK_CLEARANCE to least.silkClearance, layers = LayerSet.SILK)
        setting(" silk text height", ConstraintKind.TEXT_HEIGHT to least.silkTextHeight, layers = LayerSet.SILK)
        setting(" silk line width", ConstraintKind.LINE_WIDTH to least.silkLineWidth, layers = LayerSet.SILK)
        setting(" hole", ConstraintKind.HOLE_CLEARANCE to least.holeClearance)
        setting(" edge", ConstraintKind.EDGE_CLEARANCE to least.edgeClearance)
        val courtyard = Constraint(ConstraintKind.COURTYARD_CLEARANCE)
        rules += SourcedRule(Rule("board setup constraints courtyard", listOf(courtyard), origin = Rule.Origin.SETTINGS))
        setting(
            " micro-via",
            ConstraintKind.HOLE_SIZE to least.microviaHole,
            ConstraintKind.VIA_DIAMETER to least.microviaDiameter,
            condition = IS_MICROVIA,
        )
        val barcode = Constraint(ConstraintKind.PHYSICAL_CLEARANCE, Limits(least = BARCODE_SEPARATION))
        rules += SourcedRule(
            Rule("barcode visual separation default", listOf(barcode), parsed("A.Type == 'Barcode'"), origin = Rule.Origin.BARCODE),
        )
    }

    /** A rule for the nets of a class, named by the one of its classes that sets the value that [source] reads. */
    private fun ofClass(
        sum: NetClassSum,
        what: String,
        source: (NetClass) -> Int?,
        kind: ConstraintKind,
        limits: Limits,
        condition: String? = null,
    ): SourcedRule {
        val name = "netclass '${sum.source(source)?.name ?: sum.name}'$what"
        return SourcedRule(
            Rule(name, listOf(Constraint(kind, limits)), condition?.let(::parsed), origin = Rule.Origin.NET_CLASS),
            sum.name,
        )
    }

    private fun addSizes(sum: NetClassSum) = with(sum.values) {
        pairWidth?.let {
            rules += ofClass(sum, " diff pair", NetClass::pairWidth, ConstraintKind.TRACK_WIDTH, Limits(least.trackWidth, it), IN_PAIR)
        }
        pairGap?.let { gap ->
            rules += ofClass(sum, "", NetClass::pairGap, ConstraintKind.PAIR_GAP, Limits(least.clearance, gap))
            if (gap < (clearance ?: 0)) {
                rules += ofClass(sum, " diff pair", NetClass::pairGap, ConstraintKind.CLEARANCE, Limits(least = gap), IS_COUPLED)
            }
        }
        viaDiameter?.let {
            rules += ofClass(sum, "", NetClass::viaDiameter, ConstraintKind.VIA_DIAMETER, Limits(least.viaDiameter, it), IS_NO_MICROVIA)
        }
        viaDrill?.let { rules += ofClass(sum, "", NetClass::viaDrill, ConstraintKind.HOLE_SIZE, Limits(least.hole, it), IS_NO_MICROVIA) }
        buriedViaDiameter?.let {
            val limits = Limits(least.viaDiameter, it)
            rules += ofClass(sum, " buried via", NetClass::buriedViaDiameter, ConstraintKind.VIA_DIAMETER, limits, IS_BURIED)
        }
        buriedViaDrill?.let {
            rules += ofClass(sum, " buried via", NetClass::buriedViaDrill, ConstraintKind.HOLE_SIZE, Limits(least.hole, it), IS_BURIED)
        }
        microviaDiameter?.let {
            val limits = Limits(least.microviaDiameter, it)
            rules += ofClass(sum, " uvia", NetClass::microviaDiameter, ConstraintKind.VIA_DIAMETER, limits, IS_MICROVIA)
        }
        microviaDrill?.let {
            rules += ofClass(sum, " uvia", NetClass::microviaDrill, ConstraintKind.HOLE_SIZE, Limits(least.microviaHole, it), IS_MICROVIA)
        }
        Unit
    }

    private fun addTuning(sum: NetClassSum) {
        val name = sum.values.tuningProfile
        val profile = settings.tuningProfiles.find { it.name == name }?.takeIf { name.isNotEmpty() } ?: return
        for (layer in profile.layers) {
            if (layer.width <= 0 || (profile.isPair && layer.pairGap <= 0)) continue
            val isOnLayer = "A.Layer == '${layer.layer.fileName}'"
            fun add(kind: ConstraintKind, limits: Limits, condition: String) {
                val severity = settings.severity(BoardCheck.TUNING_PROFILE_TRACKS)
                val rule = Rule(
                    "tuning profile '$name'",
                    listOf(Constraint(kind, limits)),
                    parsed(isOnLayer + condition),
                    severity = severity,
                    origin = Rule.Origin.TUNING_PROFILE,
                )
                rules += SourcedRule(rule, sum.name)
            }
            val width = Limits(max(least.trackWidth, layer.width), layer.width, layer.width)
            add(ConstraintKind.TRACK_WIDTH, width, if (profile.isPair) " && $IN_PAIR" else "")
            if (profile.isPair) {
                val gap = layer.pairGap
                add(ConstraintKind.PAIR_GAP, Limits(max(least.clearance, gap), gap, gap), " && $IN_PAIR")
                if (gap < (sum.values.clearance ?: 0)) add(ConstraintKind.CLEARANCE, Limits(least = gap), " && $IS_COUPLED")
            }
        }
    }

    /** One rule for all nets that go by a class first, whichever others they have, as these are measured against each other. */
    private fun addEqualLengths(classes: List<NetClassSum>) {
        for ((group, sums) in classes.groupBy { it.classes.first() }) {
            val equal = group.equalLengths
            if (group.isDefault || !equal.isOn) continue
            // That for pairs goes last, so that it is the one that the tuning of a pair asks for.
            val constraints = listOfNotNull(equal.within?.to(false), equal.withinPairs?.to(true)).map { (most, isWithinPairs) ->
                Constraint(ConstraintKind.SKEW, Limits(most = most), equal.isInTime, isWithinPairs, equal.followsChains)
            }
            val rule = Rule("netclass '${group.name}'", constraints, origin = Rule.Origin.NET_CLASS, equalClass = group.name)
            sums.mapTo(rules) { SourcedRule(rule, it.name) }
        }
    }

    private fun addKeepout(area: ZoneItem) {
        val rule = area.item.rule ?: return
        val banned = rule.banned
        if (banned.isEmpty()) return
        val name = if (area.item.name.isEmpty()) "keepout area" else "keepout area '${area.item.name}'"
        val owner = area.footprint?.let { " of ${it.reference.ifEmpty { "unassigned footprint" }}" }.orEmpty()
        val constraint = Constraint(ConstraintKind.DISALLOW, banned = banned)
        val condition = parsed("A.intersectsKeepout('${area.item.id}')")
        val keepout = Rule(name + owner, listOf(constraint), condition, area.layers, origin = Rule.Origin.KEEPOUT)
        rules += SourcedRule(keepout, area = area)
    }

    private fun parsed(condition: String): RuleCondition = checkNotNull(RuleCondition.parse(condition).condition) { condition }

    private companion object {
        const val BARCODE_SEPARATION = 1_000_000
        const val IN_PAIR = "A.inDiffPair('*')"
        const val IS_COUPLED = "AB.isCoupledDiffPair()"
        const val IS_MICROVIA = "A.Via_Type == 'Micro'"
        const val IS_BURIED = "A.isBuriedVia()"
        const val IS_NO_MICROVIA = "A.Via_Type != 'Micro'"
    }
}
