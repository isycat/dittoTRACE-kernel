package dittotrace.step

import dittotrace.geometry.RealPoint
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A plate of 20 by 10 with a round corner, a slot, a plain hole, one widened from above, and two that end within it. */
internal fun plate(): Slab {
    fun corner(x: Double, y: Double, about: RealPoint? = null, turnsLeft: Boolean = true) =
        Contour.Corner(RealPoint(x, y), about, turnsLeft)
    val outline = Contour(
        listOf(corner(0.0, 0.0), corner(20.0, 0.0), corner(20.0, 7.0, RealPoint(17.0, 7.0)), corner(17.0, 10.0), corner(0.0, 10.0)),
    )
    val slot = Contour(
        listOf(
            corner(3.0, 3.0, RealPoint(3.0, 4.0), turnsLeft = false),
            corner(3.0, 5.0),
            corner(6.0, 5.0, RealPoint(6.0, 4.0), turnsLeft = false),
            corner(6.0, 3.0),
        ),
    )
    val top = 1.6
    val sunk = Bore(RealPoint(15.0, 3.0), listOf(Ring(top, 2.0), Ring(1.0, 1.0), Ring(0.0, 1.0)))
    val stepped =
        Bore(RealPoint(10.0, 3.0), listOf(Ring(top, 1.5), Ring(1.0, 1.5), Ring(1.0, 0.5), Ring(0.5, 0.5), Ring(0.5, 1.0), Ring(0.0, 1.0)))
    val blind = Bore(RealPoint(10.0, 7.0), listOf(Ring(top, 1.0), Ring(0.7, 1.0)))
    val fromBelow = Bore(RealPoint(14.0, 7.0), listOf(Ring(0.7, 1.0), Ring(0.0, 1.0)))
    return Slab(
        Rim.Line(outline),
        0.0,
        top,
        listOf(slot),
        listOf(Bore(RealPoint(5.0, 8.0), 1.0, top, 0.0), sunk, stepped, blind, fromBelow),
    )
}

internal val HEAD = StepHead("test.step", "2026-01-31T12:00:00", "test 1", "A test")

internal fun smallPart(): ByteArray = StepAssembly("small").run {
    val body = Slab(Rim.Circle(RealPoint(0.0, 0.0), 1.0), 0.0, 2.0)
    val label = Slab(Rim.Circle(RealPoint(0.0, 0.0), 0.5), 2.1, 2.1)
    place(part("post", listOf(PaintedSlab(body, "body", Paint(0.1, 0.1, 0.1)))), "post")
    place(part("label", listOf(PaintedSlab(label, "label", Paint(1.0, 1.0, 1.0, 0.9)))), "label")
    file(HEAD)
}

internal fun board(): ByteArray = StepAssembly("board").run {
    place(part("board_PCB", listOf(PaintedSlab(plate(), "PCB", Paint(0.1, 0.3, 0.2)))), "PCB")
    val post = part("Größe 'µ'", StepFile.read(smallPart()))
    place(post, "D1", Pose.moved(2.0, 2.0, 1.6))
    place(post, "D2", Pose.moved(8.0, 5.0, 0.0) * Pose.aboutZ(90.0) * Pose.aboutX(180.0))
    place(part("large", StepFile.read(smallPart()), scale = 25.4), "D3", Pose.moved(50.0, 0.0, 0.0))
    file(HEAD)
}

class StepAssemblyTest {
    private val file = StepFile.read(board())

    @Test
    fun everyEdgeOfASolidIsBetweenTwoFacesThatGoAlongItOppositeWays() {
        fun numbers(text: String) = text.trim('(', ')').split(',').map { it.drop(1).toInt() }
        val shells = file.all("CLOSED_SHELL")
        assertEquals(3, shells.size)
        for (shell in shells) {
            val ways = numbers(file.values(shell)[1]).flatMap { face -> numbers(file.values(face)[1]) }
                .flatMap { bound -> numbers(file.values(file.values(bound)[1].drop(1).toInt())[1]) }
                .map { file.values(it).let { way -> way[3] to way[4] } }
            for ((edge, uses) in ways.groupBy({ it.first }, { it.second })) assertEquals(listOf(".F.", ".T."), uses.sorted(), edge)
        }
    }

    @Test
    fun aPartFromAFileIsThereOnceAndUsedWhereverItGoes() {
        val names = file.all("PRODUCT").map { file.values(it).first() }
        assertEquals(listOf("'board_PCB'", "'post'", "'label'", "'Gr\\X2\\00F600DF\\X0\\e ''\\X2\\00B5\\X0\\'''"), names.take(4))
        val placed = file.all("NEXT_ASSEMBLY_USAGE_OCCURRENCE").map { file.values(it)[1] }
        assertEquals(listOf("'PCB'", "'D1'", "'D2'", "'D3'"), placed.takeLast(4))
        assertEquals(1, PartRoot.of(file).size)
    }

    @Test
    fun aPartIsScaledByItsUnit() {
        val units = file.mixed { "'SCALED'" in it }
        assertEquals(1, units.size)
        assertContains(file.all("LENGTH_MEASURE_WITH_UNIT").map(file::text).single(), "LENGTH_MEASURE(25.4)")
        val twice = StepFile.read(smallPart()).scaled(10.0).scaled(2.54)
        assertTrue(twice.all("LENGTH_MEASURE_WITH_UNIT").any { "(25.4)" in twice.text(it) })
    }

    @Test
    fun turnsFollowOneAnother() {
        val pose = Pose.moved(1.0, 2.0, 3.0) * Pose.aboutZ(90.0) * Pose.moved(5.0, 0.0, 0.0)
        assertEquals(Place(1.0, 7.0, 3.0), pose.at)
        assertEquals(Place(0.0, 1.0, 0.0), pose.x)
        assertEquals(1.0, (Pose.aboutY(180.0) * Pose.aboutX(180.0)).z.z)
    }

    @Test
    fun theBoxGoesAroundAllCorners() {
        val points = listOf("-1.,0.,-1.", "3.,2.,5.", "0.,1.,0.").mapIndexed { i, at ->
            "#${2 * i + 2}=CARTESIAN_POINT('',($at));#${2 * i + 1}=VERTEX_POINT('',#${2 * i + 2});"
        }
        val file = StepFile.read("ISO-10303-21;DATA;${points.joinToString("")}ENDSEC;".encodeToByteArray())
        assertEquals(Place(-1.0, 0.0, -1.0) to Place(3.0, 2.0, 5.0), file.box())
        assertNull(StepFile.read("ISO-10303-21;DATA;#1=CARTESIAN_POINT('',(0.,0.,0.));ENDSEC;".encodeToByteArray()).box())
    }

    @Test
    fun remarksAndBrokenLinesDoNotMatter() {
        val text = "ISO-10303-21;\nHEADER;/* it's; */ENDSEC;\nDATA;\n" +
            "#1 = PRODUCT ( 'a;b''#1' ,\n\t'c' /* d */,'',( #2 ) );\n#2=X();\nENDSEC;\n"
        val read = StepFile.read(text.encodeToByteArray())
        assertEquals("PRODUCT('a;b''#1','c','',(#2))", read.text(1))
        assertEquals(listOf(1), read.all("PRODUCT"))
        assertFailsWith<StepError> { PartRoot.of(read) }
        for (wrong in listOf("", "solid", "ISO-10303-21;DATA;ENDSEC;")) {
            assertFailsWith<StepError>(wrong) { StepFile.read(wrong.encodeToByteArray()) }
        }
    }
}
