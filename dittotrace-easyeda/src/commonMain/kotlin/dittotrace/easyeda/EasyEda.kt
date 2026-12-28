package dittotrace.easyeda

import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.ModelPlace
import dittotrace.board.Vector
import dittotrace.files.Json
import dittotrace.parts.catalogue.SupplierCall
import dittotrace.schematic.LibrarySymbol
import dittotrace.step.Pose
import dittotrace.step.StepFile
import dittotrace.syntax.SyntaxError
import kotlin.random.Random

/**
 * The 3D model of a part. Its files never change, so that a host that has one never has to ask for it again. The middle of its box
 * stands over the point [at] of the footprint, and its lowest point as far over the board as that says, in millimetres. It is
 * turned by [rotation] as models of footprints are.
 */
data class EasyEdaModel(val id: String, val title: String, val at: Vector, val rotation: Vector) {
    /** The call for the model as a STEP file. */
    val step: SupplierCall get() = SupplierCall("$MODELS/qAxj6KHrDKw4blvCG8QJPs7Y/$id", emptyMap())

    /** How the model in [file] is put there. Files have their origins in all kinds of places. */
    fun placeOf(file: StepFile): ModelPlace {
        val (least, most) = file.box() ?: return ModelPlace(at, rotation = rotation)
        val middle = Pose.moved((least.x + most.x) / 2, (least.y + most.y) / 2, least.z)
        val off = (Pose.aboutZ(-rotation.z) * Pose.aboutY(-rotation.y) * Pose.aboutX(-rotation.x) * middle).at
        return ModelPlace(Vector(at.x - off.x, at.y - off.y, at.z - off.z), rotation = rotation)
    }

    private companion object {
        const val MODELS = "https://modules.easyeda.com"
    }
}

/**
 * What EasyEDA has for the part that LCSC sells as [number]. [notices] say in words what of it could not be taken over and what does
 * not go together.
 */
data class EasyEdaPart(
    val number: String,
    val symbol: LibrarySymbol?,
    val footprint: Footprint,
    val model: EasyEdaModel?,
    val notices: List<String> = emptyList(),
) {
    /** The footprint with its 3D model, the [file] that the host has put at [path]. */
    fun footprintWithModel(path: String, file: StepFile): Footprint =
        if (model == null) footprint else footprint.copy(models = listOf(FileModel(path, model.placeOf(file))))
}

sealed interface EasyEdaAnswer {
    data class Found(val part: EasyEdaPart) : EasyEdaAnswer

    /** EasyEDA has nothing for the part. */
    data object NotFound : EasyEdaAnswer

    /** There was no answer to the question, but this, as far as anything was [said]. */
    data class Refused(val said: String) : EasyEdaAnswer

    /** Whether the host keeps what this was read from, so as not to ask again. */
    val isKept: Boolean get() = this !is Refused
}

/**
 * Asks EasyEDA for the drawings of a part and reads its answers. It does so through the address that its own editor uses and that is
 * written up nowhere, so this may stop working. [EasyEdaAsker] says when to ask.
 */
object EasyEda {
    private const val PARTS = "https://easyeda.com/api/products"
    private const val NOT_FOUND = 404
    private val NUMBER = Regex("C[0-9]{1,12}")

    /** [text] as LCSC writes its numbers, as in `C25804`. Null where it is none. */
    fun numberIn(text: String): String? = text.trim().uppercase().takeIf(NUMBER::matches)

    /** The call for what there is for the part that LCSC sells as [number]. */
    fun part(number: String): SupplierCall {
        val asked = requireNotNull(numberIn(number)) { "$number is no number of LCSC." }
        return SupplierCall("$PARTS/$asked/components", mapOf("accept" to "application/json"))
    }

    /** Reads the answer to [part]. The symbol and the footprint are in the library that is called [library]. */
    fun read(text: String, library: String = "EasyEDA", random: Random = Random.Default): EasyEdaAnswer {
        val answer = try {
            Json.parse(text) as? Json.Object
        } catch (_: SyntaxError) {
            null
        } ?: return EasyEdaAnswer.Refused("")
        val result = answer["result"] as? Json.Object
        val isFine = answer.flag("success") != false
        if (!isFine && answer.whole("code") != NOT_FOUND) return EasyEdaAnswer.Refused(answer.said("message"))
        if (!isFine || result == null) return EasyEdaAnswer.NotFound
        return PartReader(result, library, random).read()?.let(EasyEdaAnswer::Found) ?: EasyEdaAnswer.NotFound
    }
}
