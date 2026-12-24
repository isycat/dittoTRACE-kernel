package dittotrace.schematic.editing

import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.StyledText
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.EscapeFor
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.model.escaped
import dittotrace.model.unescaped
import dittotrace.nets.BusGroup
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
import dittotrace.schematic.Margins
import dittotrace.schematic.Note
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Spin
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextBoxContent

/** The kinds of texts on a sheet that can be made into each other. */
enum class TextKind(internal val label: Label.Kind?) {
    LOCAL(Label.Kind.LOCAL),
    GLOBAL(Label.Kind.GLOBAL),
    HIERARCHICAL(Label.Kind.HIERARCHICAL),
    DIRECTIVE(Label.Kind.DIRECTIVE),
    NOTE(null),
    BOX(null),
}

/** Makes labels, notes and text boxes into texts of another kind. They stay the same items in the same groups. */
data class ChangeTextKind(override val path: String, val items: Set<Int>, val to: TextKind, override val seed: Uuid, val grid: Grid) :
    SheetCommand {
    override val name get() = "Change To"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(items)?.let { return it }
        val others = items.filter { draft[it].kind == null }
        if (others.isNotEmpty()) return Outcome.Refused("Some items are not texts", others)
        val view = schematic.viewOf(path) ?: return Outcome.Refused("No sheet shows $path")
        for (handle in items) {
            val item = draft[handle]
            if (item.kind == to) continue
            val new = if (to == TextKind.BOX) item.boxed(view.box(handle)) else item.unboxed()
            draft[handle] = if (new is Label) view.withFieldsPlaced(new) else new
        }
        draft.settle(items)
        return null
    }

    private val SchematicItem.kind: TextKind?
        get() = when (this) {
            is Label -> TextKind.entries.find { it.label == kind }
            is Note -> TextKind.NOTE
            is TextBox -> TextKind.BOX
            else -> null
        }

    private val SchematicItem.styled: StyledText
        get() = when (this) {
            is Label -> if (kind == Label.Kind.DIRECTIVE) content.copy(text = EMPTY) else content.copy(text = unescaped(content.text))
            is Note -> content
            else -> (this as TextBox).box.content
        }

    private fun SchematicItem.boxed(place: Box): TextBox {
        val style = styled
        val margin = (style.format.size.y * MARGIN).toInt()
        val slack = margin / SLACK
        val isUpright = style.format.angle == Angle.QUARTER
        val isRight = style.format.horizontal == HorizontalAlign.RIGHT
        val box = place.inflated(margin)
        val before = if (isRight) slack else 0
        val after = slack - before
        val start = if (isUpright) Point(0, -after) else Point(-before, 0)
        val end = if (isUpright) Point(0, before) else Point(after, 0)
        val content = style.copy(format = style.format.copy(vertical = VerticalAlign.TOP))
        val inside = TextBoxContent(content, box.origin + start, box.end + end, Margins(margin))
        return TextBox(id, inside, properties = properties)
    }

    private fun SchematicItem.unboxed(): SchematicItem {
        val style = styled
        val at = when (this) {
            is Label -> at
            is Note -> at
            else -> (this as TextBox).textPoint()
        }
        val kind = to.label ?: return Note(id, style.copy(format = style.format.copy(vertical = VerticalAlign.BOTTOM)), at)
        val old = this as? Label
        val turns = old != null && (old.kind == Label.Kind.LOCAL) != (kind == Label.Kind.LOCAL) &&
            old.kind != Label.Kind.DIRECTIVE && kind != Label.Kind.DIRECTIVE
        val spin = labelSpin(style).let { if (turns) it.opposite else it }
        val format = spin.applyTo(style.format)
        val fields = old?.fields.orEmpty().filter { it.kind != FieldKind.INTERSHEET_REFERENCES || kind == Label.Kind.GLOBAL }
        val text = if (kind == Label.Kind.DIRECTIVE) "" else netName(style.text)
        val netClass = Field(FieldKind.USER, "Netclass", style.copy(format = format), at)
        return Label(
            id,
            kind,
            StyledText(text, format, style.link),
            at,
            shape = if (kind == Label.Kind.DIRECTIVE) LabelShape.ROUND else old?.shape?.takeIf { it in FLAGS } ?: kind.shape,
            fields = if (kind == Label.Kind.DIRECTIVE && old == null) listOf(netClass) else fields,
            areFieldsAutoplaced = true,
            properties = properties,
        )
    }

    private fun labelSpin(style: StyledText): Spin {
        val isRight = style.format.horizontal == HorizontalAlign.RIGHT
        val isUpright = style.format.angle == Angle.QUARTER || style.format.angle == Angle.THREE_QUARTER
        return if (isUpright) (if (isRight) Spin.BOTTOM else Spin.UP) else (if (isRight) Spin.LEFT else Spin.RIGHT)
    }

    private val Spin.opposite
        get() = when (this) {
            Spin.LEFT -> Spin.RIGHT
            Spin.RIGHT -> Spin.LEFT
            Spin.UP -> Spin.BOTTOM
            Spin.BOTTOM -> Spin.UP
        }

    /** Where the text of the box starts: in the middle of one of its sides, on the grid. */
    private fun TextBox.textPoint(): Point {
        val inside = Box(
            box.box.left + box.margins.left,
            box.box.top + box.margins.top,
            box.box.right - box.margins.right,
            box.box.bottom - box.margins.bottom,
        )
        val p = when (labelSpin(box.content)) {
            Spin.LEFT -> Point(inside.right, inside.center.y)
            Spin.RIGHT -> Point(inside.left, inside.center.y)
            Spin.UP -> Point(inside.center.x, inside.bottom)
            Spin.BOTTOM -> Point(inside.center.x, inside.top)
        }
        return grid.nearest(p)
    }

    private fun netName(text: String): String {
        val lines = text.map { if (it in "\n\r\t") '_' else it }.joinToString("")
        val name = if (BusGroup.parse(text) == null) lines.replace(' ', '_') else lines
        return escaped(name, EscapeFor.NET_NAME).ifEmpty { EMPTY }
    }

    private companion object {
        const val EMPTY = "<empty>"

        /** The margins of a new box, by the height of its text, and the part of them by which it is longer than the text. */
        const val MARGIN = 0.75
        const val SLACK = 20

        val FLAGS = setOf(LabelShape.INPUT, LabelShape.OUTPUT, LabelShape.BIDIRECTIONAL, LabelShape.TRI_STATE, LabelShape.PASSIVE)
    }
}
