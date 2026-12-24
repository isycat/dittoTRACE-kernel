package dittotrace.barcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The expected codes were made by zint 2.13, the library KiCad draws them with. */
class CodesTest {
    private fun rows(code: Code): String {
        val modules = assertIs<Modules>(code)
        return (0 until modules.height).joinToString("\n") { y ->
            (0 until modules.width).joinToString("") { x -> if (modules.isDark(x, y)) "#" else "." }
        }
    }

    private fun assertRows(expected: String, code: Code) = assertEquals(expected.trimIndent(), rows(code))

    /** Compares codes too large to write down by the hash of their rows. */
    private fun assertHash(expected: Int, code: Code) = assertEquals(expected, rows(code).hashCode())

    @Test
    fun drawsDigitsAsQrCode() = assertRows(
        """
            #######..#.##.#######
            #.....#..####.#.....#
            #.###.#.#.....#.###.#
            #.###.#.##....#.###.#
            #.###.#.#.###.#.###.#
            #.....#.#...#.#.....#
            #######.#.#.#.#######
            ........#..##........
            #.#####..#..#.#####..
            ...#.#.##.#.#..#.##..
            ..#...##.#.#.#..#####
            ....#....#.....####..
            ...######..#.#..#....
            ........#.#####..##..
            #######..##.#.##.....
            #.....#.#.#####...#.#
            #.###.#.#...#..#.##..
            #.###.#.##..#..#.....
            #.###.#.#.##.#..#.#..
            #.....#........##.##.
            #######.####.#..#.#..
        """,
        qrCode("01234567", Redundancy.MEDIUM),
    )

    @Test
    fun drawsDigitsAsMicroQrCode() = assertRows(
        """
            #######.#.#.#
            #.....#.###.#
            #.###.#..##.#
            #.###.#..####
            #.###.#.###..
            #.....#.#...#
            #######..####
            .........##..
            ##.#....#...#
            .##.#.#.#.#.#
            ###..#######.
            ...#.#....##.
            ###.#..##.###
        """,
        microQrCode("01234567", Redundancy.LOW),
    )

    @Test
    fun drawsDigitsAsDataMatrix() = assertRows(
        """
            #.#.#.#.#.
            ##..#.##.#
            ##.....#..
            ##...###.#
            ##....#...
            #.....####
            ###.##....
            ####.##..#
            #..###.#..
            ##########
        """,
        dataMatrixCode("123456"),
    )

    @Test
    fun drawsCode39() = assertRows(
        """
            #..#.##.##.#.##.#.#.#..##.#..#.#.##.##.#.#..#.##.##.#..#.##.##.#
        """,
        code39("k-7"),
    )

    @Test
    fun drawsCode128() = assertRows(
        """
            ##.#..#....###.###.##.#...#...##.#...#.##...##.##..##..#.###.####.#.##..###..#...#.##...###...#.##.##...##.##.##...###.#.##
        """,
        code128("PCB 123456"),
    )

    @Test
    fun drawsQrCodesOfAllModes() {
        assertHash(844063944, qrCode("ABC-123 xyz", Redundancy.LOW))
        assertHash(690547102, qrCode("Größe 5 µm", Redundancy.MEDIUM))
        assertHash(-1095411576, qrCode("漢字", Redundancy.QUARTER))
        assertHash(-2007161191, qrCode("PART NO. 000123456789 REV B", Redundancy.HIGH))
    }

    @Test
    fun drawsLargeQrCodes() {
        assertHash(370443278, qrCode("Rev 3, 2026-12-24, ".repeat(12), Redundancy.LOW))
        assertHash(-822224901, qrCode("Rev 3, 2026-12-24, ".repeat(40), Redundancy.HIGH))
        assertHash(1363587242, qrCode("Rev 3, 2026-12-24, ".repeat(140), Redundancy.LOW))
    }

    @Test
    fun drawsMicroQrCodesOfAllSizes() {
        assertHash(-1189271964, microQrCode("7", Redundancy.LOW))
        assertHash(-1350450496, microQrCode("A1", Redundancy.MEDIUM))
        assertHash(-405457081, microQrCode("a-10", Redundancy.MEDIUM))
        assertHash(-992003989, microQrCode("é5", Redundancy.QUARTER))
        assertHash(1731500986, microQrCode("0123456789 rev b", Redundancy.LOW))
    }

    @Test
    fun drawsDataMatrixCodesOfAllModes() {
        assertHash(211835677, dataMatrixCode("PCB12345ABCDEFGHIJ"))
        assertHash(1585144101, dataMatrixCode("abcdef ghijkl 42"))
        assertHash(771059996, dataMatrixCode("ABC*DEF>123*ABC"))
        assertHash(981029531, dataMatrixCode("A.B.C.D/E/F!!"))
        assertHash(1545304103, dataMatrixCode("Größe 5 µm"))
        assertHash(183974410, dataMatrixCode("ÀÉÎ漢字漢字漢字"))
        assertHash(-881775949, dataMatrixCode("aA1"))
    }

    @Test
    fun drawsLargeDataMatrixCodes() {
        assertHash(-180610146, dataMatrixCode("Rev 3, 2026-12-24, ".repeat(6)))
        assertHash(-484561192, dataMatrixCode("Rev 3, 2026-12-24, ".repeat(20)))
        assertHash(-428238569, dataMatrixCode("Rev 3, 2026-12-24, ".repeat(60)))
        assertHash(-1455910200, dataMatrixCode("é".repeat(300)))
    }

    @Test
    fun writesFramesOfDataMatrixTextsAsOneByte() = assertHash(-393324187, dataMatrixCode("[)>\u001e05\u001dABC12\u001e\u0004"))

    @Test
    fun movesBetweenTheSetsOfCode128() {
        assertHash(-1421828646, code128("12345"))
        assertHash(1709591414, code128("Ab\u0001c"))
        assertHash(-2027717598, code128("é1"))
        assertHash(-1993816874, code128("ÀÉÎÏÐ12ab34567"))
    }

    @Test
    fun refusesWhatACodeHasNoSignsFor() {
        assertEquals(Code.Refused(Code.Reason.WRONG_CHARACTER), code39("a_b"))
        assertEquals(Code.Refused(Code.Reason.WRONG_CHARACTER), code128("漢"))
        assertEquals(Code.Refused(Code.Reason.WRONG_CHARACTER), microQrCode("漢", Redundancy.LOW))
    }

    @Test
    fun refusesEmptyAndLongTexts() {
        val makers = listOf<(String) -> Code>(
            ::code39,
            ::code128,
            { qrCode(it, Redundancy.HIGH) },
            { microQrCode(it, Redundancy.LOW) },
            ::dataMatrixCode,
        )
        for (make in makers) {
            assertEquals(Code.Refused(Code.Reason.EMPTY), make(""))
            assertEquals(Code.Refused(Code.Reason.TOO_LONG), make("A".repeat(3000)))
        }
    }

    @Test
    fun goesOverRunsOfDarkModules() {
        val runs = mutableListOf<Triple<Int, Int, Int>>()
        val modules = Modules(5, 2)
        for ((x, y) in listOf(1 to 0, 2 to 0, 4 to 1)) modules[x, y] = true
        modules.forEachRun { x, y, length -> runs += Triple(x, y, length) }
        assertEquals(listOf(Triple(1, 0, 2), Triple(4, 1, 1)), runs)
    }
}
