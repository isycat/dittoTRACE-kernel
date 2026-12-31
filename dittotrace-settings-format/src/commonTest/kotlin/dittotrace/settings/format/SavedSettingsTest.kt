package dittotrace.settings.format

import dittotrace.yaml.YamlError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Holds what is set for boards and projects to the same text on every target. */
class SavedSettingsTest {
    private val board = """
        |least:
        |  track: 0.15
        |  hole to hole: 0.3
        |  vias count in lengths: false
        |track widths: 0.2 0.25 1.1
        |via sizes:
        |  - 0.6 hole 0.3
        |pair sizes:
        |  - 0.2 gap 0.15
        |teardrops:
        |  round: longest 1.5 curves 1
        |  track ends: on true length 0.6
        |net classes:
        |  Default: clearance 0.13 track 0.15
        |  Mains: clearance 6 track 1.5 via 1.2 hole 0.6 buried-via 0.9 buried-via-hole 0.4 narrow-at-pads false
        |  Q: equal true equal-within 0.25 equal-within-delay 1500000 equal-in-pairs true equal-delays true equal-through-parts false
        |tuning:
        |  - profile: USB
        |    line: of pair impedance 90 in-time true
        |    layers:
        |      - front width 0.11176 gap 0.1016 delay 5538200 below inner1
        |rules:
        |  - rule: mains
        |    when: A.hasNetclass('Mains')
        |    severity: warning
        |    clearance: '6 .. 8'
        |    creepage: '8.0'
        |  - rule: quiet corner
        |    'on': outer
        |    forbid: [tracks, vias]
        |checks:
        |  hole to hole: error
        |
    """.trimMargin()

    private val project = """
        |text variables:
        |  REVISION: '7'
        |net classes:
        |  Mains: priority 2 wire 0.1524 bus 0.3048 style dashed color ff0000ff
        |nets in classes:
        |  - /mains/*: Mains
        |field names:
        |  - field: Supplier
        |    link: true
        |numbering:
        |  order: down
        |  takes free ones: false
        |sheets look:
        |  pin marks: 0.254
        |  own page: false
        |  short page lists: true
        |same symbol:
        |  extra fields: true
        |
    """.trimMargin()

    @Test
    fun aBoardSaysWhatItSaid() = assertEquals(board, written(boardSettings(board)))

    @Test
    fun aProjectSaysWhatItSaid() = assertEquals(project, writtenOfProject(projectSettings(project)))

    @Test
    fun whatIsNotKnownIsRefusedWithItsLine() {
        assertEquals(3, assertFailsWith<YamlError> { boardSettings("least:\n  track: 0.2\n  tracks: 0.2\n") }.line)
        assertEquals(2, assertFailsWith<YamlError> { projectSettings("sheets look:\n  own page: no\n") }.line)
    }
}
