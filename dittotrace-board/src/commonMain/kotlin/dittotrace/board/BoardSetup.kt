package dittotrace.board

import dittotrace.geometry.Point
import dittotrace.model.Layer

/** What is done with all vias that do not say otherwise, on each side. */
data class ViaFinish(
    val hasFrontMask: Boolean = true,
    val hasBackMask: Boolean = true,
    val isFrontCovered: Boolean = false,
    val isBackCovered: Boolean = false,
    val isFrontPlugged: Boolean = false,
    val isBackPlugged: Boolean = false,
    val isCapped: Boolean = false,
    val isFilled: Boolean = false,
)

/** What a board says about how it is made. */
data class BoardSetup(
    val thickness: Int = 1_600_000,
    /** Null where the file says nothing about the stack. */
    val stackup: Stackup? = null,
    /** How much larger the openings in the mask are than the pads, on every side. */
    val maskExpansion: Int = 0,
    val minMaskWidth: Int = 0,
    val pasteMargin: Int = 0,
    val pasteMarginRatio: Double = 0.0,
    val allowsMaskBridges: Boolean = false,
    val vias: ViaFinish = ViaFinish(),
    /** Where the pattern of hatched zones starts, by layer. */
    val hatchOffsets: Map<Layer, Point> = emptyMap(),
    /** The point that drill and placement files count from. */
    val origin: Point = Point.ZERO,
    val gridOrigin: Point = Point.ZERO,
    val drillSymbols: DrillSymbols = DrillSymbols(),
    /** How the board was last plotted, word by word as the file says it. */
    val plotting: Map<String, String> = emptyMap(),
)
