package dittotrace.board.lengths

import dittotrace.board.ItemKey
import dittotrace.board.PlacedPad
import dittotrace.board.Via
import dittotrace.geometry.Polyline
import dittotrace.model.Layer

/** A part of the way that a signal takes. */
sealed interface RoutePart {
    /** Tracks on [layer], one after the other. */
    class Tracks(val line: Polyline, val layer: Layer) : RoutePart

    /** A [via] that the signal goes through from layer [first] to [last]. [key] names it on the board, where it is on one. */
    class Passage(val via: Via, val first: Layer, val last: Layer, val key: ItemKey? = null) : RoutePart

    /** A pad where the signal enters or leaves a part. */
    class Landing(val pad: PlacedPad, val key: ItemKey? = null) : RoutePart
}

/** What a way comes to: lengths, and delays in attoseconds. */
data class RouteLength(
    val tracks: Double = 0.0,
    val vias: Double = 0.0,
    val inParts: Double = 0.0,
    val trackDelay: Double = 0.0,
    val viaDelay: Double = 0.0,
    val delayInParts: Double = 0.0,
    val viaCount: Int = 0,
) {
    val total: Double get() = tracks + vias + inParts
    val delay: Double get() = trackDelay + viaDelay + delayInParts

    operator fun plus(other: RouteLength): RouteLength = RouteLength(
        tracks + other.tracks,
        vias + other.vias,
        inParts + other.inParts,
        trackDelay + other.trackDelay,
        viaDelay + other.viaDelay,
        delayInParts + other.delayInParts,
        viaCount + other.viaCount,
    )
}
