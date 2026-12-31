package dittotrace.board.editing

import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle

internal inline fun <reified V> zoneStyle(
    noinline read: ZoneStyle.() -> V,
    noinline with: ZoneStyle.(V) -> ZoneStyle,
    noinline isRight: ZoneStyle.() -> Boolean = { true },
    noinline isOpen: ZoneStyle.() -> Boolean,
): Accesses<V> = on(
    PropertyOwner.ZONE to access<Zone, V>(
        { style.read() },
        { withStyle(style.with(it)).copy(isFilled = false) },
        { isOnCopper && style.isOpen() },
        { style.isRight() },
    ),
)

internal inline fun <reified V> hatch(
    noinline read: ZoneStyle.Hatch.() -> V,
    noinline with: ZoneStyle.Hatch.(V) -> ZoneStyle.Hatch,
    noinline isRight: ZoneStyle.() -> Boolean = { true },
): Accesses<V> = zoneStyle({ hatch.read() }, { copy(hatch = hatch.with(it)) }, isRight) { mode == ZoneStyle.Mode.HATCH }

internal inline fun <reified V> thieving(
    noinline read: ZoneStyle.Thieving.() -> V,
    noinline with: ZoneStyle.Thieving.(V) -> ZoneStyle.Thieving,
    noinline isFor: (ZoneStyle.Thieving.Pattern) -> Boolean = { true },
): Accesses<V> = zoneStyle({ thieving.read() }, { copy(thieving = thieving.with(it)) }) {
    mode == ZoneStyle.Mode.THIEVING && isFor(thieving.pattern)
}

internal inline fun <reified V> ruleArea(noinline read: RuleArea.() -> V, noinline with: RuleArea.(V) -> RuleArea): Accesses<V> =
    on(PropertyOwner.RULE_AREA to access<Zone, V>({ checkNotNull(rule).read() }, { copy(rule = checkNotNull(rule).with(it)) }))
