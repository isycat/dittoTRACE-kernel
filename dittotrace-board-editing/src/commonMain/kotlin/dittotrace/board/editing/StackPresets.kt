package dittotrace.board.editing

import dittotrace.board.DielectricModel
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.files.Json
import dittotrace.files.JsonForm
import dittotrace.files.JsonMembers
import dittotrace.files.NotOfForm
import dittotrace.files.Preset
import dittotrace.files.PresetKind

/** Presets for the stack of a board. Where those of the makers come from is in docs/manufacturer-parts.md. */
object StackPresets : PresetKind<StackSettings>() {
    override val title: String get() = "stack presets"

    /** What JLCPCB is called here, as it does not let programs that use its API carry its name. */
    private const val JLCPCB = "LCSC"

    override val shipped: List<Preset<StackSettings>> = listOf(
        preset("dittoTRACE", COPPER, listOf(core(1_510_000))),
        preset("dittoTRACE", COPPER, mirrored(prepreg(110_000), core(1_220_000))),
        preset(JLCPCB, 15_200, mirrored(prepreg(210_400, "7628", 4.4), core(1_065_000, 4.6))),
        preset(JLCPCB, 15_200, mirrored(prepreg(210_400, "7628", 4.4), core(400_000, 4.6), prepreg(202_800, "7628", 4.4))),
        preset("PCBWay", COPPER, mirrored(prepreg(185_500, "7628", 4.74), core(1_030_000, 4.6))),
        preset("PCBWay", COPPER, mirrored(prepreg(119_500, "2116", 4.45), core(430_000, 4.6), prepreg(175_000, "7628", 4.74))),
    )

    override fun write(settings: StackSettings): Json = SETTINGS.write(settings)

    override fun read(json: Json): StackSettings? = try {
        SETTINGS.read(json)
    } catch (_: NotOfForm) {
        null
    }

    /** All of the makers' stacks are 1.6 mm by name, and have [inner] thick copper between the outer layers. */
    private fun preset(maker: String, inner: Int, dielectrics: List<StackDielectric>): Preset<StackSettings> {
        val copper = listOf(COPPER) + List(dielectrics.size - 1) { inner } + COPPER
        return Preset("$maker, ${copper.size} layers, 1.6 mm", StackSettings(copper, dielectrics))
    }

    /** These from the outside to the one in the middle, and back. */
    private fun mirrored(vararg dielectrics: StackDielectric) = dielectrics.toList() + dielectrics.dropLast(1).reversed()

    private fun core(thickness: Int, epsilon: Double = USUAL.epsilon) =
        StackDielectric("core", listOf(sheet(thickness, USUAL.material, epsilon)))

    private fun prepreg(thickness: Int, glass: String = "", epsilon: Double = USUAL.epsilon) =
        StackDielectric("prepreg", listOf(sheet(thickness, "${USUAL.material} $glass".trim(), epsilon)))

    private fun sheet(thickness: Int, material: String, epsilon: Double) =
        USUAL.copy(thickness = thickness, material = material, epsilon = epsilon)
}

private const val COPPER = StackLayer.COPPER_THICKNESS
private val USUAL = StackLayer.usualSheet(StackLayer.Kind.DIELECTRIC)

/** Nanometres, as far as anybody could mean them. */
private val THICKNESS = JsonForm.whole(0..100_000_000)

private val SHEET = JsonForm<StackSheet>(
    { sheet ->
        Json.Object(
            mapOf(
                "thickness" to THICKNESS.write(sheet.thickness),
                "material" to Json.Text(sheet.material),
                "color" to Json.Text(sheet.color),
                "locked" to Json.Flag(sheet.isThicknessLocked),
                "epsilon" to JsonForm.AMOUNT.write(sheet.epsilon),
                "loss tangent" to JsonForm.AMOUNT.write(sheet.lossTangent),
                "frequency" to JsonForm.AMOUNT.write(sheet.frequency),
                "model" to JsonForm.choice<DielectricModel>().write(sheet.model),
            ),
        )
    },
    { json ->
        JsonMembers(json, listOf("thickness", "material", "color", "locked", "epsilon", "loss tangent", "frequency", "model")).run {
            StackSheet(
                get("thickness", THICKNESS),
                get("material", JsonForm.TEXT),
                get("color", JsonForm.TEXT),
                get("locked", JsonForm.FLAG),
                get("epsilon", JsonForm.AMOUNT),
                get("loss tangent", JsonForm.AMOUNT),
                get("frequency", JsonForm.AMOUNT),
                get("model", JsonForm.choice<DielectricModel>()),
            )
        }
    },
)

private val DIELECTRIC = JsonForm<StackDielectric>(
    { Json.Object(mapOf("type" to Json.Text(it.typeName), "sheets" to SHEET.list().write(it.sheets))) },
    { json ->
        JsonMembers(json, listOf("type", "sheets")).run { StackDielectric(get("type", JsonForm.TEXT), get("sheets", SHEET.list())) }
    },
)

/** Lengths are in nanometres. */
private val SETTINGS = JsonForm<StackSettings>(
    { stack ->
        Json.Object(
            mapOf(
                "copper" to THICKNESS.list().write(stack.copper),
                "dielectrics" to DIELECTRIC.list().write(stack.dielectrics),
                "front mask" to THICKNESS.write(stack.frontMask),
                "back mask" to THICKNESS.write(stack.backMask),
            ),
        )
    },
    { json ->
        JsonMembers(json, listOf("copper", "dielectrics", "front mask", "back mask")).run {
            val copper = get("copper", THICKNESS.list())
            val dielectrics = get("dielectrics", DIELECTRIC.list())
            if (copper.isEmpty() || dielectrics.size != copper.size - 1) throw NotOfForm()
            StackSettings(copper, dielectrics, get("front mask", THICKNESS), get("back mask", THICKNESS))
        }
    },
)
