package dittotrace.schematic.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.files.OlderGraphics
import dittotrace.schematic.Field
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryItem
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.LibraryTextBox
import dittotrace.schematic.PinNumberDisplay
import dittotrace.schematic.TextBoxContent

/** Takes away what is new in KiCad 11 from what sheets and symbols are both made of. */
internal class LooksBefore11(private val lost: MutableSet<SheetLoss>) {
    fun noteless(properties: Map<String, String>) {
        if (properties.isNotEmpty()) lost += SheetLoss.NOTES
    }

    fun text(it: StyledText): StyledText {
        if (NEW_VARIABLES.containsMatchIn(it.text)) lost += SheetLoss.VARIABLES
        return it.copy(format = it.format.withBoldThickness())
    }

    fun field(it: Field): Field {
        noteless(it.properties)
        return it.copy(content = text(it.content), properties = emptyMap())
    }

    fun box(it: TextBoxContent): TextBoxContent = it.copy(content = text(it.content))

    fun graphics(it: Graphic): List<Graphic> {
        val hasEndings = it.startEnding.style != LineEnding.Style.NONE || it.endEnding.style != LineEnding.Style.NONE
        if (hasEndings) lost += SheetLoss.LINE_ENDINGS
        if (it.figure is Figure.Ellipse) lost += SheetLoss.SHAPES
        val isPlain = !hasEndings || it.stroke.width > 0
        return GRAPHICS.of(if (isPlain) it else it.copy(stroke = it.stroke.copy(width = PLAIN_STROKE.width)))
    }

    private companion object {
        /** How far a drawing can be from the curve it stands for, a hundredth of a millimetre. */
        const val CURVE_ERROR = 100

        val GRAPHICS = OlderGraphics(CURVE_ERROR, hasOpenLines = true, noLine = Stroke(-1, LineStyle.SOLID))

        /** Names of variables that only KiCad 11 knows. */
        val NEW_VARIABLES = Regex("""\$\{([^}:]*:)?(PROPERTY\.|SYMBOL_IS_(LOCAL_)?POWER\})""")
    }
}

/** Takes away what is new in KiCad 11 from symbols of libraries. */
internal class SymbolBefore11(private val lost: MutableSet<SheetLoss>) {
    private val looks = LooksBefore11(lost)

    fun symbol(symbol: LibrarySymbol): LibrarySymbol {
        if (symbol.pinMaps.isNotEmpty() || symbol.footprints.isNotEmpty()) lost += SheetLoss.PIN_MAPS
        if (symbol.pins.any { it.hasEscapes }) lost += SheetLoss.PIN_STACKS
        return symbol.copy(
            fields = symbol.fields.map(looks::field),
            items = symbol.withPlainPins().items.flatMap(::item),
            footprints = emptyList(),
            pinMaps = emptyList(),
        )
    }

    private fun item(item: LibraryItem): List<LibraryItem> {
        looks.noteless(item.properties)
        return when (item) {
            is LibraryGraphic -> looks.graphics(item.graphic).map { item.copy(graphic = it, properties = emptyMap()) }
            is LibraryText -> listOf(item.copy(content = looks.text(item.content), properties = emptyMap()))
            is LibraryTextBox -> listOf(item.copy(box = looks.box(item.box), properties = emptyMap()))
            is LibraryPin -> {
                if (item.numberDisplay != PinNumberDisplay.ALL || item.showsStackAtName) lost += SheetLoss.PIN_STACK_LOOK
                listOf(item.copy(numberDisplay = PinNumberDisplay.ALL, showsStackAtName = false, properties = emptyMap()))
            }
        }
    }
}
