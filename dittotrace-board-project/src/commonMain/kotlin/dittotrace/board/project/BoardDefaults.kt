package dittotrace.board.project

import dittotrace.board.Dimension
import dittotrace.files.Json
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Layer
import kotlin.math.sin

/** The kinds of layers that new lines and texts look alike on. The [key] is what the settings have for it. */
enum class LayerClass(val key: String, val hasTexts: Boolean = true) {
    SILK("silk"),
    COPPER("copper"),
    EDGES("board_outline", hasTexts = false),
    COURTYARD("courtyard", hasTexts = false),
    FABRICATION("fab"),
    OTHER("other"),
    ;

    companion object {
        fun of(layer: Layer): LayerClass = when (layer) {
            Layer.FRONT_SILK, Layer.BACK_SILK -> SILK
            Layer.EDGE_CUTS -> EDGES
            Layer.FRONT_COURTYARD, Layer.BACK_COURTYARD -> COURTYARD
            Layer.FRONT_FABRICATION, Layer.BACK_FABRICATION -> FABRICATION
            else -> if (layer.isCopper) COPPER else OTHER
        }
    }
}

private val USUAL_SIZE = Point(1_000_000, 1_000_000)

/** What a new text looks like. */
data class NewText(
    val size: Point = USUAL_SIZE,
    val thickness: Int = 150_000,
    val isItalic: Boolean = false,
    /** Whether one in a footprint is never upside down. */
    val isUpright: Boolean = true,
)

/** What new dimensions look like, besides their lines and texts. */
data class NewDimension(
    val unit: Dimension.Unit = Dimension.Unit.AUTOMATIC,
    val unitStyle: Dimension.UnitStyle = Dimension.UnitStyle.NONE,
    val precision: Dimension.Precision = Dimension.Precision.X_XXXX,
    val dropsZeros: Boolean = true,
    val textPlace: Dimension.TextPlace = Dimension.TextPlace.OUTSIDE,
    val keepsTextAligned: Boolean = true,
    val arrowLength: Int = 1_270_000,
    val extensionOffset: Int = 500_000,
) {
    val value: Dimension.ValueStyle
        get() = Dimension.ValueStyle(unit = unit, unitStyle = unitStyle, precision = precision, dropsZeros = dropsZeros)

    /** How far its arrows reach to the side. */
    val extensionHeight: Int get() = (arrowLength * sin(ARROW_ANGLE)).rounded()

    fun lines(width: Int): Dimension.LineStyle = Dimension.LineStyle(width, arrowLength, extensionOffset, textPlace, keepsTextAligned)

    private companion object {
        /** 27.5 degrees. */
        const val ARROW_ANGLE = 0.4799655442984406
    }
}

/** What in a footprint takes the looks of the board when it is added to one. */
enum class Restyled(val key: String) {
    FIELDS("fields"),
    TEXTS("text"),

    /** Those that are not on copper. */
    SHAPES("shapes"),
    DIMENSIONS("dimensions"),
    BARCODES("barcodes"),
}

/** What a board has for lines, texts and dimensions that are added to it. Copper areas have defaults of their own. */
data class BoardDefaults(
    val lines: Map<LayerClass, Int> = USUAL_LINES,
    /** Only for the classes that [have][LayerClass.hasTexts] texts of their own. */
    val texts: Map<LayerClass, NewText> = USUAL_TEXTS,
    val dimensions: NewDimension = NewDimension(),
    val restyled: Set<Restyled> = emptySet(),
) {
    fun line(layer: Layer): Int = lines.getValue(LayerClass.of(layer))

    fun text(layer: Layer): NewText = texts[LayerClass.of(layer)] ?: NewText()

    /** The [settings] of a board with these. What they say already stays as it is written. */
    fun putInto(settings: Json.Object): Json.Object {
        val before = of(settings)
        return VALUES.fold(settings) { json, value ->
            val said = value.get(this)
            if (said == value.get(before)) json else json.with("$AT.${value.name}", said)
        }
    }

    /** One member of the settings, and what it is of these. */
    private class Value(val name: String, val get: (BoardDefaults) -> Json, val read: BoardDefaults.(Json) -> BoardDefaults?)

    companion object {
        private const val AT = "board.design_settings.defaults"
        private const val NANOMETRES = 1e6

        /** What lines and texts can be, in millimetres. */
        private val LINES = 1e-6..100.0
        private val SIZES = 0.001..250.0

        private val USUAL_LINES = mapOf(
            LayerClass.SILK to 100_000,
            LayerClass.COPPER to 200_000,
            LayerClass.EDGES to 50_000,
            LayerClass.COURTYARD to 50_000,
            LayerClass.FABRICATION to 100_000,
            LayerClass.OTHER to 100_000,
        )
        private val USUAL_TEXTS = mapOf(
            LayerClass.SILK to NewText(thickness = 100_000),
            LayerClass.COPPER to NewText(Point(1_500_000, 1_500_000), 300_000),
            LayerClass.FABRICATION to NewText(),
            LayerClass.OTHER to NewText(),
        )

        /** What [settings] say. As in KiCad, what is missing or can't be is as usual. */
        fun of(settings: Json.Object): BoardDefaults = VALUES.fold(BoardDefaults()) { defaults, value ->
            settings["$AT.${value.name}"]?.let { value.read(defaults, it) } ?: defaults
        }

        /** The [settings] as KiCad reads them like this does: what isn't said of upright texts it takes for no. */
        fun saidForKicad(settings: Json.Object): Json.Object = LayerClass.entries.filter { it.hasTexts }.fold(settings) { json, of ->
            val name = "$AT.${of.key}_text_upright"
            if (json[name] == null) json.with(name, Json.Flag(NewText().isUpright)) else json
        }

        private fun length(
            name: String,
            range: ClosedRange<Double>,
            get: (BoardDefaults) -> Int,
            set: BoardDefaults.(Int) -> BoardDefaults,
        ) = Value(name, { Json.Number("${get(it) / NANOMETRES}") }) { json ->
            (json as? Json.Number)?.value?.takeIf { it in range }?.let { set((it * NANOMETRES).rounded()) }
        }

        /** Only the two lengths of dimensions are in nanometres in the file. */
        private fun nanometres(name: String, get: (NewDimension) -> Int, set: NewDimension.(Int) -> NewDimension) =
            Value(name, { Json.of(get(it.dimensions)) }) { json ->
                (json as? Json.Number)?.value?.let { copy(dimensions = dimensions.set(it.rounded())) }
            }

        private fun flag(name: String, get: (BoardDefaults) -> Boolean, set: BoardDefaults.(Boolean) -> BoardDefaults) =
            Value(name, { Json.Flag(get(it)) }) { json -> (json as? Json.Flag)?.let { set(it.value) } }

        /** One of [all], of which the settings have the number. */
        private fun <T> choice(name: String, all: List<T>, get: (NewDimension) -> T, set: NewDimension.(T) -> NewDimension) =
            Value(name, { Json.of(all.indexOf(get(it.dimensions))) }) { json ->
                (json as? Json.Number)?.value?.let { all.getOrNull(it.toInt()) }?.let { copy(dimensions = dimensions.set(it)) }
            }

        private fun ofTexts(of: LayerClass): List<Value> {
            fun get(all: BoardDefaults) = all.texts.getValue(of)
            fun BoardDefaults.with(change: NewText.() -> NewText) = copy(texts = texts + (of to texts.getValue(of).change()))
            return listOf(
                length("${of.key}_text_size_h", SIZES, { get(it).size.x }) { with { copy(size = Point(it, size.y)) } },
                length("${of.key}_text_size_v", SIZES, { get(it).size.y }) { with { copy(size = Point(size.x, it)) } },
                length("${of.key}_text_thickness", LINES, { get(it).thickness }) { with { copy(thickness = it) } },
                flag("${of.key}_text_italic", { get(it).isItalic }) { with { copy(isItalic = it) } },
                flag("${of.key}_text_upright", { get(it).isUpright }) { with { copy(isUpright = it) } },
            )
        }

        private val OF_DIMENSIONS = listOf(
            choice("dimension_units", Dimension.Unit.entries, { it.unit }) { copy(unit = it) },
            choice("dimension_precision", Dimension.Precision.entries, { it.precision }) { copy(precision = it) },
            choice("dimensions.units_format", Dimension.UnitStyle.entries, { it.unitStyle }) { copy(unitStyle = it) },
            flag("dimensions.suppress_zeroes", { it.dimensions.dropsZeros }) { copy(dimensions = dimensions.copy(dropsZeros = it)) },
            choice("dimensions.text_position", listOf(Dimension.TextPlace.OUTSIDE, Dimension.TextPlace.IN_LINE), { it.textPlace }) {
                copy(textPlace = it)
            },
            flag("dimensions.keep_text_aligned", { it.dimensions.keepsTextAligned }) {
                copy(dimensions = dimensions.copy(keepsTextAligned = it))
            },
            nanometres("dimensions.arrow_length", { it.arrowLength }) { copy(arrowLength = it) },
            nanometres("dimensions.extension_offset", { it.extensionOffset }) { copy(extensionOffset = it) },
        )

        private val VALUES: List<Value> = LayerClass.entries.flatMap { of ->
            listOf(length("${of.key}_line_width", LINES, { it.lines.getValue(of) }) { copy(lines = lines + (of to it)) }) +
                if (of.hasTexts) ofTexts(of) else emptyList()
        } + OF_DIMENSIONS + Restyled.entries.map { of ->
            flag("apply_defaults_to_fp_${of.key}", { of in it.restyled }) { copy(restyled = if (it) restyled + of else restyled - of) }
        }
    }
}
