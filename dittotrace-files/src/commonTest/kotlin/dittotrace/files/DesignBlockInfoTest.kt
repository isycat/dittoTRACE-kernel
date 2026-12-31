package dittotrace.files

import dittotrace.syntax.SyntaxError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesignBlockInfoTest {
    @Test
    fun infoComesBackAsItWas() {
        val info = DesignBlockInfo("An \"amplifier\"", "audio gain", mapOf("Reviewed by" to "nobody", "Rev" to "2"))
        assertEquals(info, readDesignBlockInfo(writeDesignBlockInfo(info)))
        assertEquals(DesignBlockInfo(), readDesignBlockInfo("{}".encodeToByteArray()))
    }

    @Test
    fun brokenInfoIsRefused() {
        assertFailsWith<SyntaxError> { readDesignBlockInfo("{ \"description\":".encodeToByteArray()) }
    }

    @Test
    fun blocksAreFoldersOfTheirLibrary() {
        val files = DesignBlockFiles("/lib/audio.kicad_blocks", "Amp")
        assertEquals("/lib/audio.kicad_blocks/Amp.kicad_block/Amp.json", files.info)
        assertEquals("/lib/audio.kicad_blocks/Amp.kicad_block/Amp.kicad_sch", files.schematic)
        assertEquals("/lib/audio.kicad_blocks/Amp.kicad_block/Amp.kicad_pcb", files.board)
    }
}
