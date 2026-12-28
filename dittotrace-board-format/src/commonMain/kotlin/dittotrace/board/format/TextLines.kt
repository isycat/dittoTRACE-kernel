package dittotrace.board.format

import dittotrace.board.BoardText
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.format.ItemForm
import dittotrace.drawing.format.TextWords
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** How texts on boards look where nothing is said. */
internal val USUAL_TEXT = TextFormat(Point(1_000_000, 1_000_000), thickness = 150_000)

/** `0,-1.4 turned 90`: where a text stands and how it looks. */
internal open class PlacedTextForm(usual: TextFormat, val usualLayer: Layer) : ItemForm() {
    val at = first("x,y", ValueKind.PLACE)
    val look = TextWords(this, usual)
    val layer = word("on", ValueKind.LAYER)
    val isKnockout = flag("cut-out")
}

/** `0,-1.4 turned 90 hidden`: a text of a part. */
internal object PartTextForm : PlacedTextForm(USUAL_TEXT.copy(isKeptUpright = true), Layer.FRONT_SILK) {
    val isHidden = flag("hidden")
}

/** Says where [text] stands and how it looks, but for its font, its link and its notes. */
internal fun LineValues.set(form: PlacedTextForm, text: BoardText, id: Uuid?, usualLayer: Layer = form.usualLayer) {
    clear()
    this[form.at] = text.at
    form.look.set(this, text.content.format)
    say(form.layer, text.layer, usualLayer)
    say(form.isKnockout, text.isKnockout)
    say(form.isLocked, text.isLocked)
    this[form.id] = id
}

/** The text that [form] says of what [content] says. */
internal fun LineValues.text(
    form: PlacedTextForm,
    id: Uuid,
    content: TextContent,
    notes: Map<String, String>,
    usualLayer: Layer = form.usualLayer,
): BoardText = BoardText(
    id,
    StyledText(content.text, form.look.format(this, content.face), content.link),
    checkNotNull(this[form.at]),
    this[form.layer] ?: usualLayer,
    form.isKnockout in this,
    null,
    form.isLocked in this,
    notes,
)

/** What a text says, and what of its look is not in its line. */
internal class TextContent(val text: String, val face: String?, val link: String)
