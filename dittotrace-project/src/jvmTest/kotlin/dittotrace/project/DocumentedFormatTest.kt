package dittotrace.project

import dittotrace.board.format.BoardFiles
import dittotrace.drawing.format.FileHead
import dittotrace.schematic.format.SheetShelves
import dittotrace.settings.format.BoardSettings
import dittotrace.settings.format.SettingTable
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineForm
import java.io.File
import java.lang.reflect.Modifier
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Holds docs/file-format.md against the forms that the reader and the writer go by, so that no word of them is left out there. */
class DocumentedFormatTest {
    /** What stands as code in the documentation, whole and word by word. */
    private val code: Set<String> = File("../docs/file-format.md").readText().split("```").flatMapIndexed { i, part ->
        if (i % 2 == 1) listOf(part) else part.split('`').filterIndexed { k, _ -> k % 2 == 1 }
    }.flatMapTo(HashSet()) { words(it) + it }

    /** The forms of lines and the tables of settings that static fields of the modules hold. */
    private val held: List<Any> = MODULES.flatMap { module ->
        val jar = JarFile(File(module.protectionDomain.codeSource.location.toURI()))
        val names = jar.use { file -> file.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.toList() }
        names.flatMap { name ->
            val type = Class.forName(name.removeSuffix(".class").replace('/', '.'))
            type.declaredFields.filter { Modifier.isStatic(it.modifiers) }.flatMap { field ->
                field.trySetAccessible()
                forms(field.get(null))
            }
        }
    }.distinct()

    private fun forms(value: Any?): List<Any> = when (value) {
        is Map<*, *> -> value.values.flatMap(::forms)
        is Collection<*> -> value.flatMap(::forms)
        is LineForm, is SettingTable -> listOf(value)
        else -> emptyList()
    }

    private fun words(text: String): List<String> = text.split(' ', '\n', '|', '\\', '[', ']', ':', ',').filter { it.isNotEmpty() }

    /** The words of the settings in this table. */
    private fun SettingTable.words(): List<String> = (SettingTable::class.java.field("all", this) as List<*>).map { setting ->
        checkNotNull(setting).let { it.javaClass.field("word", it) as String }
    }

    private fun Class<*>.field(name: String, of: Any): Any? = getDeclaredField(name).also { it.trySetAccessible() }.get(of)

    @Test
    fun everyWordOfALineIsWrittenUp() {
        val forms = held.filterIsInstance<LineForm>()
        assertTrue(forms.size > LEAST, "${forms.size}")
        val missing = forms.flatMap { form -> words(form.usage).filter { it !in code }.map { "$it in ${form.usage}" } }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun everySettingIsWrittenUp() {
        val tables = held.filterIsInstance<SettingTable>()
        assertTrue(tables.isNotEmpty())
        assertEquals(emptyList(), tables.flatMap { it.words() }.filter { it !in code })
    }

    @Test
    fun everyLayerIsWrittenUp() {
        assertEquals(
            emptyList(),
            LayerWords.all.filter { layer ->
                layer.none { it.isDigit() } && layer !in code &&
                    !layer.startsWith("back-")
            },
        )
    }

    private companion object {
        val MODULES = listOf(FileHead::class.java, BoardFiles::class.java, SheetShelves::class.java, BoardSettings::class.java)

        /** Fewer forms than there are, and more than there would be if one of the modules was not looked at. */
        const val LEAST = 70
    }
}
