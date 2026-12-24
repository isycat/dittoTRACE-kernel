package dittotrace.board

import dittotrace.drawing.Color
import dittotrace.model.Layer
import dittotrace.model.Uuid

/** Three numbers for the axes of space. */
data class Vector(val x: Double, val y: Double, val z: Double) {
    companion object {
        val ZERO: Vector = Vector(0.0, 0.0, 0.0)
        val ONE: Vector = Vector(1.0, 1.0, 1.0)
    }
}

/** How a model is put on a footprint. */
data class ModelPlace(val offset: Vector = Vector.ZERO, val scale: Vector = Vector.ONE, val rotation: Vector = Vector.ZERO)

/** What a part looks like in space. */
sealed interface PartModel

/** The model in the file at [path]. */
data class FileModel(val path: String, val place: ModelPlace = ModelPlace(), val isShown: Boolean = true, val opacity: Double = 1.0) :
    PartModel

/** A body made by raising an outline of the footprint: that on [outline], or one found for it. */
data class ExtrudedModel(
    val id: Uuid,
    val height: Int,
    val gap: Int = 0,
    val outline: Outline = Outline.Automatic,
    val material: Material = Material.PLASTIC,
    val color: Color = Color.UNSPECIFIED,
    val place: ModelPlace = ModelPlace(),
    val isShown: Boolean = true,
) : PartModel {
    enum class Material { PLASTIC, MATTE, METAL, COPPER }

    sealed interface Outline {
        data object Automatic : Outline

        data object PadBox : Outline

        data class OnLayer(val layer: Layer) : Outline
    }
}
