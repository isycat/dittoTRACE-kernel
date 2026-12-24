package dittotrace.schematic.editing

import dittotrace.model.StackedPins
import dittotrace.model.compareNatural
import dittotrace.schematic.BodyStyles
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.LibraryItem
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.LibraryText
import dittotrace.schematic.LibraryTextBox
import dittotrace.schematic.PinType

private fun LibraryItem.within(unit: Int, bodyStyle: Int): LibraryItem = when (this) {
    is LibraryGraphic -> copy(unit = unit, bodyStyle = bodyStyle)
    is LibraryText -> copy(unit = unit, bodyStyle = bodyStyle)
    is LibraryTextBox -> copy(unit = unit, bodyStyle = bodyStyle)
    is LibraryPin -> copy(unit = unit, bodyStyle = bodyStyle)
}

/** This with [count] units. What is in more than that goes; new ones look like the first where [likeFirst] says so. */
fun LibrarySymbol.withUnits(count: Int, likeFirst: Boolean = true): LibrarySymbol {
    require(count >= 1) { "a symbol has at least one unit" }
    val first = if (likeFirst) items.filter { it.unit == 1 } else emptyList()
    val added = (unitCount + 1..count).flatMap { unit -> first.map { it.within(unit, it.bodyStyle) } }
    return copy(unitCount = count, unitNames = unitNames.filterKeys { it <= count }, items = items.filter { it.unit <= count } + added)
}

/** This with other body [styles]. New ones have the pins and the drawing of the first, where these are asked for. */
fun LibrarySymbol.withBodyStyles(styles: BodyStyles, copiesPins: Boolean = true, copiesDrawing: Boolean = false): LibrarySymbol {
    val first = items.filter { it.bodyStyle == 1 && if (it is LibraryPin) copiesPins else copiesDrawing }
    val added = (bodyStyles.count + 1..styles.count).flatMap { style -> first.map { it.within(it.unit, style) } }
    return copy(bodyStyles = styles, items = items.filter { it.bodyStyle <= styles.count } + added)
}

/**
 * This with one pin in place of those at [pins] among its items, with all their numbers. It is as the pin of the first number.
 * Null where they are not two or more pins at one place.
 */
fun LibrarySymbol.withPinsStacked(pins: Set<Int>): LibrarySymbol? {
    val chosen = pins.mapNotNull { index -> (items.getOrNull(index) as? LibraryPin)?.let { index to it } }
        .sortedWith { (_, a), (_, b) -> compareNatural(a.number, b.number) }
    if (chosen.size < 2 || chosen.size < pins.size || chosen.distinctBy { (_, pin) -> pin.at }.size > 1) return null
    val (kept, first) = chosen.first()
    val numbers = chosen.flatMap { (_, pin) -> StackedPins.parse(pin.number).expanded() }
    val merged = first.copy(number = StackedPins.joined(numbers))
    return copy(items = items.mapIndexedNotNull { i, item -> if (i == kept) merged else item.takeIf { i !in pins } })
}

/**
 * This with a pin for each number of the stacked pin at [pin] among its items. Only the first is seen, and only it is powered.
 * Null where there is no pin of many numbers.
 */
fun LibrarySymbol.withPinUnstacked(pin: Int): LibrarySymbol? {
    val stack = items.getOrNull(pin) as? LibraryPin ?: return null
    val numbers = StackedPins.parse(stack.number).takeIf { it.isValid && it.count > 1 }?.expanded()?.sortedWith(::compareNatural)
        ?: return null
    val type = if (stack.type == PinType.POWER_INPUT) PinType.PASSIVE else stack.type
    val others = numbers.drop(1).map { stack.copy(number = it, type = type, isVisible = false, alternates = emptyMap()) }
    val first = stack.copy(number = numbers.first(), isVisible = true)
    return copy(items = items.mapIndexed { i, item -> if (i == pin) first else item } + others)
}

/**
 * This with [changed] in place of the pin at [pin] among its items, and with the pins of other units that were like it changed
 * the same way. Those that are in all units and body styles now where [changed] is go.
 */
fun LibrarySymbol.withPinInAllUnits(pin: Int, changed: LibraryPin): LibrarySymbol {
    val old = items[pin] as LibraryPin
    val done = hashSetOf(changed.unit)
    val result = items.mapIndexedNotNull { i, item ->
        when {
            i == pin -> changed
            item !is LibraryPin || item.unit in done || !item.isLike(old) -> item
            else -> {
                done += item.unit
                item.changedLike(changed).takeUnless { changed.covers(item) }
            }
        }
    }
    return copy(items = result)
}

private fun LibraryPin.isLike(other: LibraryPin) =
    at == other.at && direction == other.direction && type == other.type && isVisible == other.isVisible && name == other.name

private fun LibraryPin.changedLike(other: LibraryPin): LibraryPin {
    val isSameStyle = bodyStyle == other.bodyStyle
    return other.copy(
        number = number,
        unit = unit,
        bodyStyle = bodyStyle,
        alternates = alternates,
        properties = properties,
        isPrivate = isPrivate,
        at = if (isSameStyle) other.at else at,
        length = if (isSameStyle) other.length else length,
        shape = if (isSameStyle) other.shape else shape,
    )
}

/** Whether this shows wherever [other] does. */
private fun LibraryPin.covers(other: LibraryPin) = (unit == 0 && (bodyStyle == 0 || bodyStyle == other.bodyStyle)) ||
    (bodyStyle == 0 && unit == other.unit)
