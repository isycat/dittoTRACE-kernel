package dittotrace.footprint.checks

import dittotrace.board.Footprint
import dittotrace.board.rules.BoardCheck
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid

/** Something about a footprint that is wrong, or that is worth a look. */
data class FootprintFault(
    val kind: Kind,
    val severity: Severity,
    val text: String,
    /** What of the footprint it is about. */
    val ids: List<Uuid>,
    val at: Point,
    val layer: Layer = Layer.UNDEFINED,
    /** The check of boards that found it, where one did. */
    val check: BoardCheck? = null,
    val fix: FootprintFix? = null,
) {
    enum class Kind(val title: String) {
        BOARD_RULE("Breaks a rule of boards"),
        PIN_WITHOUT_PAD("A pin of the symbol has no pad"),
        PAD_WITHOUT_PIN("A pad is for no pin of the symbol"),
        NUMBER_TWICE("Two pads have one number, and a number is missing"),
        NO_NUMBER("A pad has no number"),
        NO_PIN_MARK("Nothing shows which way round the part goes"),
        OFF_CENTER("The part is not about its origin"),
        NO_MASK_OPENING("A pad is under the solder mask"),
        NO_PASTE("A pad gets no solder paste"),
        NO_BODY("The outline of the part is not drawn"),
        NO_MODEL("The part has no 3D model"),
    }
}

/** A way to mend a fault. */
class FootprintFix(val title: String, private val change: () -> Footprint) {
    /** The footprint once it is mended. */
    val result: Footprint by lazy(LazyThreadSafetyMode.PUBLICATION) { change() }
}
