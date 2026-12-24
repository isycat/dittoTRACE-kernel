package dittotrace.schematic

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineEnding
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Bytes
import dittotrace.model.LibraryId
import dittotrace.model.Uuid

/** Something drawn on a sheet. */
sealed interface SchematicItem {
    val id: Uuid
    val isLocked: Boolean

    /** What users have noted on the item. */
    val properties: Map<String, String>
}

/** Joins the wires that cross at a point. A [diameter] of 0 is that of the design. */
data class Junction(
    override val id: Uuid,
    val at: Point,
    val diameter: Int = 0,
    val color: Color = Color.UNSPECIFIED,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

/** Says that nothing is to be connected to a point. */
data class NoConnect(
    override val id: Uuid,
    val at: Point,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

/** The slanted end of a wire at a bus, or of a bus at another where it [joinsBuses]. */
data class BusEntry(
    override val id: Uuid,
    val at: Point,
    val size: Point,
    val stroke: Stroke = Stroke(),
    val joinsBuses: Boolean = false,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    val end: Point get() = at + size
}

/** A straight line. A line that is only drawn, and not wired, is one of [Kind.NOTE]. */
data class Line(
    override val id: Uuid,
    val kind: Kind,
    val start: Point,
    val end: Point,
    val stroke: Stroke = Stroke(),
    val startEnding: LineEnding = LineEnding.NONE,
    val endEnding: LineEnding = LineEnding.NONE,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    enum class Kind { WIRE, BUS, NOTE }
}

data class Drawing(
    override val id: Uuid,
    val graphic: Graphic,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

/** An area whose symbols and nets take over what its labels and attributes say. */
data class RuleArea(
    override val id: Uuid,
    val graphic: Graphic,
    val attributes: Attributes = Attributes.NONE,
    val instances: List<AreaInstance> = emptyList(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    val outline: Figure.Polygon get() = graphic.figure as Figure.Polygon
}

/** A picture whose middle is at [at]. [content] is the file it was read from. */
data class Picture(
    override val id: Uuid,
    val at: Point,
    val content: Bytes,
    val scale: Double = 1.0,
    val rotation: Angle = Angle.ZERO,
    val opacity: Double = 1.0,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

/** A text on the sheet. One that is not left out of simulation can hold instructions for it. */
data class Note(
    override val id: Uuid,
    val content: StyledText,
    val at: Point,
    val isExcludedFromSimulation: Boolean = false,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

data class TextBox(
    override val id: Uuid,
    val box: TextBoxContent,
    val isExcludedFromSimulation: Boolean = false,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

/** The way a label's text goes from the point it names. */
enum class Spin(val angle: Angle) {
    LEFT(Angle.HALF),
    UP(Angle.QUARTER),
    RIGHT(Angle.ZERO),
    BOTTOM(Angle.THREE_QUARTER),
    ;

    /** [format] turned and set to one side as a label of this spin has it. */
    fun applyTo(format: TextFormat): TextFormat = format.copy(
        angle = if (this == UP || this == BOTTOM) Angle.QUARTER else Angle.ZERO,
        horizontal = if (this == LEFT || this == BOTTOM) HorizontalAlign.RIGHT else HorizontalAlign.LEFT,
    )

    companion object {
        /** The way a text goes that is written with [text]'s angle and side. */
        internal fun of(text: StyledText): Spin {
            val isRight = text.format.horizontal == HorizontalAlign.RIGHT
            return if (text.format.angle == Angle.QUARTER) (if (isRight) BOTTOM else UP) else (if (isRight) LEFT else RIGHT)
        }
    }
}

/** The outline of a label: the first five are those of signals, the rest those of labels that carry rules. */
enum class LabelShape { INPUT, OUTPUT, BIDIRECTIONAL, TRI_STATE, PASSIVE, DOT, ROUND, DIAMOND, RECTANGLE }

/** Names what is wired at a point, or for [Kind.DIRECTIVE] says what rules it follows. */
data class Label(
    override val id: Uuid,
    val kind: Kind,
    val content: StyledText,
    val at: Point,
    val shape: LabelShape = kind.shape,
    val fields: List<Field> = emptyList(),
    val areFieldsAutoplaced: Boolean = false,

    /** How far a directive label stands from its point. */
    val pinLength: Int = DEFAULT_PIN_LENGTH,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    /** How far a name reaches: the sheet, the whole design, or the sheet and the pin of the one above that is its symbol. */
    enum class Kind(val shape: LabelShape) {
        LOCAL(LabelShape.INPUT),
        DIRECTIVE(LabelShape.ROUND),
        GLOBAL(LabelShape.BIDIRECTIONAL),
        HIERARCHICAL(LabelShape.INPUT),
    }

    val text: String get() = content.text
    val spin: Spin get() = Spin.of(content)

    companion object {
        /** 100 thousandths of an inch. */
        const val DEFAULT_PIN_LENGTH: Int = 25400
    }
}

/** Items that are chosen and moved as one. [source] is the design block they came from. */
data class Group(
    override val id: Uuid,
    val name: String,
    val members: Set<Uuid>,
    val source: LibraryId? = null,
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem

/** The same item with another [id], locked or not. */
fun SchematicItem.renamed(id: Uuid, isLocked: Boolean = this.isLocked): SchematicItem = when (this) {
    is Junction -> copy(id = id, isLocked = isLocked)
    is NoConnect -> copy(id = id, isLocked = isLocked)
    is BusEntry -> copy(id = id, isLocked = isLocked)
    is Line -> copy(id = id, isLocked = isLocked)
    is Drawing -> copy(id = id, isLocked = isLocked)
    is RuleArea -> copy(id = id, isLocked = isLocked)
    is Picture -> copy(id = id, isLocked = isLocked)
    is Note -> copy(id = id, isLocked = isLocked)
    is TextBox -> copy(id = id, isLocked = isLocked)
    is TextTable -> copy(id = id, isLocked = isLocked)
    is Label -> copy(id = id, isLocked = isLocked)
    is Sheet -> copy(id = id, isLocked = isLocked)
    is Group -> copy(id = id, isLocked = isLocked)
    is Symbol -> copy(id = id, isLocked = isLocked)
}
