package dittotrace.pdf

import dittotrace.drawing.Color
import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.Figure
import dittotrace.drawing.FrameItem
import dittotrace.drawing.FramePage
import dittotrace.drawing.FramePart
import dittotrace.drawing.Graphic
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.Stroke
import dittotrace.drawing.partsOn
import dittotrace.drawing.pictureSize
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.maths.rounded
import dittotrace.model.Bytes

/**
 * Draws [sheet] around the page in [color], where [shown] fills in the variables of its texts. Texts that have a colour of their
 * own keep it unless [isPlain].
 */
fun PdfPen.draw(sheet: DrawingSheet, frame: FramePage, color: Color, isPlain: Boolean = false, shown: (String) -> String) {
    for ((item, shape) in sheet.partsOn(frame, shown)) {
        when (shape) {
            is FramePart.Shape.Line -> draw(Graphic(Figure.Segment(shape.from, shape.to), Stroke(shape.width)), color, null)
            is FramePart.Shape.Rectangle -> draw(Graphic(Figure.Rectangle(shape.from, shape.to), Stroke(shape.width)), color, null)
            is FramePart.Shape.Polygons -> for (corners in shape.outlines) {
                draw(Graphic(Figure.Polygon(Polyline(PointList.of(corners), closed = true)), Stroke(shape.width)), color, color)
            }
            is FramePart.Shape.Picture -> {
                val picture = item as FrameItem.Picture
                drawPicture(picture.content, shape.at, pictureSize(picture, frame.unitsPerMillimetre), color)
            }
            is FramePart.Shape.Text -> {
                val own = shape.format.color
                draw(shape.text, shape.at, shape.format, if (isPlain || own.isUnspecified) color else own)
            }
        }
    }
}

private fun pictureSize(picture: FrameItem.Picture, unitsPerMillimetre: Double): Point {
    val pixels = pictureSize(picture.content.array) ?: return Point.ZERO
    val scale = picture.scale * MILLIMETRES_PER_INCH * unitsPerMillimetre / PictureDensity.of(picture.content.array).perInch
    return Point((pixels.x * scale).rounded(), (pixels.y * scale).rounded())
}

/** Draws the picture in [content], or an empty frame in [color] where it is of a kind that no PDF shows. */
fun PdfPen.drawPicture(content: Bytes, center: Point, size: Point, color: Color) {
    if (size.x <= 0 || size.y <= 0 || page.draw(content, center, size)) return
    val corner = Point(size.x / 2, size.y / 2)
    draw(Graphic(Figure.Rectangle(center - corner, center + corner), Stroke(0)), color, null)
}

private const val MILLIMETRES_PER_INCH = 25.4
