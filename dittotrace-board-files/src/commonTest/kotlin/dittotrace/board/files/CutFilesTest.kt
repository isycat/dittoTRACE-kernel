package dittotrace.board.files

import dittotrace.syntax.SyntaxError
import dittotrace.testkit.kicadFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Files that end too soon, as after a failed copy. */
class CutFilesTest {
    /** Reads what is left of [file] when it is cut at some places, all of them just after a token. */
    private fun checkCuts(file: ByteArray, read: (ByteArray) -> Unit) {
        val places = (1 until file.size - 2).filter { file[it].toInt().toChar() in " \n" }.shuffled(Random(1)).take(CUTS)
        for (place in places) assertFailsWith<SyntaxError>("cut at $place") { read(file.copyOf(place)) }
    }

    @Test
    fun aBoardThatIsCutOffIsRefused() = checkCuts(kicadFile("qa/data/pcbnew/api_kitchen_sink.kicad_pcb")) { readBoard(it) }

    @Test
    fun aFootprintThatIsCutOffIsRefused() =
        checkCuts(kicadFile("qa/data/pcbnew/library_parity_zones.pretty/Abracon_PRO-OB-471.kicad_mod")) { readFootprint(it) }

    @Test
    fun soItIsInTheMiddleOfAListOfLayersOrMembers() {
        val lists = listOf("(footprint \"f\" (pad \"1\" smd rect (at 0 0) (size 1 1) (layers \"F.Cu\"", "(group \"g\" (members \"a\"")
        for (list in lists) assertFailsWith<SyntaxError> { readText(boardText("").dropLast(1) + list) }
    }

    private companion object {
        const val CUTS = 400
    }
}
