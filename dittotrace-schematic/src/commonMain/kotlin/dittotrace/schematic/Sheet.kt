package dittotrace.schematic

import dittotrace.drawing.Color
import dittotrace.drawing.StyledText
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** The side of a sheet's symbol. */
enum class SheetSide { LEFT, RIGHT, TOP, BOTTOM }

/** Joins what is wired at a point of a sheet's symbol to the hierarchical label of its name on the sheet itself. */
data class SheetPin(
    val id: Uuid,
    val content: StyledText,
    val at: Point,
    val side: SheetSide,
    val shape: LabelShape = LabelShape.INPUT,
    val properties: Map<String, String> = emptyMap(),
) {
    val name: String get() = content.text
}

/** The symbol of a sheet, on the sheet above it. */
data class Sheet(
    override val id: Uuid,
    val at: Point,
    val size: Point,
    val fields: List<Field>,
    val pins: List<SheetPin> = emptyList(),
    val attributes: Attributes = Attributes.NONE,
    val borderWidth: Int = 0,
    val borderColor: Color = Color.UNSPECIFIED,
    val background: Color = Color.UNSPECIFIED,
    val areFieldsAutoplaced: Boolean = false,
    val instances: List<SheetInstance> = emptyList(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    val box: Box get() = Box.ofCorners(at, at + size)
    val name: String get() = fields.find(FieldKind.SHEET_NAME)?.text.orEmpty()

    /** The file of the sheet, as it is written on the sheet above. */
    val fileName: String get() = fields.find(FieldKind.SHEET_FILE)?.text.orEmpty()

    fun instance(path: UuidPath): SheetInstance? = instances.find { it.path == path }
}
