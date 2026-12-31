package dittotrace.board.editing

import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle

internal fun <V> zoneStyle(
    read: ZoneStyle.() -> V,
    with: ZoneStyle.(V) -> ZoneStyle,
    isRight: ZoneStyle.() -> Boolean = { true },
    isOpen: ZoneStyle.() -> Boolean,
): Accesses<V> = on(
    PropertyOwner.ZONE to access<Zone, V>(
        { style.read() },
        { withStyle(style.with(it)).copy(isFilled = false) },
        { isOnCopper && style.isOpen() },
        { style.isRight() },
    ),
)

internal fun <V> hatch(
    read: ZoneStyle.Hatch.() -> V,
    with: ZoneStyle.Hatch.(V) -> ZoneStyle.Hatch,
    isRight: ZoneStyle.() -> Boolean = { true },
): Accesses<V> = zoneStyle({ hatch.read() }, { copy(hatch = hatch.with(it)) }, isRight) { mode == ZoneStyle.Mode.HATCH }

internal fun <V> thieving(
    read: ZoneStyle.Thieving.() -> V,
    with: ZoneStyle.Thieving.(V) -> ZoneStyle.Thieving,
    isFor: (ZoneStyle.Thieving.Pattern) -> Boolean = { true },
): Accesses<V> = zoneStyle({ thieving.read() }, { copy(thieving = thieving.with(it)) }) {
    mode == ZoneStyle.Mode.THIEVING && isFor(thieving.pattern)
}

internal fun <V> ruleArea(read: RuleArea.() -> V, with: RuleArea.(V) -> RuleArea): Accesses<V> =
    on(PropertyOwner.RULE_AREA to access<Zone, V>({ checkNotNull(rule).read() }, { copy(rule = checkNotNull(rule).with(it)) }))
