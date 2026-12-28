package dittotrace.footprints

import dittotrace.board.ExtrudedModel
import dittotrace.board.Footprint
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random

/** The footprint for this part: its pads with room for good solder joints, its outlines, its names, and a plain body where the height is known. */
fun PartShape.footprint(wish: FootprintWish = FootprintWish(), random: Random = Random.Default): Footprint {
    val style = wish.style
    val lands = LandMaker(wish.density, PadMaker(style, random)).lands(this)
    val name = wish.name ?: PartNames.of(this, wish.density)
    val orientation = when {
        this !is ChipShape -> Orientation.MARK
        isPolarised -> Orientation.OPEN_BOX
        else -> Orientation.NONE
    }
    return Footprint(
        Uuid.random(random),
        LibraryId("", name),
        Layer.FRONT_COPPER,
        pads = lands.pads,
        description = wish.description.ifEmpty { PartNames.description(this) },
        keywords = PartNames.keywords(this),
        height = height,
        mounting = if (this is ThroughShape) Footprint.Mounting.THROUGH_HOLE else Footprint.Mounting.SURFACE,
        models = if (height > 0) listOf(ExtrudedModel(Uuid.random(random), height, outline = ON_FABRICATION)) else emptyList(),
    ).withBody(lands.body, orientation, style, random)
        .withSilk(lands.body, orientation, style, random)
        .withCourtyard(lands.margin, lands.body, style, random)
        .withNames(lands.body, style, random)
}

private val ON_FABRICATION = ExtrudedModel.Outline.OnLayer(Layer.FRONT_FABRICATION)
