package dittotrace.footprint.checks

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.footprints.Counting
import dittotrace.footprints.padGrids
import dittotrace.footprints.renumbered
import dittotrace.geometry.Transform
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.compareNatural
import dittotrace.model.plus

/** What is wrong with the numbers and the layers of pads. */
internal class PadInspection(private val footprint: Footprint, private val wish: InspectionWish) {
    private val pads = footprint.pads.filter { it.canHaveNumber }

    fun faults(): List<FootprintFault> = pins() + numbers() + pads.mapNotNull(::layers)

    private fun fault(kind: FootprintFault.Kind, severity: Severity, text: String, pads: List<Pad>, fix: FootprintFix? = null) =
        FootprintFault(kind, severity, text, pads.map { it.id }, pads.firstOrNull()?.at ?: footprint.at, Layer.FRONT_COPPER, fix = fix)

    private fun pins(): List<FootprintFault> {
        val pins = wish.pins ?: return emptyList()
        val numbers = pads.mapTo(HashSet()) { it.number }
        val missing = (pins - numbers).sortedWith(::compareNatural).map { pin ->
            fault(FootprintFault.Kind.PIN_WITHOUT_PAD, Severity.ERROR, "Pin $pin of the symbol has no pad", emptyList())
        }
        val extra = pads.filter { it.number.isNotEmpty() && it.number !in pins }.groupBy { it.number }.map { (number, pads) ->
            fault(FootprintFault.Kind.PAD_WITHOUT_PIN, Severity.WARNING, "Pad $number is for no pin of the symbol", pads)
        }
        return missing + extra
    }

    /** One number at two places is often meant so, but not where the next number is missing: then a pad was copied. */
    private fun numbers(): List<FootprintFault> {
        val byNumber = pads.groupBy { it.number }
        val values = byNumber.keys.mapNotNull { it.toIntOrNull() }.toSet()
        val gaps = ((values.minOrNull() ?: 0)..(values.maxOrNull() ?: 0)).filter { it !in values }
        val inGrid = footprint.padGrids().firstOrNull()?.pads?.values?.toSet().orEmpty()
        val twice = byNumber.filter { (number, same) -> number.isNotEmpty() && same.count { it.id in inGrid } > 1 }
            .filter { (number, _) -> number.toIntOrNull()?.let { it + 1 in gaps || it - 1 in gaps } == true }
            .map { (number, same) ->
                val text = "${same.size} pads are called $number, and there is no ${gaps.first()}"
                fault(FootprintFault.Kind.NUMBER_TWICE, Severity.WARNING, text, same, recount())
            }
        val without = byNumber[""].orEmpty().filter { it.id in inGrid }
        if (without.isEmpty() || values.isEmpty()) return twice
        val text = if (without.size == 1) "A pad has no number" else "${without.size} pads have no number"
        return twice + fault(FootprintFault.Kind.NO_NUMBER, Severity.WARNING, text, without, recount())
    }

    /** Counted in the way that most of the pads say. */
    private fun recount(): FootprintFix = FootprintFix("Number the pads again") {
        Counting.entries.map(footprint::renumbered).maxBy { counted ->
            counted.pads.zip(footprint.pads).count { (after, before) -> after.number == before.number }
        }
    }

    private fun layers(pad: Pad): FootprintFault? {
        if (!pad.isSoldered || footprint.isNetTie) return null
        val isOnBack = Layer.BACK_COPPER in pad.layers && Layer.FRONT_COPPER !in pad.layers
        val mask = if (isOnBack) Layer.BACK_MASK else Layer.FRONT_MASK
        val paste = if (isOnBack) Layer.BACK_PASTE else Layer.FRONT_PASTE
        fun fix(title: String, layer: Layer) = FootprintFix(title) {
            footprint.copy(pads = footprint.pads.map { if (it.id == pad.id) it.copy(layers = it.layers + layer) else it })
        }
        return when {
            isOpenOn(mask, pad) -> if (isOpenOn(paste, pad) || pad.role == Pad.Role.HEAT_SINK) {
                null
            } else {
                val text = "Pad ${pad.number} gets no solder paste"
                fault(FootprintFault.Kind.NO_PASTE, Severity.WARNING, text, listOf(pad), fix("Give it paste", paste))
            }
            pad.role == Pad.Role.HEAT_SINK -> null
            else -> {
                val text = "Pad ${pad.number} is under the solder mask"
                fault(FootprintFault.Kind.NO_MASK_OPENING, Severity.WARNING, text, listOf(pad), fix("Open the mask", mask))
            }
        }
    }

    /** Whether there is an opening on [layer] over some of [pad], be it its own or that of another pad or a shape. */
    private fun isOpenOn(layer: Layer, pad: Pad): Boolean {
        if (layer in pad.layers) return true
        val box = PlacedPad(pad, Transform()).box
        val isByPad = footprint.pads.any { layer in it.layers && PlacedPad(it, Transform()).box.intersects(box) }
        return isByPad || footprint.isDrawnOn(layer)
    }
}
