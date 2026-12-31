package dittotrace.board.rules

import dittotrace.board.Board
import dittotrace.board.Via
import dittotrace.model.Layer
import dittotrace.model.copperStack
import kotlin.math.floor
import kotlin.math.sqrt

/** The microvias of a board that stand on each other. */
class MicroviaStacks private constructor(
    /** Each stack from its top via down, as handles. One that comes down on another ends before it. */
    val stacks: List<List<Int>>,
) {
    private val members = stacks.flatten().toSet()

    /** Whether the via with this handle is in a stack. */
    operator fun contains(handle: Int): Boolean = handle in members

    private class Piece(val handle: Int, val via: Via, top: Int, bottom: Int) {
        val upper = minOf(top, bottom)
        val lower = maxOf(top, bottom)
    }

    private data class Cell(val layer: Int, val x: Int, val y: Int)

    companion object {
        fun of(board: Board): MicroviaStacks {
            val order = HashMap<Layer, Int>()
            board.layers.enabled.copperStack().forEach { layer -> order[layer] = order.size }
            val pieces = ArrayList<Piece>()
            board.items.forEach { handle, item ->
                if (item !is Via || item.kind != Via.Kind.MICRO || item.first == item.last) return@forEach
                val top = order[item.first] ?: return@forEach
                val bottom = order[item.last] ?: return@forEach
                pieces += Piece(handle, item, top, bottom)
            }
            return MicroviaStacks(stacks(pieces))
        }

        private fun stacks(pieces: List<Piece>): List<List<Int>> {
            val size = maxOf(1, pieces.maxOfOrNull { it.via.drill } ?: 1)
            fun cell(coordinate: Int) = floor(coordinate.toDouble() / size).toInt()
            val cells = pieces.groupBy { Cell(it.upper, cell(it.via.at.x), cell(it.via.at.y)) }
            val below = pieces.associateWith { piece ->
                NEARBY.firstNotNullOfOrNull { (dx, dy) ->
                    cells[Cell(piece.lower, cell(piece.via.at.x) + dx, cell(piece.via.at.y) + dy)]?.find {
                        it !== piece && meets(it, piece)
                    }
                }
            }
            val carried = below.values.toSet()
            val taken = HashSet<Piece>()
            return pieces.filter { it !in carried }.mapNotNull { top ->
                val stack = generateSequence(top) { below[it] }.takeWhile(taken::add).toList()
                val landsOnAnother = below[stack.last()] != null
                stack.map { it.handle }.takeIf { it.size > 1 || landsOnAnother }
            }
        }

        private fun meets(a: Piece, b: Piece): Boolean =
            sqrt((a.via.at - b.via.at).squaredLength.toDouble()) <= (a.via.drill + b.via.drill) / 2.0

        private val NEARBY = (-1..1).flatMap { dx -> (-1..1).map { dy -> dx to dy } }
    }
}
