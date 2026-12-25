package dittotrace.board.generators

import dittotrace.board.Generator
import dittotrace.board.Generator.Flag
import dittotrace.board.Generator.Number
import dittotrace.board.Generator.Path
import dittotrace.board.Generator.Place
import dittotrace.board.Generator.Text
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.find
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.nearestPoint
import dittotrace.model.Layer
import dittotrace.routing.MeanderSettings
import dittotrace.routing.MeanderSettings.Side
import dittotrace.routing.TuneMode
import dittotrace.routing.TuneResult
import dittotrace.routing.TuneTarget
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Turns between [start] and [end] of a track or a pair that give it the length it is to have. */
data class TuningPattern(
    val mode: TuneMode,
    val layer: Layer,
    val start: Point,
    val end: Point,
    val settings: MeanderSettings = MeanderSettings(),
    /** Whether the lengths in [settings] count and not those that rules ask for. */
    val overridesRules: Boolean = false,
    /** The track as it is without turns, or null where that is not known yet. */
    val line: Polyline? = null,
    /** The other track of a pair without turns. */
    val partnerLine: Polyline? = null,
    val trackWidth: Int = 0,
    val gap: Int = 0,
    val net: String = "",
    /** What the length comes to with the turns. */
    val length: Long = 0,
    val fit: TuneResult.Fit = TuneResult.Fit.TUNED,
) {
    private val isPair: Boolean get() = mode == TuneMode.PAIR

    /** How far the middle of the pair is from the first track at the start and at the end. */
    private val middleAtStart: Point get() = if (isPair) partnerLine?.let { (it.first() - start) / 2 } ?: Point.ZERO else Point.ZERO
    private val middleAtEnd: Point get() = if (isPair) partnerLine?.let { (it.last() - end) / 2 } ?: Point.ZERO else Point.ZERO

    /** The first side of the way that the turns go along. */
    private val firstSide: Segment get() {
        val side = line?.takeIf { it.segmentCount > 0 }?.segment(0) ?: Segment(start, end)
        return Segment(side.a + middleAtStart, side.b + middleAtStart)
    }

    /** How far the outside of the turns is from the middle beyond the amplitude. */
    private val margin: Int get() = (trackWidth / 2.0).roundToInt() + if (isPair) trackWidth + gap else 0

    /** Points to take hold of the pattern by: both ends, how far out the turns go, and how far they are from each other. */
    data class Handles(val start: Point, val end: Point, val amplitude: Point, val spacing: Point)

    val handles: Handles get() {
        val side = firstSide
        val reach = (settings.mostAmplitude + margin) * if (settings.firstSide == Side.LEFT) -1 else 1
        val out = (side.b - side.a).perpendicular.resized(reach)
        val along = (side.b - side.a).resized((settings.spacing * SPACING_SHOWN).roundToInt())
        return Handles(start + middleAtStart, end + middleAtEnd, side.a + out, side.a + out + along)
    }

    fun withStart(handle: Point): TuningPattern = copy(start = handle - middleAtStart)

    fun withEnd(handle: Point): TuningPattern = copy(end = handle - middleAtEnd)

    /** The pattern with turns that go out as far as [handle], on that side first. */
    fun withAmplitude(handle: Point): TuningPattern {
        val side = firstSide
        val amplitude = onGrid(side.lineDistance(handle).toDouble() - margin)
        val first = if (side.side(handle) < 0) Side.LEFT else Side.RIGHT
        val least = minOf(settings.leastAmplitude, amplitude)
        return copy(settings = settings.copy(mostAmplitude = amplitude, leastAmplitude = least, firstSide = first))
    }

    /** The pattern with turns as far from each other as [handle] is from that of the amplitude. */
    fun withSpacing(handle: Point): TuningPattern {
        val across = Segment(firstSide.a, handles.amplitude)
        return copy(settings = settings.copy(spacing = onGrid(across.lineDistance(handle) / SPACING_SHOWN)))
    }

    private fun onGrid(length: Double) = maxOf(1, (length / HANDLE_GRID).roundToInt()) * HANDLE_GRID

    /** Whether any of [tracks] turns away from the line that the pattern has without turns. */
    fun hasTurns(tracks: List<Track>): Boolean {
        val lines = listOfNotNull(line, partnerLine.takeIf { isPair }).filter { it.size >= 2 }
        if (lines.isEmpty() || line == null) return true
        val reach = (trackWidth / 2).toLong()
        fun isOff(p: Point): Boolean {
            val (near, on) = lines.map { it.nearestPoint(p) to it }.minBy { (at, _) -> at.squaredDistanceTo(p) }
            return near.squaredDistanceTo(p) > reach * reach && near != on.first() && near != on.last()
        }
        return tracks.any { isOff(it.start) || isOff(it.end) || (it is TrackArc && isOff(it.mid)) }
    }

    /** What [old], or a new generator with its values, is with the values of this pattern. */
    fun addTo(old: Generator): Generator = old.copy(
        type = TYPE,
        layer = layer,
        values = buildMap {
            put("origin", Place(start))
            put("end", Place(end))
            put("tuning_mode", Text(MODES.getValue(mode)))
            put("initial_side", Text(SIDES.getValue(settings.firstSide)))
            put("last_status", Text(FITS.getValue(fit)))
            put("is_time_domain", Flag(settings.isInTime))
            put("corner_radius_percent", Number(settings.cornerPercent.toDouble()))
            put("single_sided", Flag(settings.isSingleSided))
            put("rounded", Flag(settings.isRounded))
            put("max_amplitude", settings.mostAmplitude.asNumber())
            put("min_amplitude", settings.leastAmplitude.asNumber())
            put("min_spacing", settings.spacing.asNumber())
            putTarget("target_length", settings.length)
            putTarget("target_delay", settings.delay)
            putTarget("target_skew", settings.skew)
            put("last_track_width", trackWidth.asNumber())
            put("last_diff_pair_gap", gap.asNumber())
            put("last_tuning_length", Number(length / UNITS))
            put("last_netname", Text(net))
            put("override_custom_rules", Flag(overridesRules))
            line?.let { put("base_line", Path(it)) }
            partnerLine?.let { put("base_line_coupled", Path(it)) }
        },
    )

    private fun MutableMap<String, Generator.Value>.putTarget(name: String, target: TuneTarget) {
        put("${name}_min", Number((if (target.isOpen) target.wanted - OPEN_SLACK else target.least) / UNITS))
        put(name, Number(target.wanted / UNITS))
        put("${name}_max", Number((if (target.isOpen) target.wanted + OPEN_SLACK else target.most) / UNITS))
    }

    companion object {
        const val TYPE: String = Generator.TUNING_PATTERN
        const val NAME: String = "Tuning Pattern"
        private const val UNITS = 1e6
        private const val OPEN_SLACK = 100_000
        private const val SPACING_SHOWN = 1.5
        private const val HANDLE_GRID = 10_000
        private val MODES = mapOf(TuneMode.TRACK to "single", TuneMode.PAIR to "diff_pair", TuneMode.SKEW to "diff_pair_skew")
        private val SIDES = mapOf(Side.LEFT to "left", Side.POINTER to "default", Side.RIGHT to "right")
        private val FITS =
            mapOf(TuneResult.Fit.TOO_LONG to "too_long", TuneResult.Fit.TOO_SHORT to "too_short", TuneResult.Fit.TUNED to "tuned")

        private fun <T> Map<T, String>.find(word: String?): T? = entries.find { it.value == word }?.key

        private fun Generator.units(name: String): Long? = number(name)?.let { (it * UNITS).roundToLong() }

        private fun Generator.target(name: String, usual: TuneTarget): TuneTarget {
            val target = TuneTarget.of(units(name) ?: return usual)
            if (target.isOpen) return target
            return target.copy(least = units("${name}_min") ?: target.least, most = units("${name}_max") ?: target.most)
        }

        /** The pattern that [generator] makes, or null where it makes something else. */
        fun of(generator: Generator): TuningPattern? = if (generator.type != TYPE) {
            null
        } else {
            with(generator) {
                val usual = MeanderSettings()
                val amplitude = length("max_amplitude") ?: usual.mostAmplitude
                TuningPattern(
                    mode = MODES.find(text("tuning_mode")) ?: TuneMode.TRACK,
                    layer = layer,
                    start = place("origin") ?: Point.ZERO,
                    end = place("end") ?: Point.ZERO,
                    settings = usual.copy(
                        leastAmplitude = length("min_amplitude") ?: usual.leastAmplitude,
                        mostAmplitude = amplitude,
                        spacing = length("min_spacing") ?: usual.spacing,
                        isRounded = flag("rounded") ?: false,
                        cornerPercent = number("corner_radius_percent")?.toInt() ?: usual.cornerPercent,
                        isSingleSided = flag("single_sided") ?: false,
                        firstSide = SIDES.find(text("initial_side")) ?: usual.firstSide,
                        length = target("target_length", usual.length),
                        delay = target("target_delay", usual.delay),
                        skew = target("target_skew", usual.skew),
                        isInTime = flag("is_time_domain") ?: false,
                    ),
                    overridesRules = flag("override_custom_rules") ?: false,
                    line = path("base_line"),
                    partnerLine = path("base_line_coupled"),
                    trackWidth = length("last_track_width") ?: 0,
                    gap = length("last_diff_pair_gap") ?: 0,
                    net = text("last_netname").orEmpty(),
                    length = units("last_tuning_length") ?: 0,
                    fit = FITS.find(text("last_status")) ?: TuneResult.Fit.TUNED,
                )
            }
        }
    }
}
