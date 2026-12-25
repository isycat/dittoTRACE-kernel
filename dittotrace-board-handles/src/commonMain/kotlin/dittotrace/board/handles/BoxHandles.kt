package dittotrace.board.handles

import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardTextBox
import dittotrace.board.moved
import dittotrace.board.view.TextBoxForm
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.handles.BoxHandles
import dittotrace.handles.ItemHandles
import dittotrace.handles.TurnedBox
import dittotrace.handles.handles
import dittotrace.handles.within

/** The handles of the frame, which keeps room for the text as [form] has it. None for a frame that is not a rectangle. */
internal fun BoardTextBox.boxHandles(form: TextBoxForm?): ItemHandles<BoardItem>? {
    val outline = outline as? Figure.Rectangle ?: return null
    val least = form?.leastSize?.let { Point(0, maxOf(it.x, it.y)) } ?: Point.ZERO
    return BoxHandles(TurnedBox(outline.box, LEAST_SIDE, content.format.angle.normalized()), least) { frame ->
        copy(outline = outline.within(frame.box), drawn = null)
    }
}

internal fun Barcode.boxHandles(): ItemHandles<BoardItem> {
    val half = Point(size.x / 2, size.y / 2)
    val box = Box(at.x - half.x, at.y - half.y, at.x - half.x + size.x, at.y - half.y + size.y)
    val isSquare = kind == Barcode.Kind.QR || kind == Barcode.Kind.MICRO_QR
    return BoxHandles(TurnedBox(box, LEAST_SIDE, angle), isSquare = isSquare) { frame ->
        if (frame.box.width == box.width && frame.box.height == box.height) {
            moved(frame.box.center - box.center)
        } else {
            copy(at = frame.center, size = Point(frame.box.width.toInt(), frame.box.height.toInt()))
        }
    }
}
