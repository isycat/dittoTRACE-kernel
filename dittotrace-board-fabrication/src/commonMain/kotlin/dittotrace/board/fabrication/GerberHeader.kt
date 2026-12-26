package dittotrace.board.fabrication

import dittotrace.board.Board
import dittotrace.board.rules.BoardFacts
import dittotrace.gerber.gerberField
import dittotrace.model.Layer

/** What Gerber files and their job file say of the project they are for. */
internal class ProjectId(facts: BoardFacts) {
    val name: String = facts.view.texts.project.name
    val revision: String = facts.view.texts.filled(facts.board.titleBlock.revision)
    val guid: String = guidOf(facts.view.texts.project.file.replace('\\', '/').substringAfterLast('/'))

    private companion object {
        const val LETTERS = 16
        const val BYTE = 0xFF
        const val HALF_BYTE = 0x0F
        const val HALF_BYTE_BITS = 4
        const val HEX = 16

        fun Int.hex(digits: Int) = toString(HEX).padStart(digits, '0')

        /** An id in the form of random ones that is made of a file name, so that all files of a board have the same. */
        fun guidOf(fileName: String): String {
            val letters = fileName.padEnd(LETTERS, 'X').map { it.code }
            var next = 0
            fun bytes(count: Int) = (1..count).joinToString("") { (letters[next++] and BYTE).hex(2) }
            val first = bytes(4)
            val second = bytes(2)
            // Half of this letter is in both groups.
            val high = (letters[next++] and BYTE).shl(HALF_BYTE_BITS)
            val version = high + (letters[next].shr(HALF_BYTE_BITS) and HALF_BYTE)
            val variant = (letters[next++] and HALF_BYTE).shl(BYTE_BITS) + (letters[next++] and BYTE)
            val digits = 3
            val rest = bytes(6)
            return "$first-$second-4${version.hex(digits)}-9${variant.hex(digits)}-$rest"
        }

        const val BYTE_BITS = 8
    }
}

/** The attributes at the head of all Gerber files of a board. */
internal fun headerAttributes(facts: BoardFacts, stamp: ExportStamp): List<String> {
    val project = ProjectId(facts)
    fun field(text: String) = text.replace(",", "_").replace("*", "\\u002A").replace("%", "\\u0025")
    return listOf(
        "TF.GenerationSoftware,${gerberField(stamp.vendor)},${gerberField(stamp.application)},${stamp.version}",
        "TF.CreationDate,${stamp.time}",
        "TF.ProjectId,${field(project.name)},${project.guid},${field(project.revision).ifEmpty { "rev?" }}",
        "TF.SameCoordinates,${sameCoordinates(facts.board)}",
    )
}

/** Files with the same text here fit over each other. */
private fun sameCoordinates(board: Board): String {
    val origin = board.setup.origin
    if (board.setup.plotting["useauxorigin"] != "yes" || origin.x == 0 || origin.y == 0) return "Original"
    fun hex(value: Int) = value.toUInt().toString(radix = 16)
    return "PX${hex(origin.x)}PY${hex(origin.y)}"
}

/** The remark that says what made a file, and when. */
internal fun ExportStamp.remark(): String = "Created by $vendor ($application $version) date ${time.take(DATE_AND_TIME).replace('T', ' ')}"

private const val DATE_AND_TIME = 19

/** What the file of [layer] is for, as its attributes name that. */
internal fun fileFunction(layer: Layer, copperLayers: Int): String = when (layer) {
    Layer.FRONT_COPPER -> "Copper,L1,Top"
    Layer.BACK_COPPER -> "Copper,L$copperLayers,Bot"
    Layer.FRONT_ADHESIVE -> "Glue,Top"
    Layer.BACK_ADHESIVE -> "Glue,Bot"
    Layer.FRONT_SILK -> "Legend,Top"
    Layer.BACK_SILK -> "Legend,Bot"
    Layer.FRONT_MASK -> "Soldermask,Top"
    Layer.BACK_MASK -> "Soldermask,Bot"
    Layer.FRONT_PASTE -> "Paste,Top"
    Layer.BACK_PASTE -> "Paste,Bot"
    Layer.EDGE_CUTS -> "Profile,NP"
    Layer.DRAWINGS -> "OtherDrawing,Comment"
    Layer.COMMENTS -> "Other,Comment"
    Layer.ECO_1 -> "Other,ECO1"
    Layer.ECO_2 -> "Other,ECO2"
    Layer.FRONT_FABRICATION -> "AssemblyDrawing,Top"
    Layer.BACK_FABRICATION -> "AssemblyDrawing,Bot"
    else -> if (layer.isCopper) "Copper,L${layer.copperOrdinal + 1},Inr" else "Other,User"
}

/** Whether what is drawn in the file of [layer] is there on the board or is left out of it; null where it is neither. */
internal fun polarity(layer: Layer): String? = when {
    layer.isSolderMask -> "Negative"
    layer.isCopper || layer in PRINTED -> "Positive"
    else -> null
}

private val PRINTED = setOf(
    Layer.FRONT_ADHESIVE,
    Layer.BACK_ADHESIVE,
    Layer.FRONT_SILK,
    Layer.BACK_SILK,
    Layer.FRONT_PASTE,
    Layer.BACK_PASTE,
)

/** The ending that files of [layer] had before attributes said what they are for. */
internal fun oldExtension(layer: Layer): String = when (layer) {
    Layer.FRONT_COPPER -> "gtl"
    Layer.BACK_COPPER -> "gbl"
    Layer.FRONT_ADHESIVE -> "gta"
    Layer.BACK_ADHESIVE -> "gba"
    Layer.FRONT_PASTE -> "gtp"
    Layer.BACK_PASTE -> "gbp"
    Layer.FRONT_SILK -> "gto"
    Layer.BACK_SILK -> "gbo"
    Layer.FRONT_MASK -> "gts"
    Layer.BACK_MASK -> "gbs"
    Layer.EDGE_CUTS -> "gm1"
    else -> if (layer.isCopper) "g${layer.copperOrdinal}" else "gbr"
}
