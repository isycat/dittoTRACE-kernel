package dittotrace.step

import dittotrace.geometry.RealPoint

/** A point in space, in millimetres. */
data class Place(val x: Double, val y: Double, val z: Double)

/** The entities of a file that is being written. */
internal class StepWriter {
    val out = ByteText()
    private var count = 0
    private val directions = HashMap<Place, Int>()

    /** Adds an entity as [text] and says its number. */
    fun add(text: String): Int {
        out.add("#${++count}=").add(text).add(";\n")
        return count
    }

    /** Adds all of [file], and says what each number became. Nothing is added where the file turns out to be broken. */
    fun add(file: StepFile): (Int) -> Int {
        val size = out.size
        val number = try {
            file.copyTo(out, count + 1)
        } catch (error: StepError) {
            out.cut(size)
            throw error
        }
        count += file.size
        return number
    }

    fun point(at: Place): Int = add("CARTESIAN_POINT('',(${number(at.x)},${number(at.y)},${number(at.z)}))")

    /** The number of a direction, which is only written once. */
    fun direction(way: Place): Int = directions.getOrPut(way) {
        add("DIRECTION('',(${listOf(way.x, way.y, way.z).joinToString(",") { number(it, DIRECTION_PLACES) }}))")
    }

    fun placement(at: Place, axis: Place, reference: Place): Int =
        add("AXIS2_PLACEMENT_3D('',#${point(at)},#${direction(axis)},#${direction(reference)})")

    private companion object {
        const val DIRECTION_PLACES = 15
    }
}

internal fun RealPoint.at(z: Double) = Place(x, y, z)

internal val UP = Place(0.0, 0.0, 1.0)
internal val DOWN = Place(0.0, 0.0, -1.0)
internal val RIGHT = Place(1.0, 0.0, 0.0)
