package dittotrace.board.fabrication.step

import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.Vector
import dittotrace.files.unpacked
import dittotrace.model.EmbeddedFiles
import dittotrace.packing.Gzip
import dittotrace.packing.PackingError
import dittotrace.packing.Zip
import dittotrace.step.StepAssembly
import dittotrace.step.StepError
import dittotrace.step.StepFile
import kotlin.math.abs

/** The models that parts of [assembly] are shown by. Each is read once for each size it is wanted in. */
internal class ModelShelf(private val assembly: StepAssembly, private val board: EmbeddedFiles, private val source: ModelSource) {
    /** What became of a model: the part, or why there is none. */
    class Found(val part: StepAssembly.Part?, val problem: StepProblem.Kind?)

    private class Key(val files: EmbeddedFiles?, val path: String, val scale: Double) {
        override fun equals(other: Any?): Boolean = other is Key && files === other.files && path == other.path && scale == other.scale

        override fun hashCode(): Int = path.hashCode()
    }

    private val found = HashMap<Key, Found>()

    fun find(model: FileModel, footprint: Footprint): Found {
        // The size of a drawn model says nothing of that of the solid one beside it.
        val scale = if (isDrawn(model.path)) Vector(1.0, 1.0, 1.0) else model.place.scale
        if (!scale.isEven()) return Found(null, StepProblem.Kind.MODEL_STRETCHED)
        val own = footprint.embedded.takeIf { isEmbedded(model.path) && it.files.isNotEmpty() }
        return found.getOrPut(Key(own, model.path, scale.x)) { load(model.path, own, scale.x) }
    }

    private fun load(path: String, own: EmbeddedFiles?, scale: Double): Found {
        val name = path.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        val isDrawn = isDrawn(path)
        val file = read(path, own)
        val part = if (isDrawn) {
            val base = path.substringBeforeLast('.')
            SOLID.firstNotNullOfOrNull { ending -> read("$base.$ending", own)?.let { part(name, it, scale) } }
        } else {
            file?.let { part(name, it, scale) }
        }
        val problem = when {
            part != null -> null
            file == null -> StepProblem.Kind.MODEL_MISSING
            isDrawn -> StepProblem.Kind.MODEL_NOT_SOLID
            else -> StepProblem.Kind.MODEL_UNREADABLE
        }
        return Found(part, problem)
    }

    private fun isDrawn(path: String) = path.substringAfterLast('.').lowercase() in DRAWN

    /** Whether all axes are scaled alike, but for how the numbers were rounded in the file. */
    private fun Vector.isEven() = x > 0 && abs(y - x) <= x * ROUNDING && abs(z - x) <= x * ROUNDING

    private fun isEmbedded(path: String) = path.startsWith(EMBEDDED)

    private fun read(path: String, own: EmbeddedFiles?): ByteArray? {
        if (!isEmbedded(path)) return source.read(path)
        val name = path.removePrefix(EMBEDDED)
        return (own?.files?.get(name) ?: board.files[name])?.unpacked()
    }

    private fun part(name: String, file: ByteArray, scale: Double): StepAssembly.Part? = try {
        val content = when {
            Gzip.isGzip(file) -> Gzip.unpack(file)
            Zip.isZip(file) -> Zip.read(file).firstOrNull()?.bytes ?: ByteArray(0)
            else -> file
        }
        assembly.part(name, StepFile.read(content), scale)
    } catch (_: PackingError) {
        null
    } catch (_: StepError) {
        null
    }

    private companion object {
        const val EMBEDDED = "kicad-embed://"
        const val ROUNDING = 1e-4

        /** The formats that have no solid bodies. */
        val DRAWN = setOf("wrl", "wrz")

        /** The endings of files with solid bodies, those that are preferred first. */
        val SOLID = listOf(
            "stp", "step", "STP", "STEP", "Stp", "Step", "stpz", "stpZ", "STPZ", "step.gz", "stp.gz", "STEP.GZ", "STP.GZ",
        )
    }
}
