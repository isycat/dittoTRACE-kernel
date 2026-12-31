package dittotrace.project

import dittotrace.files.KicadFormat
import kotlin.test.Test
import kotlin.test.assertEquals

/** KiCad's demo projects as projects of KiCad 10. */
class DemosInKicad10Test {
    @Test
    fun demosStayTheSame() {
        for (file in DEMOS) {
            val name = file.nameWithoutExtension
            val exported = importKicadProject(Folder(file.parentFile), file.name).project.toKicad(KicadFormat.KICAD_10)
            assertEquals(if (name == "constraints") 1 else 0, exported.notCarried.size, "$name: ${exported.notCarried}")
            val returned = importKicadProject(MemoryDirectory(exported.files), "$name.kicad_pro")
            assertEquals(emptyList(), returned.notCarried + returned.others, name)
            val again = returned.project.toKicad(KicadFormat.KICAD_10)
            assertEquals(emptyList(), again.notCarried, name)
            assertSameFiles(exported.files, again.files)
        }
    }
}
