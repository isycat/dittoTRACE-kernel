package dittotrace.outlinefont

import dittotrace.geometry.RealPoint

private const val STACK = 513
private const val DEEPEST = 10
private const val MOST_STEPS = 1_000_000
private const val FIXED_ONE = 65536.0
private const val HINTS_PER_BYTE = 8

// The commands, by the byte that stands for each.
private const val HINTS_ACROSS = 1
private const val HINTS_UP = 3
private const val MOVE_UP = 4
private const val LINES = 5
private const val LINES_FROM_LEVEL = 6
private const val LINES_FROM_UPRIGHT = 7
private const val CURVES = 8
private const val CALL = 10
private const val RETURN = 11
private const val TWO_BYTES = 12
private const val END = 14
private const val MORE_HINTS_ACROSS = 18
private const val HINT_MASK = 19
private const val COUNTER_MASK = 20
private const val MOVE = 21
private const val MOVE_ACROSS = 22
private const val MORE_HINTS_UP = 23
private const val CURVES_AND_LINE = 24
private const val LINES_AND_CURVE = 25
private const val UPRIGHT_CURVES = 26
private const val LEVEL_CURVES = 27
private const val CALL_SHARED = 29
private const val CURVES_FROM_UPRIGHT = 30
private const val CURVES_FROM_LEVEL = 31

// The second byte of the commands of two bytes that draw.
private const val LEVEL_FLEX = 34
private const val FLEX = 35
private const val LEVEL_FLEX_BY_HEIGHT = 36
private const val FLEX_BY_LONGER = 37

private const val LINE_ARGUMENTS = 2
private const val STRAIGHT_CURVE_ARGUMENTS = 4
private const val CURVE_ARGUMENTS = 6

/** How a program of a glyph ended. */
internal enum class Ended { NOT_YET, YES, WRONG }

/** Runs the small programs that draw the glyphs of a Compact Font Format font, with the parts that they call. */
internal class CompactProgram(private val pen: GlyphPen, private val local: CompactIndex, private val shared: CompactIndex) {
    private val arguments = Arguments()
    private var x = 0.0
    private var y = 0.0
    private var hints = 0
    private var hasWidth = false
    private var steps = 0

    fun run(code: FontTable, depth: Int = 0): Ended {
        if (depth > DEEPEST) return Ended.WRONG
        var at = 0
        var ended = Ended.NOT_YET
        while (ended == Ended.NOT_YET && at < code.size) {
            val first = code.u8(at++)
            if (++steps > MOST_STEPS) return Ended.WRONG
            if (first == RETURN) return Ended.NOT_YET
            when {
                first >= LEAST_NUMBER || first == SHORT_NUMBER -> if (arguments.isFull) {
                    ended = Ended.WRONG
                } else {
                    at +=
                        push(code, first, at)
                }
                first == HINT_MASK || first == COUNTER_MASK -> {
                    addHints()
                    at += (hints + HINTS_PER_BYTE - 1) / HINTS_PER_BYTE
                }
                first == TWO_BYTES -> if (!flex(code.u8(at++))) ended = Ended.WRONG
                else -> ended = command(first, depth)
            }
        }
        return if (ended == Ended.NOT_YET) Ended.YES else ended
    }

    private fun command(command: Int, depth: Int): Ended = when (command) {
        HINTS_ACROSS, HINTS_UP, MORE_HINTS_ACROSS, MORE_HINTS_UP -> {
            addHints()
            Ended.NOT_YET
        }
        CALL -> call(local, depth)
        CALL_SHARED -> call(shared, depth)
        END -> Ended.YES
        else -> if (move(command) || lines(command) || curves(command)) Ended.NOT_YET else Ended.WRONG
    }

    private fun call(parts: CompactIndex, depth: Int): Ended =
        if (arguments.size == 0) Ended.WRONG else run(parts[arguments.removeLast().toInt() + parts.bias], depth + 1)

    /** Reads the number that starts with the byte [first], and returns how many bytes more it takes. */
    private fun push(code: FontTable, first: Int, at: Int): Int {
        if (first == LONG_FRACTION) {
            arguments.add(code.i32(at) / FIXED_ONE)
            return Int.SIZE_BYTES
        }
        arguments.add(wholeNumber(code, first, at).toDouble())
        return lengthAfter(first)
    }

    private fun addHints() {
        hints += arguments.size / 2
        hasWidth = true
        arguments.clear()
    }

    private fun moveBy(byX: Double, byY: Double) {
        x += byX
        y += byY
        pen.moveTo(x, y)
    }

    private fun lineBy(byX: Double, byY: Double) {
        x += byX
        y += byY
        pen.lineTo(x, y)
    }

    private fun curveBy(toFirst: RealPoint, toSecond: RealPoint, toEnd: RealPoint) {
        val first = RealPoint(x + toFirst.x, y + toFirst.y)
        val second = first + toSecond
        val end = second + toEnd
        x = end.x
        y = end.y
        pen.curveTo(first, second, end)
    }

    private fun curve() = curveBy(arguments.nextPoint(), arguments.nextPoint(), arguments.nextPoint())

    /** The first number of a glyph's first command may be its width, which is known from elsewhere. */
    private fun skipWidth(expected: Int) {
        if (!hasWidth) arguments.skipTo(expected)
        hasWidth = true
    }

    private fun move(command: Int): Boolean {
        if (command != MOVE && command != MOVE_ACROSS && command != MOVE_UP) return false
        skipWidth(if (command == MOVE) 2 else 1)
        moveBy(if (command == MOVE_UP) 0.0 else arguments.next(), if (command == MOVE_ACROSS) 0.0 else arguments.next())
        arguments.clear()
        return true
    }

    private fun lines(command: Int): Boolean {
        when (command) {
            LINES -> while (arguments.left >= LINE_ARGUMENTS) line()
            LINES_FROM_LEVEL, LINES_FROM_UPRIGHT -> {
                var isLevel = command == LINES_FROM_LEVEL
                while (arguments.left > 0) {
                    if (isLevel) lineBy(arguments.next(), 0.0) else lineBy(0.0, arguments.next())
                    isLevel = !isLevel
                }
            }
            LINES_AND_CURVE -> {
                while (arguments.left >= CURVE_ARGUMENTS + LINE_ARGUMENTS) line()
                if (arguments.left >= CURVE_ARGUMENTS) curve()
            }
            else -> return false
        }
        arguments.clear()
        return true
    }

    private fun line() = lineBy(arguments.next(), arguments.next())

    private fun curves(command: Int): Boolean {
        when (command) {
            CURVES, CURVES_AND_LINE -> {
                while (arguments.left >= CURVE_ARGUMENTS) curve()
                if (command == CURVES_AND_LINE && arguments.left >= LINE_ARGUMENTS) line()
            }
            UPRIGHT_CURVES, LEVEL_CURVES -> straightCurves(isLevel = command == LEVEL_CURVES)
            CURVES_FROM_UPRIGHT, CURVES_FROM_LEVEL -> turningCurves(isLevelFirst = command == CURVES_FROM_LEVEL)
            else -> return false
        }
        arguments.clear()
        return true
    }

    /** Curves that start and end in one direction, but for the start of the first where there is one number more. */
    private fun straightCurves(isLevel: Boolean) = with(arguments) {
        var side = if (left % STRAIGHT_CURVE_ARGUMENTS != 0) next() else 0.0
        while (left >= STRAIGHT_CURVE_ARGUMENTS) {
            val start = if (isLevel) RealPoint(next(), side) else RealPoint(side, next())
            curveBy(start, nextPoint(), if (isLevel) RealPoint(next(), 0.0) else RealPoint(0.0, next()))
            side = 0.0
        }
    }

    /** Curves that start in one direction and end in the other, in turn. */
    private fun turningCurves(isLevelFirst: Boolean) = with(arguments) {
        var isLevel = isLevelFirst
        while (left >= STRAIGHT_CURVE_ARGUMENTS) {
            val start = next()
            val middle = nextPoint()
            val end = next()
            val last = if (left == 1) next() else 0.0
            if (isLevel) {
                curveBy(RealPoint(start, 0.0), middle, RealPoint(last, end))
            } else {
                curveBy(RealPoint(0.0, start), middle, RealPoint(end, last))
            }
            isLevel = !isLevel
        }
    }

    /** Two curves that are nearly a line. */
    private fun flex(command: Int): Boolean {
        with(arguments) {
            val startX = x
            val startY = y
            when (command) {
                LEVEL_FLEX -> {
                    val height = this[2]
                    curveBy(RealPoint(next(), 0.0), nextPoint(), RealPoint(next(), 0.0))
                    curveBy(RealPoint(next(), 0.0), RealPoint(next(), -height), RealPoint(next(), 0.0))
                }
                FLEX -> repeat(2) { curve() }
                LEVEL_FLEX_BY_HEIGHT -> {
                    curveBy(nextPoint(), nextPoint(), RealPoint(next(), 0.0))
                    val flat = next()
                    val second = nextPoint()
                    curveBy(RealPoint(flat, 0.0), second, RealPoint(next(), startY - y - second.y))
                }
                FLEX_BY_LONGER -> {
                    curve()
                    val first = nextPoint()
                    val second = nextPoint()
                    val byX = x - startX + first.x + second.x
                    val byY = y - startY + first.y + second.y
                    curveBy(first, second, if (byX * byX > byY * byY) RealPoint(next(), -byY) else RealPoint(-byX, next()))
                }
                else -> return false
            }
            clear()
        }
        return true
    }
}

/** The numbers before a command, which takes them from the first on. */
private class Arguments {
    private val values = DoubleArray(STACK)
    private var taken = 0
    var size = 0
        private set

    val isFull: Boolean get() = size == STACK
    val left: Int get() = size - taken

    operator fun get(index: Int): Double = values[index]

    fun add(value: Double) {
        values[size++] = value
    }

    fun next(): Double = values[taken++]

    fun nextPoint(): RealPoint = RealPoint(next(), next())

    fun removeLast(): Double = values[--size]

    /** Passes over the numbers before the last [count]. */
    fun skipTo(count: Int) {
        taken = maxOf(0, size - count)
    }

    fun clear() {
        size = 0
        taken = 0
    }
}
