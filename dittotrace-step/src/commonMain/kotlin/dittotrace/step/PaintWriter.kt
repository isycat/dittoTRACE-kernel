package dittotrace.step

/** Writes the colours of solids and surfaces. */
internal class PaintWriter(private val writer: StepWriter) {
    private val styles = HashMap<Paint, Int>()

    /** Gives each of [items] its paint, all in one [space]. */
    fun write(items: List<Pair<Int, Paint>>, space: Int) {
        val styled = items.map { (item, paint) -> writer.add("STYLED_ITEM('color',(#${style(paint)}),#$item)") }
        writer.add("MECHANICAL_DESIGN_GEOMETRIC_PRESENTATION_REPRESENTATION('',${list(styled)},#$space)")
    }

    private fun style(paint: Paint): Int = styles.getOrPut(paint) {
        val parts = listOf(paint.red, paint.green, paint.blue).joinToString(",") { number(it, PLACES) }
        val color = writer.add("COLOUR_RGB('',$parts)")
        val fill = writer.add("FILL_AREA_STYLE('',(#${writer.add("FILL_AREA_STYLE_COLOUR('',#$color)")}))")
        val looks = arrayListOf(writer.add("SURFACE_STYLE_FILL_AREA(#$fill)"))
        if (paint.alpha < 1) {
            val transparent = writer.add("SURFACE_STYLE_TRANSPARENT(${number(1 - paint.alpha, PLACES)})")
            looks += writer.add("SURFACE_STYLE_RENDERING_WITH_PROPERTIES(.NORMAL_SHADING.,#$color,(#$transparent))")
        }
        val side = writer.add("SURFACE_SIDE_STYLE('',${list(looks)})")
        writer.add("PRESENTATION_STYLE_ASSIGNMENT((#${writer.add("SURFACE_STYLE_USAGE(.BOTH.,#$side)")}))")
    }

    private companion object {
        const val PLACES = 6
    }
}
