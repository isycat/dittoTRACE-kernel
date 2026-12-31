package dittotrace.board.fabrication.step

import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.fabrication.StartPoint

/**
 * What a STEP file of a board has in it, beside the body of the board. Where neither copper nor mask is shown, the body is as thick as
 * the board with both.
 */
data class StepOptions(
    val start: StartPoint = StartPoint.SHEET,
    val hasParts: Boolean = true,
    /** Whether parts that are not fitted are shown too. */
    val hasUnfitted: Boolean = true,
    /** Whether parts are shown that are said to be neither for the surface nor for holes. */
    val hasUnspecified: Boolean = true,
    /** Whether the holes of vias are cut into the body, which makes the file much larger. */
    val hasViaHoles: Boolean = false,
    val copper: Copper = Copper.NONE,
    val hasPrint: Boolean = false,
    val hasMask: Boolean = false,
) {
    /** The copper that is shown. Most of it makes a file much larger. */
    data class Copper(
        val tracks: Boolean = false,
        val pads: Boolean = false,
        val zones: Boolean = false,
        /** Whether that on the layers within the board is shown too. */
        val inner: Boolean = false,
    ) {
        val isShown: Boolean get() = tracks || pads || zones

        companion object {
            val NONE: Copper = Copper()
            val ALL: Copper = Copper(tracks = true, pads = true, zones = true, inner = true)
        }
    }
}

/** Finds the files that models of parts are in. */
fun interface ModelSource {
    /** The file at [path], which is as the footprint has it, with variables such as `${'$'}{KICAD10_3DMODEL_DIR}`. Null where there is none. */
    fun read(path: String): ByteArray?

    companion object {
        /** Has no files. Models that are kept in the board itself are found all the same. */
        val NONE: ModelSource = ModelSource { null }
    }
}

/** Something that a STEP file could not show as it should, for the part [reference] and the model at [path] where it is about one. */
data class StepProblem(val kind: Kind, val reference: String = "", val path: String = "") {
    enum class Kind {
        /** The board has no whole outline, so that a rectangle around all that is on it stands for it. */
        NO_OUTLINE,

        /** The layers of the board have no thickness, so that the usual one stands for it. */
        NO_THICKNESS,

        /** A slot, or a hole that opens into another or into the edge, is widened from one side, which is not shown. */
        PLAIN_HOLE,

        MODEL_MISSING,

        /** The file is there, but it is damaged or in a format that is not known. */
        MODEL_UNREADABLE,

        /** The model is only there in a format without solid bodies. */
        MODEL_NOT_SOLID,

        /** The model is made larger by one axis than by another, which is only possible for models without solid bodies. */
        MODEL_STRETCHED,
    }
}

/** A STEP file of a board, and what could not be shown in it. */
class BoardStep(val file: ExportedFile, val problems: List<StepProblem>)
