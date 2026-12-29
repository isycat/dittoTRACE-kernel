package dittotrace.board

import dittotrace.drawing.HorizontalAlign
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** A unit that lengths in tables are written in. */
enum class TableUnit { MILLIMETRE, INCH, MIL }

/** A column that a table made from the board can have. */
class ColumnKind(val word: String, val heading: String, val align: HorizontalAlign, val isUsual: Boolean, val label: String)

/** A column of such a table. A [width] of 0 is what its texts need. */
data class TableColumn(
    val kind: ColumnKind,
    val heading: String = kind.heading,
    val align: HorizontalAlign = kind.align,
    val width: Int = 0,
    val isShown: Boolean = true,
)

/** Which holes a drill chart lists. */
data class DrillFilter(
    val plated: Boolean = true,
    val unplated: Boolean = true,
    val vias: Boolean = true,
    val slots: Boolean = true,
    val backDrills: Boolean = true,
    val castellated: Boolean = true,
)

/** A table whose texts follow the board. */
data class GeneratedTable(
    override val id: Uuid,
    val source: Source,
    val columns: List<TableColumn>,
    val body: TableBody,
    override val layer: Layer,
    val unit: TableUnit = TableUnit.MILLIMETRE,
    val precision: Int = DEFAULT_PRECISION,
    /** What rows are about, by their number. */
    val rowKeys: Map<Int, String> = emptyMap(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : LayerItem,
    BoardDrawing {
    /**
     * Whether it says what it has in plain words, as "Front copper" and "0.6 × 1.8 mm", with the most frequent holes first and without
     * the layers that lie on the outer copper. It is written as a note, as no other program knows of it.
     */
    val isPlain: Boolean get() = PLAIN in properties

    /** What a table is made from. */
    sealed interface Source {
        val kinds: List<ColumnKind>
    }

    /** The holes. [marks] are the numbers of the shapes drawn in [markColumn], by row. */
    data class Holes(
        val filter: DrillFilter = DrillFilter(),
        val hasTotals: Boolean = true,
        val markColumn: Int = -1,
        val marks: Map<Int, Int> = emptyMap(),
    ) : Source {
        override val kinds: List<ColumnKind> get() = DRILL_COLUMNS
    }

    /** The layers the board is made of. */
    data object Stack : Source {
        override val kinds: List<ColumnKind> get() = STACK_COLUMNS
    }

    companion object {
        const val DEFAULT_PRECISION: Int = 3

        /** The note on a table that is in plain words. */
        const val PLAIN: String = "dittotrace.plain"

        val DRILL_COLUMNS: List<ColumnKind> = listOf(
            ColumnKind("symbol", "SYM", HorizontalAlign.CENTER, true, "Symbol"),
            ColumnKind("drill_diameter", "DRILL DIA", HorizontalAlign.RIGHT, true, "Drill diameter"),
            ColumnKind("slot_size", "SLOT W x L", HorizontalAlign.RIGHT, true, "Slot size"),
            ColumnKind("plating", "PLATED", HorizontalAlign.CENTER, true, "Plating"),
            ColumnKind("operation_count", "OPS", HorizontalAlign.RIGHT, true, "Operation count"),
            ColumnKind("site_count", "SITE COUNT", HorizontalAlign.RIGHT, false, "Site count"),
            ColumnKind("layer_span", "FROM / TO", HorizontalAlign.CENTER, true, "Layer span"),
            ColumnKind("operation", "OPERATION", HorizontalAlign.LEFT, false, "Operation"),
            ColumnKind("protection", "PROTECTION", HorizontalAlign.LEFT, false, "Protection"),
            ColumnKind("backdrill_stub", "BACKDRILL STUB", HorizontalAlign.RIGHT, false, "Backdrill stub"),
            ColumnKind("aspect_ratio", "ASPECT RATIO", HorizontalAlign.RIGHT, false, "Aspect ratio"),
            ColumnKind("description", "DESCRIPTION", HorizontalAlign.LEFT, false, "Description"),
            ColumnKind("tolerance", "TOLERANCE", HorizontalAlign.RIGHT, false, "Diameter tolerance"),
        )

        val STACK_COLUMNS: List<ColumnKind> = listOf(
            ColumnKind("layer", "Layer Name", HorizontalAlign.LEFT, true, "Layer"),
            ColumnKind("type", "Type", HorizontalAlign.LEFT, true, "Type"),
            ColumnKind("material", "Material", HorizontalAlign.LEFT, true, "Material"),
            ColumnKind("thickness", "Thickness", HorizontalAlign.RIGHT, true, "Thickness"),
            ColumnKind("color", "Color", HorizontalAlign.LEFT, true, "Color"),
            ColumnKind("epsilon_r", "Epsilon R", HorizontalAlign.RIGHT, true, "Epsilon R"),
            ColumnKind("loss_tangent", "Loss Tangent", HorizontalAlign.RIGHT, true, "Loss Tan"),
        )

        /** The layers such a table can be on: those that nothing is made from. */
        fun isAllowedOn(layer: Layer): Boolean = layer.isUser
    }
}
