package dittotrace.drawing.format

import dittotrace.geometry.Arc
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

const val OUTLINE = "outline"

/** Writes the corners of [line], one in each row of the file. An arc is its start, its middle after a `~`, and its end. */
fun YamlWriter.outline(key: String, line: Polyline) = section(key) { corners(line) }

private fun YamlWriter.corners(line: Polyline) {
    var i = 0
    while (i < line.size) {
        val index = line.arcIndex(i)
        if (index < 0) {
            lineItem { point(line[i]) }
        } else {
            val arc = line.arcs[index]
            lineItem { point(arc.start).point(arc.mid, "~").point(arc.end) }
            while (i + 1 < line.size && line.arcIndex(i + 1) == index) i++
        }
        i++
    }
}

/** Writes the outline of [area] and what is cut out of it. */
fun YamlWriter.outlines(area: Polygon) {
    val lines = area.contours.filter { it.size > 0 }
    if (lines.isEmpty()) return
    outline(OUTLINE, lines[0])
    list("holes", lines.drop(1)) { hole -> item { outline(OUTLINE, hole) } }
}

/** Reads the corners of a line, which goes back to its start where it [isClosed]. */
fun YamlNode.outline(isClosed: Boolean = true): Polyline {
    val outline = Polyline(closed = isClosed)
    var endsInArc = false
    items { node ->
        val line = node.line()
        val at = line.point()
        if (line.isAtEnd) {
            outline.add(at)
            endsInArc = false
        } else {
            if (!line.skipMark('~')) line.fail("The middle of an arc should be here, as ~10,20")
            outline.add(Arc(at, line.point(), line.point(), 0))
            line.finish()
            endsInArc = true
        }
    }
    if (isClosed && endsInArc) {
        // Joins the end of the arc to the first corner where they are one point.
        outline.isClosed = false
        outline.isClosed = true
    }
    return outline
}

/** Reads the outlines of what is cut out of an area. */
fun YamlNode.holes(): List<Polyline> = list { hole ->
    var outline: Polyline? = null
    hole.entries { key, node -> if (key == OUTLINE) outline = node.outline() else node.unknown(key) }
    outline ?: hole.fail("There should be an outline here")
}
