package dittotrace.board.rules

import dittotrace.board.TeardropStyle
import dittotrace.model.Layer
import dittotrace.model.Severity

/** The least of everything that a board may have, whatever its rules say. Lengths are in nanometres. */
data class LeastSizes(
    val clearance: Int = 0,
    val connection: Int = 0,
    val trackWidth: Int = 200_000,
    val viaRing: Int = 100_000,
    val viaDiameter: Int = 500_000,
    val hole: Int = 300_000,
    val microviaDiameter: Int = 200_000,
    val microviaHole: Int = 100_000,
    val edgeClearance: Int = 500_000,
    val holeClearance: Int = 250_000,
    val holeToHole: Int = 250_000,
    val silkClearance: Int = 0,
    val silkTextHeight: Int = 800_000,
    val silkLineWidth: Int = 80_000,
    /** Gaps narrower than this do not keep a creeping current off. */
    val groove: Int = 0,
    val spokes: Int = 2,
)

/** The sizes of tracks on a layer that give a pair or a single net the impedance that is wanted. */
data class TuningLayer(
    val layer: Layer,
    val width: Int,
    val pairGap: Int = 0,
    /** Attoseconds for each millimetre. */
    val delay: Int = 0,
    val referenceAbove: Layer = Layer.UNDEFINED,
    val referenceBelow: Layer = Layer.UNDEFINED,
)

/** The delay of vias of [viaFirst] to [viaLast] for signals that go from layer [first] to [last]. */
data class ViaDelay(val first: Layer, val last: Layer, val viaFirst: Layer, val viaLast: Layer, val delay: Int)

/** What nets of a class are tuned to. */
data class TuningProfile(
    val name: String,
    val isPair: Boolean = false,
    val impedance: Double = 0.0,
    val frequency: Double = 0.0,
    val layers: List<TuningLayer> = emptyList(),
    /** Whether lengths are compared by the time that signals take. */
    val isInTime: Boolean = false,
    val seesMask: Boolean = false,
    /** Attoseconds for each millimetre of a via. */
    val viaDelay: Int = 0,
    val viaDelays: List<ViaDelay> = emptyList(),
    /** The delay of what joins two nets of a chain. */
    val bridgeDelay: Int = 0,
)

/** What a project says about the rules of its board, besides the net classes and the rule file. */
data class RuleSettings(
    val least: LeastSizes = LeastSizes(),
    val severities: Map<BoardCheck, Severity> = emptyMap(),
    /** How far an outline of lines may be off the curve it stands for. */
    val maxError: Int = 5_000,
    /** How far openings of the mask are to stay off copper of other nets. */
    val maskToCopper: Int = 0,
    /** Whether zones keep round corners also where they bulge out. */
    val keepsOuterFillets: Boolean = false,
    /** Whether the length of a net counts the height of vias. */
    val countsViaHeight: Boolean = true,
    val tuningProfiles: List<TuningProfile> = emptyList(),
    /** The teardrops where a track goes on in a wider one. */
    val trackTeardrops: TeardropStyle = TeardropStyle.DEFAULT,
    val exclusions: List<Exclusion> = emptyList(),
) {
    fun severity(check: BoardCheck): Severity = severities[check] ?: check.usual

    /** The names of the settings with a value that no board can have. */
    fun outOfRange(): List<String> = buildList {
        fun check(name: String, value: Int, from: Double, to: Double) {
            if (value / NANOMETRES !in from..to) add(name)
        }
        with(least) {
            check("clearance", clearance, 0.0, WIDE)
            check("connection", connection, 0.0, WIDEST)
            check("trackWidth", trackWidth, 0.0, WIDE)
            check("viaRing", viaRing, 0.0, WIDE)
            check("viaDiameter", viaDiameter, 0.0, WIDE)
            check("hole", hole, 0.0, WIDE)
            check("microviaDiameter", microviaDiameter, 0.0, SMALL)
            check("microviaHole", microviaHole, 0.0, SMALL)
            check("holeToHole", holeToHole, 0.0, SMALL)
            check("holeClearance", holeClearance, 0.0, WIDEST)
            check("silkClearance", silkClearance, -SMALL, WIDEST)
            check("groove", groove, 0.0, WIDE)
            check("silkTextHeight", silkTextHeight, 0.0, WIDEST)
            check("silkLineWidth", silkLineWidth, 0.0, WIDE)
            check("edgeClearance", edgeClearance, UNSET, WIDE)
            if (spokes !in 0..MOST_SPOKES) add("spokes")
        }
        check("maxError", maxError, LEAST_ERROR, MOST_ERROR)
        check("maskToCopper", maskToCopper, 0.0, WIDE)
    }

    private companion object {
        const val NANOMETRES = 1e6
        const val SMALL = 10.0
        const val WIDE = 25.0
        const val WIDEST = 100.0
        const val UNSET = -0.01
        const val MOST_SPOKES = 99
        const val LEAST_ERROR = 0.001
        const val MOST_ERROR = 0.1
    }
}
