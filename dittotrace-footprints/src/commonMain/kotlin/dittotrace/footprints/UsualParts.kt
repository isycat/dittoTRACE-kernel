package dittotrace.footprints

import dittotrace.geometry.Point

/** Parts as most makers build them, to start from in place of an empty form. The dimensions are those of the JEDEC and EIA standards. */
object UsualParts {
    private val narrow = Measure(150_000, 220_000, 300_000)
    private val smallLead = Measure(300_000, 400_000, 500_000)
    private val smallFoot = Measure(300_000, 450_000, 600_000)
    private val soicLead = Measure(310_000, 410_000, 510_000)
    private val soicFoot = Measure(400_000, 835_000, 1_270_000)
    private val thinLead = Measure(190_000, 245_000, 300_000)
    private val thinFoot = Measure(450_000, 600_000, 750_000)
    private val quadLead = Measure(170_000, 220_000, 270_000)
    private val flatLead = Measure(180_000, 240_000, 300_000)
    private val flatContact = Measure(300_000, 400_000, 500_000)
    private val dipLeadX = Measure(200_000, 250_000, 350_000)
    private val dipLeadY = Measure(380_000, 460_000, 560_000)
    private val headerPin = Measure(640_000)

    /** Chips by their size in inches. */
    val chips: Map<String, ChipShape> = linkedMapOf(
        "0201" to chip(about(600, 30), about(300, 30), about(150, 50), 230),
        "0402" to chip(about(1050, 50), about(540, 60), about(200, 100), 350),
        "0603" to chip(about(1600, 100), about(825, 125), about(275, 125), 450),
        "0805" to chip(about(2000, 150), about(1250, 150), about(400, 250), 500),
        "1206" to chip(about(3200, 150), about(1600, 150), about(500, 250), 550),
        "1210" to chip(about(3200, 150), about(2490, 150), about(500, 250), 550),
        "2010" to chip(about(5000, 150), about(2500, 150), about(600, 250), 550),
        "2512" to chip(about(6300, 150), about(3200, 150), about(600, 250), 550),
    )

    /** Parts with pins on their sides, by what they are called. */
    val sided: Map<String, SidedShape> = listOf(
        "SOT-23" to small(1300, 2900, 2400, 3, 950).copy(pinsAtSides = 3, absent = setOf(2, 4, 6)),
        "SOT-23-5" to small(1600, 2900, 2800, 3, 950).copy(absent = setOf(5)),
        "SOT-23-6" to small(1600, 2900, 2800, 3, 950),
        "SOT-353 (SC-70-5)" to small(1250, 2000, 2100, 3, 650).copy(leadWidth = narrow, absent = setOf(5)),
        "SOT-363 (SC-70-6)" to small(1250, 2000, 2100, 3, 650).copy(leadWidth = narrow),
        "SOIC-8" to soic(3900, 4900, 6000, 4),
        "SOIC-14" to soic(3900, 8650, 6000, 7),
        "SOIC-16" to soic(3900, 9900, 6000, 8),
        "SOIC-16W" to soic(7500, 10300, 10300, 8),
        "SOIC-20W" to soic(7500, 12800, 10300, 10),
        "MSOP-8" to thin("MSOP", 3000, 3000, 4, 650).copy(spanX = about(4900, 200), leadWidth = Measure(220_000, 300_000, 380_000)),
        "TSSOP-8" to thin("TSSOP", 4400, 3000, 4, 650),
        "TSSOP-14" to thin("TSSOP", 4400, 5000, 7, 650),
        "TSSOP-16" to thin("TSSOP", 4400, 5000, 8, 650),
        "TSSOP-20" to thin("TSSOP", 4400, 6500, 10, 650),
        "LQFP-32" to quad(7000, 8, 800).copy(leadWidth = Measure(300_000, 370_000, 450_000)),
        "LQFP-48" to quad(7000, 12, 500),
        "LQFP-64" to quad(10_000, 16, 500),
        "LQFP-100" to quad(14_000, 25, 500),
        "QFN-16 3x3" to flat(3000, 4, 500, 1700),
        "QFN-24 4x4" to flat(4000, 6, 500, 2600),
        "QFN-32 5x5" to flat(5000, 8, 500, 3450),
        "QFN-48 7x7" to flat(7000, 12, 500, 5450),
    ).toMap(LinkedHashMap())

    /** Parts whose pins go through the board. */
    val through: Map<String, ThroughShape> = listOf(4, 7, 8, 10, 14, 20).associateTo(LinkedHashMap()) { "DIP-${2 * it}" to dip(it) } +
        listOf(2, 3, 4, 6, 8, 10).associate { "Pin header 1x$it" to header(it, 1) } +
        listOf(3, 5, 10, 20).associate { "Pin header 2x$it" to header(it, 2) }

    /** All of them by name. */
    val all: Map<String, PartShape> = chips + sided + through

    private fun chip(length: Measure, width: Measure, contact: Measure, height: Int) =
        ChipShape(length, width, contact, height = height * MICROMETRE)

    /** A [length] in micrometres that is up to [off] more or less. */
    private fun about(length: Int, off: Int) = Measure((length - off) * MICROMETRE, length * MICROMETRE, (length + off) * MICROMETRE)

    private fun small(width: Int, length: Int, span: Int, pins: Int, pitch: Int) = SidedShape(
        "SOT",
        about(width, BODY_OFF),
        about(length, BODY_OFF),
        Leads.GULL_WING,
        pitch * MICROMETRE,
        pins,
        leadWidth = smallLead,
        leadLength = smallFoot,
        spanX = about(span, SPAN_OFF),
        height = 1_100_000,
    )

    private fun soic(width: Int, length: Int, span: Int, pins: Int) = SidedShape(
        "SOIC",
        about(width, BODY_OFF),
        about(length, BODY_OFF),
        Leads.GULL_WING,
        SOIC_PITCH,
        pins,
        leadWidth = soicLead,
        leadLength = soicFoot,
        spanX = about(span, SPAN_OFF),
        height = if (width > WIDE_SOIC) 2_650_000 else 1_750_000,
    )

    private fun thin(family: String, width: Int, length: Int, pins: Int, pitch: Int) = SidedShape(
        family,
        about(width, BODY_OFF),
        about(length, BODY_OFF),
        Leads.GULL_WING,
        pitch * MICROMETRE,
        pins,
        leadWidth = thinLead,
        leadLength = thinFoot,
        spanX = about(width + LEADS, SPAN_OFF),
        height = 1_200_000,
    )

    private fun quad(body: Int, pins: Int, pitch: Int) = thin(
        "LQFP",
        body,
        body,
        pins,
        pitch,
    ).copy(pinsAtEnds = pins, leadWidth = quadLead, spanY = about(body + LEADS, SPAN_OFF), height = 1_600_000)

    private fun flat(body: Int, pins: Int, pitch: Int, exposed: Int) = SidedShape(
        "QFN",
        about(body, BODY_OFF),
        about(body, BODY_OFF),
        Leads.NONE,
        pitch * MICROMETRE,
        pins,
        pins,
        leadWidth = flatLead,
        leadLength = flatContact,
        exposed = ExposedPad(Point(exposed * MICROMETRE, exposed * MICROMETRE)),
        height = 900_000,
    )

    private fun dip(rows: Int) = ThroughShape(
        "DIP",
        about(DIP_BODY, BODY_OFF),
        Measure(rows * INCH_TENTH),
        rows,
        2,
        INCH_TENTH,
        DIP_SPAN,
        pinX = dipLeadX,
        pinY = dipLeadY,
        height = 5_330_000,
        hole = 800_000,
    )

    private fun header(rows: Int, columns: Int) = ThroughShape(
        "PinHeader",
        Measure(columns * INCH_TENTH),
        Measure(rows * INCH_TENTH),
        rows,
        columns,
        INCH_TENTH,
        if (columns > 1) INCH_TENTH else 0,
        pinX = headerPin,
        isCountedAround = false,
        height = 8_500_000,
        hole = 1_000_000,
    )

    private const val MICROMETRE = 1_000
    private const val BODY_OFF = 100

    /** How far the pins of most parts stick out, on both sides together. */
    private const val LEADS = 2_000
    private const val SPAN_OFF = 200
    private const val WIDE_SOIC = 5_000
    private const val SOIC_PITCH = 1_270_000
    private const val INCH_TENTH = 2_540_000
    private const val DIP_BODY = 6_350
    private const val DIP_SPAN = 7_620_000
}
