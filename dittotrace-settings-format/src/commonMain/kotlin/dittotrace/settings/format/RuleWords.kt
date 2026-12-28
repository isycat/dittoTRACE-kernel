package dittotrace.settings.format

import dittotrace.board.rules.ConstraintKind

/** What the limits of rules are called here. */
internal val LIMITS: Map<ConstraintKind, String> = mapOf(
    ConstraintKind.CLEARANCE to "clearance",
    ConstraintKind.CREEPAGE to "creepage",
    ConstraintKind.HOLE_CLEARANCE to "hole clearance",
    ConstraintKind.HOLE_TO_HOLE to "hole to hole",
    ConstraintKind.EDGE_CLEARANCE to "edge clearance",
    ConstraintKind.HOLE_SIZE to "hole",
    ConstraintKind.COURTYARD_CLEARANCE to "courtyard clearance",
    ConstraintKind.SILK_CLEARANCE to "silk clearance",
    ConstraintKind.TEXT_HEIGHT to "text height",
    ConstraintKind.LINE_WIDTH to "line width",
    ConstraintKind.TRACK_WIDTH to "track width",
    ConstraintKind.TRACK_SEGMENT_LENGTH to "track piece",
    ConstraintKind.TRACK_ANGLE to "track angle",
    ConstraintKind.CONNECTION_WIDTH to "connection",
    ConstraintKind.ANNULAR_WIDTH to "ring",
    ConstraintKind.ZONE_CONNECTION to "joins",
    ConstraintKind.THERMAL_GAP to "spoke gap",
    ConstraintKind.SPOKE_WIDTH to "spoke width",
    ConstraintKind.LEAST_SPOKES to "spokes",
    ConstraintKind.MASK_EXPANSION to "mask margin",
    ConstraintKind.MASK_SLIVER to "mask sliver",
    ConstraintKind.PASTE_MARGIN to "paste margin",
    ConstraintKind.PASTE_MARGIN_RATIO to "paste share",
    ConstraintKind.DISALLOW to "forbid",
    ConstraintKind.VIA_DIAMETER to "via",
    ConstraintKind.VIA_DANGLING to "loose vias",
    ConstraintKind.BRIDGED_MASK to "bridged mask",
    ConstraintKind.LENGTH to "length",
    ConstraintKind.CHAIN_LENGTH to "chain length",
    ConstraintKind.STUB_LENGTH to "stub length",
    ConstraintKind.RETURN_PATH to "return path",
    ConstraintKind.SKEW to "skew",
    ConstraintKind.PAIR_GAP to "pair gap",
    ConstraintKind.PAIR_UNCOUPLED to "pair apart",
    ConstraintKind.VIA_COUNT to "vias",
    ConstraintKind.MICROVIA_STACK_DEPTH to "microvia stack",
    ConstraintKind.HOLE_ASPECT_RATIO to "hole depth",
    ConstraintKind.PHYSICAL_CLEARANCE to "physical clearance",
    ConstraintKind.PHYSICAL_HOLE_CLEARANCE to "physical hole clearance",
    ConstraintKind.ASSERTION to "must be",
)

internal val KINDS: Map<String, ConstraintKind> = LIMITS.entries.associate { it.value to it.key }

/** Kinds where one number alone is the most, and not the least. */
internal val MOST_ALONE = setOf(
    ConstraintKind.SKEW,
    ConstraintKind.PAIR_UNCOUPLED,
    ConstraintKind.VIA_COUNT,
    ConstraintKind.STUB_LENGTH,
    ConstraintKind.MICROVIA_STACK_DEPTH,
    ConstraintKind.HOLE_ASPECT_RATIO,
)

/** What rules can forbid, by the words of rule files. */
internal val FORBIDDEN = mapOf(
    "track" to "tracks",
    "via" to "vias",
    "through_via" to "through vias",
    "blind_via" to "blind vias",
    "buried_via" to "buried vias",
    "micro_via" to "microvias",
    "pad" to "pads",
    "zone" to "fills",
    "text" to "texts",
    "graphic" to "drawings",
    "hole" to "holes",
    "footprint" to "parts",
)

internal val ZONE_JOINS = mapOf("solid" to "solid", "thermal_reliefs" to "spokes", "none" to "none")
internal val SEVERITIES = setOf("ignore", "warning", "error", "exclusion")
