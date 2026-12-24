package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals

class RectangleCornerTest {
    @Test
    fun shapeRectCornerRadius() {
        val rectangle = Rectangle(Point(0, 0), Point(10, 10), 2)
        assertEquals(2, rectangle.cornerRadius)
        assertEquals(2, rectangle.moved(Point(5, 5)).cornerRadius)
        assertEquals(0, Rectangle(Point(0, 0), Point(10, 10)).cornerRadius)
    }
}
