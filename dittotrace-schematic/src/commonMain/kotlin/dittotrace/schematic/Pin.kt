package dittotrace.schematic

import dittotrace.geometry.Point

/** What a pin does electrically. */
enum class PinType {
    INPUT,
    OUTPUT,
    BIDIRECTIONAL,
    TRI_STATE,
    PASSIVE,

    /** Not connected to anything inside, free to be wired. */
    FREE,
    UNSPECIFIED,
    POWER_INPUT,
    POWER_OUTPUT,
    OPEN_COLLECTOR,
    OPEN_EMITTER,

    /** Not to be connected to anything. */
    NO_CONNECT,
}

/** The mark drawn at the root of a pin. */
enum class PinShape {
    LINE,
    INVERTED,
    CLOCK,
    INVERTED_CLOCK,
    INPUT_LOW,
    CLOCK_LOW,
    OUTPUT_LOW,
    FALLING_EDGE_CLOCK,
    NON_LOGIC,
}

/** The way a pin goes from the point where it is wired to the body of its symbol. */
enum class PinDirection(val step: Point) {
    RIGHT(Point(1, 0)),
    LEFT(Point(-1, 0)),
    UP(Point(0, -1)),
    DOWN(Point(0, 1)),
}

/** How the number of a pin that stands for many is drawn. */
enum class PinNumberDisplay { ALL, FIRST, FIRST_AND_ICON, FIRST_AND_COUNT, ICON_ONLY }

/** Another use of a pin, that a placed symbol can choose. */
data class PinAlternate(val name: String, val type: PinType, val shape: PinShape)
