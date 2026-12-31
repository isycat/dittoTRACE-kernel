package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolylineSimplifyTest {
    @Test
    fun simplifyDuplicatePoint() {
        val chain = Polyline()
        chain.add(Point(100, 100))
        chain.add(Point(100, 100), true)
        chain.add(Point(200, 100))
        assertTrue(chain.areArcsInPlace())
        assertEquals(3, chain.size)
        chain.simplify()
        assertEquals(2, chain.size)
        assertTrue(chain.areArcsInPlace())
    }

    @Test
    fun simplifyKeepEndPoint() {
        val chain = Polyline()
        chain.add(Point(114772424, 90949410))
        chain.add(Point(114767360, 90947240))
        chain.add(Point(114772429, 90947228))
        chain.isClosed = true
        assertTrue(chain.areArcsInPlace())
        assertEquals(3, chain.size)
        chain.simplify()
        assertEquals(3, chain.size)
        assertTrue(chain.areArcsInPlace())
    }

    @Test
    fun simplifyPNSChain() {
        val chain = Polyline()
        chain.add(Point(157527820, 223074385))
        chain.add(Point(186541122, 159990156))
        chain.add(Point(186528624, 159977658))
        chain.add(Point(186528624, 159770550))
        chain.add(Point(186528625, 159366691))
        chain.add(Point(186541122, 159354195))
        chain.add(Point(186541122, 155566877))
        chain.add(Point(187291125, 154816872))
        chain.add(Point(187291125, 147807837))
        chain.add(Point(189301788, 145797175))
        chain.add(Point(194451695, 145797175))
        chain.add(Point(195021410, 146366890))
        assertTrue(chain.areArcsInPlace())
        assertEquals(12, chain.size)
        chain.simplify(10)
        assertEquals(11, chain.size)
    }

    @Test
    fun simplifyComplexChain() {
        val chain = Polyline()
        chain.add(Point(130000, 147320))
        chain.add(Point(125730, 147320))
        chain.add(Point(125730, 150630))
        chain.add(Point(128800, 153700))
        chain.add(Point(150300, 153700))
        chain.add(Point(151500, 152500))
        chain.add(Point(151500, 148900))
        chain.add(Point(149920, 147320))
        chain.add(Point(140000, 147320))
        assertTrue(chain.areArcsInPlace())
        assertEquals(9, chain.size)
        chain.simplify()
        assertEquals(9, chain.size)
        chain.isClosed = true
        chain.simplify()
        assertEquals(8, chain.size)
    }

    @Test
    fun simplifyWithToleranceIssue22597() {
        val chain = polylineOf(issue22597Points)
        chain.isClosed = true
        assertTrue(chain.areArcsInPlace())
        val originalPointCount = chain.size
        assertEquals(164, originalPointCount)
        chain.simplify(2000000)
        val simplifiedCount = chain.size
        assertTrue(chain.areArcsInPlace())
        assertTrue(simplifiedCount < originalPointCount)
        assertTrue(simplifiedCount <= 20)
    }

    @Test
    fun simplifyWithArcs() {
        simplifyWithArcInside()
        simplifyAfterArc()
        simplifyAroundArc()
        simplifySegmentBeforeArc()
        simplifySegmentsAroundArc()
        simplifySegmentsAfterArc()
        simplifyWithinTolerance()
        simplifyTwoArcs()
        simplifyTwoArcsBetweenSegments()
        simplifyPointBetweenArcs()
    }
}

private fun simplifyWithArcInside() {
    val original = Polyline()
    original.add(Point(0, 0))
    original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
    original.add(Point(4000000, 0))
    original.add(Point(5000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(original.arcs.size, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertEquals(Point(2000000, 0), simplified.arcs[0].start)
    assertEquals(Point(3000000, 0), simplified.arcs[0].end)
    assertTrue(simplified.indexOf(Point(4000000, 0)) < 0)
    assertTrue(simplified.indexOf(Point(3000000, 0)) >= 0)
}

private fun simplifyAfterArc() {
    val original = Polyline()
    original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
    original.add(Point(3000000, 0))
    original.add(Point(4000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(1, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.areArcsInPlace())
    assertTrue(simplified.indexOf(Point(3000000, 0)) < 0)
    assertEquals(Point(0, 0), simplified.arcs[0].start)
    assertEquals(Point(2000000, 0), simplified.arcs[0].end)
}

private fun simplifyAroundArc() {
    val original = Polyline()
    original.add(Point(0, 0))
    original.add(Point(1000000, 0))
    original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
    original.add(Point(4000000, 0))
    original.add(Point(5000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var beforeArcs = original.arcs.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(beforeArcs, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.areArcsInPlace())
    assertEquals(Point(2000000, 0), simplified.arcs[0].start)
    assertEquals(Point(3000000, 0), simplified.arcs[0].end)
    assertTrue(simplified.indexOf(Point(4000000, 0)) < 0)
    assertTrue(simplified.indexOf(Point(5000000, 0)) >= 0)
}

private fun simplifySegmentBeforeArc() {
    val original = Polyline()
    original.add(Point(0, 0))
    original.add(Point(1000000, 0))
    original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(1, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.indexOf(Point(1000000, 0)) < 0)
    assertTrue(simplified.areArcsInPlace())
    assertEquals(Point(2000000, 0), simplified.arcs[0].start)
    assertEquals(Point(3000000, 0), simplified.arcs[0].end)
}

private fun simplifySegmentsAroundArc() {
    val original = Polyline()
    original.add(Point(0, 0))
    original.add(Point(1000000, 0))
    original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
    original.add(Point(4000000, 0))
    original.add(Point(5000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var beforeArcs = original.arcs.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(beforeArcs, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.areArcsInPlace())
    assertEquals(Point(2000000, 0), simplified.arcs[0].start)
    assertEquals(Point(3000000, 0), simplified.arcs[0].end)
    assertTrue(simplified.indexOf(Point(4000000, 0)) < 0)
    assertTrue(simplified.indexOf(Point(5000000, 0)) >= 0)
}

private fun simplifySegmentsAfterArc() {
    val original = Polyline()
    original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
    original.add(Point(3000000, 0))
    original.add(Point(4000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var beforeArcs = original.arcs.size
    var simplified = original.copy()
    simplified.simplify()
    assertTrue(simplified.arcs.size == beforeArcs || simplified.arcs.size == (beforeArcs - 1))
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.areArcsInPlace())
}

private fun simplifyWithinTolerance() {
    val original = Polyline()
    original.add(Point(0, 0))
    original.add(Point(1000000, 1))
    original.add(Arc(Point(2000000, 0), Point(2500000, 500000), Point(3000000, 0)), Arc.FINE_ERROR)
    original.add(Point(4000000, 0))
    original.add(Point(5000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    val simplifiedZero = original.copy()
    simplifiedZero.simplify(0)
    assertEquals(beforePoints - 1, simplifiedZero.size)
    val simplifiedOne = original.copy()
    simplifiedOne.simplify(1)
    assertEquals(beforePoints - 2, simplifiedOne.size)
    assertEquals(original.arcs.size, simplifiedOne.arcs.size)
}

private fun simplifyTwoArcs() {
    val original = Polyline()
    original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
    original.add(Arc(Point(2000000, 0), Point(3000000, 500000), Point(4000000, 0)), Arc.FINE_ERROR)
    assertTrue(original.areArcsInPlace())
    var beforeArcs = original.arcs.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(beforeArcs, simplified.arcs.size)
    assertTrue(simplified.areArcsInPlace())
    assertEquals(simplified.arcs[1].start, simplified.arcs[0].end)
    assertEquals(Point(0, 0), simplified.arcs[0].start)
    assertEquals(Point(4000000, 0), simplified.arcs[1].end)
}

private fun simplifyTwoArcsBetweenSegments() {
    val original = Polyline()
    original.add(Point(-1000000, 0))
    original.add(Arc(Point(0, 0), Point(500000, 500000), Point(1000000, 0)), Arc.FINE_ERROR)
    original.add(Arc(Point(1000000, 0), Point(1500000, -500000), Point(2000000, 0)), Arc.FINE_ERROR)
    original.add(Point(3000000, 0))
    original.add(Point(4000000, 0))
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var beforeArcs = original.arcs.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(beforeArcs, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.areArcsInPlace())
    assertTrue(simplified.indexOf(Point(-1000000, 0)) >= 0)
    assertTrue(simplified.indexOf(Point(4000000, 0)) >= 0)
}

private fun simplifyPointBetweenArcs() {
    val original = Polyline()
    original.add(Arc(Point(0, 0), Point(1000000, 500000), Point(2000000, 0)), Arc.FINE_ERROR)
    original.add(Point(2500000, 0))
    original.add(Arc(Point(3000000, 0), Point(3500000, 500000), Point(4000000, 0)), Arc.FINE_ERROR)
    assertTrue(original.areArcsInPlace())
    var beforePoints = original.size
    var beforeArcs = original.arcs.size
    var simplified = original.copy()
    simplified.simplify()
    assertEquals(beforeArcs, simplified.arcs.size)
    assertTrue(simplified.size < beforePoints)
    assertTrue(simplified.areArcsInPlace())
    assertEquals(Point(2000000, 0), simplified.arcs[0].end)
    assertEquals(Point(3000000, 0), simplified.arcs[1].start)
}

private val issue22597Points = intArrayOf(
    135095398, 233618441, 135024554, 233546880, 134887999, 233398857, 134757514, 233245455, 134633313, 233086923,
    134515595, 232923519, 134404553, 232755507, 134300366, 232583161, 134203203, 232406759, 134113222, 232226587,
    134030567, 232042939, 133955377, 231856111, 133887768, 231666408, 133827854, 231474135, 133775731, 231279607,
    133731482, 231083137, 133695180, 230885045, 133666884, 230685652, 133646639, 230485281, 133634480, 230284257,
    133630425, 230082907, 133634480, 229881557, 133646639, 229680533, 133666884, 229480162, 133695180, 229280769,
    133731482, 229082677, 133775731, 228886207, 133827854, 228691679, 133887768, 228499406, 133955377, 228309703,
    134030567, 228122875, 134113222, 227939227, 134203203, 227759055, 134300366, 227582653, 134404553, 227410307,
    134515595, 227242295, 134633313, 227078891, 134757514, 226920359, 134887999, 226766957, 135024554, 226618934,
    135095398, 226547373, 148530427, 213112344, 148601988, 213041500, 148750011, 212904945, 148903413, 212774460,
    149061945, 212650259, 149225349, 212532541, 149393361, 212421499, 149565707, 212317312, 149742109, 212220149,
    149922281, 212130168, 150105929, 212047514, 150292757, 211972323, 150482460, 211904715, 150674733, 211844800,
    150869261, 211792677, 151065731, 211748428, 151263823, 211712126, 151463216, 211683830, 151710655, 211863478,
    151864611, 211651426, 152065961, 211647371, 152267311, 211651426, 152468335, 211663586, 152668706, 211683830,
    152868099, 211712126, 153066191, 211748428, 153262661, 211792677, 153457189, 211844800, 153649462, 211904715,
    153839165, 211972323, 154025993, 212047514, 154209641, 212130168, 154389813, 212220149, 154566215, 212317312,
    154738561, 212421499, 154906573, 212532541, 155069977, 212650259, 155228509, 212774460, 155381911, 212904945,
    155529934, 213041500, 155601495, 213112344, 160551242, 218062092, 160622086, 218133653, 160758641, 218281676,
    160889126, 218435078, 161013327, 218593610, 161131045, 218757014, 161242087, 218925026, 161346274, 219097372,
    161443437, 219273774, 161533418, 219453946, 161616072, 219637594, 161691263, 219824422, 161758871, 220014125,
    161818786, 220206398, 161870909, 220400926, 161915158, 220597396, 161951460, 220795488, 161979756, 220994881,
    162000000, 221195252, 162012160, 221396276, 162016215, 221597626, 162012160, 221798976, 162000000, 222000000,
    161979756, 222200371, 161951460, 222399764, 161915158, 222597856, 161870909, 222794326, 161818786, 222988854,
    161758871, 223181127, 161691263, 223370830, 161616072, 223557658, 161533418, 223741306, 161443437, 223921478,
    161346274, 224097880, 161242087, 224270226, 161131045, 224438238, 161013327, 224601642, 160889126, 224760174,
    160758641, 224913576, 160622086, 225061599, 160551242, 225133160, 147116213, 238568188, 147044657, 238639037,
    146896633, 238775592, 146743231, 238906077, 146584699, 239030279, 146421295, 239147996, 146253283, 239259039,
    146080936, 239363226, 145904534, 239460389, 145724362, 239550371, 145540714, 239633024, 145353886, 239708216,
    145164182, 239775824, 144971909, 239835739, 144777380, 239887863, 144580910, 239932111, 144382818, 239968413,
    144183424, 239996709, 143983053, 240016953, 143782029, 240029113, 143580679, 240033169, 143379329, 240029113,
    143178305, 240016953, 142977934, 239996709, 142778540, 239968413, 142580448, 239932111, 142383978, 239887863,
    142189449, 239835739, 141997176, 239775824, 141807472, 239708216, 141620644, 239633024, 141436996, 239550371,
    141256824, 239460389, 141080422, 239363226, 140908075, 239259039, 140740063, 239147996, 140576659, 239030279,
    140418127, 238906077, 140264725, 238775592, 140116701, 238639037, 140045145, 238568188,
)
