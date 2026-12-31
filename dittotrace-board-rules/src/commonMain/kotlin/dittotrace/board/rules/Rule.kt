package dittotrace.board.rules

import dittotrace.board.RuleArea
import dittotrace.board.ZoneJoin
import dittotrace.model.LayerSet
import dittotrace.model.Severity

/** The least, the wanted and the most of something; null where there is no limit. */
data class Limits(val least: Int? = null, val wanted: Int? = null, val most: Int? = null) {
    val isEmpty: Boolean get() = least == null && wanted == null && most == null
}

/** What a rule can keep out of a place. */
enum class Banned {
    THROUGH_VIA,
    BLIND_VIA,
    BURIED_VIA,
    MICRO_VIA,
    TRACK,
    PAD,
    ZONE,
    TEXT,
    GRAPHIC,
    HOLE,
    FOOTPRINT,
}

/** What may not be in an area. */
internal val RuleArea.banned: Set<Banned> get() = buildSet {
    if (forbidsTracks) add(Banned.TRACK)
    if (forbidsVias) addAll(listOf(Banned.THROUGH_VIA, Banned.BLIND_VIA, Banned.BURIED_VIA, Banned.MICRO_VIA))
    if (forbidsPads) add(Banned.PAD)
    if (forbidsFills) add(Banned.ZONE)
    if (forbidsFootprints) add(Banned.FOOTPRINT)
}

/** One limit that a rule sets. What it holds besides its [kind] depends on that. */
data class Constraint(
    val kind: ConstraintKind,
    val limits: Limits = Limits(),
    /** Whether the limits are times in attoseconds, and not lengths. */
    val isTime: Boolean = false,
    /** Whether a skew is that of the two nets of a pair, and not of all the nets the rule fits. */
    val isWithinPairs: Boolean = false,
    /** Whether a skew is that of whole chains of nets, for nets that are in one. */
    val followsChains: Boolean = false,
    val banned: Set<Banned> = emptySet(),
    val zoneJoin: ZoneJoin? = null,
    /** What must hold for an item. */
    val assertion: RuleCondition? = null,
    /** Where the current of a chain of nets returns, by the names of the layer and the net. */
    val returnLayer: String = "",
    val returnNet: String = "",
)

/** Limits for the items on [layers] for which [condition] holds, or for all where that is null. */
class Rule(
    val name: String,
    val constraints: List<Constraint>,
    val condition: RuleCondition? = null,
    val layers: LayerSet = LayerSet.ALL,
    /** What the rule itself calls its layers; empty where it says nothing of them. */
    val layerText: String = "",
    /** How much it matters where the rule is broken; null leaves that to the settings of the board. */
    val severity: Severity? = null,
    /** Where the rule comes from. */
    val origin: Origin = Origin.USER,
    /** The net class whose nets are to be equally long, where the rule says that; empty for all others. */
    val equalClass: String = "",
) {
    enum class Origin { USER, SETTINGS, BARCODE, NET_CLASS, TUNING_PROFILE, KEEPOUT }

    /** Whether the rule stands for a setting of the board, and was not written by the user. */
    val isImplicit: Boolean get() = origin != Origin.USER

    /** What reports call the rule. */
    val title: String get() = if (isImplicit) name else "rule '$name'"
}
