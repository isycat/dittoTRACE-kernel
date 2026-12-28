package dittotrace.export

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Holds presets against the options themselves, so that none that is added later is left out of them. */
class EverySettingTest {
    /** What does not belong to a preset: it is of the board, of the person, or said once for all files. */
    private val left = setOf(
        "gerbers.layers",
        "gerbers.plot.start",
        "gerbers.plot.dashes",
        "drills.start",
        "testNetlist.start",
        "placement.start",
        "placement.corrections",
        "model.start",
    )

    private fun fields(value: Any) = value.javaClass.declaredFields.filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }

    /** The settings with one value within them changed, each by its path. */
    private fun changed(value: Any, path: String): List<Pair<String, Any>> = fields(value).flatMap { field ->
        field.isAccessible = true
        val own = if (path.isEmpty()) field.name else "$path.${field.name}"
        val old = field.get(value)
        val new = when {
            own in left -> emptyList()
            old is Boolean -> listOf(own to !old)
            old is Int -> listOf(own to if (old == 5) 6 else 5)
            old is String -> listOf(own to old + "x")
            old is List<*> -> listOf(own to if (old.isEmpty()) sample(own) else old.drop(1))
            old is Set<*> -> listOf(own to old.drop(1).toSet())
            old is Enum<*> -> listOf(own to old.declaringJavaClass.enumConstants.first { it != old })
            old == null -> listOf(own to sample(own))
            else -> changed(old, own)
        }
        new.map { (at, inner) -> at to with(value, field.name, inner) }
    }

    private fun sample(path: String): Any = when (path) {
        "house" -> dittotrace.parts.AssemblyHouse.PCBWAY
        "gerbers.onAllLayers" -> listOf(dittotrace.model.Layer.EDGE_CUTS)
        "ipc.sections" -> setOf(dittotrace.board.fabrication.ipc.IpcSection.PROFILE)
        "parts.options.tellingColumn" -> "LCSC"
        "placement.numberFields" -> listOf("LCSC")
        "pdf.paper" -> dittotrace.drawing.Paper.Size.A3
        else -> error("Say what $path can be")
    }

    /** A copy of the data class [value] with another value in the field called [name]. */
    private fun with(value: Any, name: String, new: Any): Any {
        val fields = fields(value)
        val constructor = value.javaClass.declaredConstructors.first { it.parameterCount == fields.size }
        constructor.isAccessible = true
        val values = fields.map { field ->
            field.isAccessible = true
            if (field.name == name) new else field.get(value)
        }
        return constructor.newInstance(*values.toTypedArray())
    }

    @Test
    fun aPresetKeepsEverySetting() {
        val usual = ExportSettings()
        val all = changed(usual, "")
        assertTrue(all.size > 80, "Only ${all.size} settings were found")
        val lost = all.filter { (_, settings) ->
            ExportSettings.of((settings as ExportSettings).toJson()) != settings ||
                !settings.isChangedFrom(usual)
        }
        assertEquals(emptyList(), lost.map { it.first })
    }
}
