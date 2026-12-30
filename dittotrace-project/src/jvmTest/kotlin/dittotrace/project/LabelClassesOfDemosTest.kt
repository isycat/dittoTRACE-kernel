package dittotrace.project

import dittotrace.schematic.connectivity.Connectivity
import kotlin.test.Test
import kotlin.test.assertEquals

/** The classes that labels give to nets in KiCad's demo projects, beside those that KiCad saved. */
class LabelClassesOfDemosTest {
    /** What KiCad saved can also name nets that are gone since. Those that a board has are as here. */
    @Test
    fun netsOfBoardsAreInTheClassesThatKicadGives() {
        var count = 0
        for (file in DEMOS) {
            val project = importKicadProject(Folder(file.parentFile), file.name).project
            val saved = project.loadSchematic()?.settings?.netClasses?.labels ?: continue
            val board = project.head.boards.singleOrNull()?.let(project::readBoard) ?: continue
            val nets = board.nets.table.items.mapTo(HashSet()) { it.name }
            val found = checkNotNull(project.withLabelClasses(Connectivity(StillWorld)).loadSchematic()).settings.netClasses.labels
            assertEquals(saved.filterKeys(nets::contains), found.filterKeys(nets::contains), file.name)
            count += found.size
        }
        assertEquals(NETS, count)
    }

    private companion object {
        /** In the two of the projects that have such labels. */
        const val NETS = 328
    }
}
