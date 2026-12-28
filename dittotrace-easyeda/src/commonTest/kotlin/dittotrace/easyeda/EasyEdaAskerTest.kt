package dittotrace.easyeda

import dittotrace.easyeda.EasyEdaAsker.Step
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EasyEdaAskerTest {
    private val asker = EasyEdaAsker()
    private val found = Answers.part(listOf("PAD~RECT~4000~3000~5~5~1~~1~0~~0~id"))
    private val day = 24 * 3600L

    @Test
    fun numbersAreThoseOfLcsc() {
        assertEquals("C901", EasyEda.numberIn(" c901 "))
        assertNull(EasyEda.numberIn("901"))
        assertNull(EasyEda.numberIn("C901/../x"))
        assertEquals("https://easyeda.com/api/products/C901/components", EasyEda.part("c901").address)
        assertFailsWith<IllegalArgumentException> { EasyEda.part("TV54") }
    }

    @Test
    fun aKeptAnswerNeedsNoCall() {
        val kept = KeptAnswer(found, 1000)
        assertIs<Step.Use>(asker.next("C901", kept, 1000 + 29 * day))
        assertIs<Step.Ask>(asker.next("C901", kept, 1000 + 30 * day))
    }

    @Test
    fun thatThereIsNothingIsAskedAgainTheNextDay() {
        val kept = KeptAnswer(Answers.NOTHING, 1000)
        assertEquals(Step.Use(EasyEdaAnswer.NotFound), asker.next("C901", kept, 1000 + day - 1))
        assertIs<Step.Ask>(asker.next("C901", kept, 1000 + day))
    }

    @Test
    fun anewAsksUnlessItWasJustAsked() {
        val kept = KeptAnswer(found, 1000)
        assertIs<Step.Use>(asker.next("C901", kept, 1030, isAnew = true))
        assertIs<Step.Ask>(asker.next("C901", kept, 1060, isAnew = true))
    }

    @Test
    fun oneCallAtATime() {
        assertIs<Step.Ask>(asker.next("C901", null, 1000))
        assertEquals(Step.Wait(60), asker.next("C902", null, 1000))
        assertIs<EasyEdaAnswer.Found>(asker.take(200, found, 1002))
        assertEquals(Step.Wait(1), asker.next("C902", null, 1002))
        assertIs<Step.Ask>(asker.next("C902", null, 1003))
        // A call that nothing is heard of holds up the next one for a minute.
        assertIs<Step.Ask>(asker.next("C903", null, 1063))
    }

    @Test
    fun refusalsMakeTheWaitLonger() {
        var now = 1000L
        val waits = List(8) {
            assertIs<Step.Ask>(asker.next("C901", null, now))
            assertTrue(!asker.take(429, "", now).isKept)
            assertIs<Step.Wait>(asker.next("C901", null, now)).seconds.also { now += it }
        }
        assertEquals(listOf<Long>(60, 120, 240, 480, 960, 1920, 3600, 3600), waits)
        asker.next("C901", null, now)
        asker.take(503, "", now, retryAfter = 9000)
        assertEquals(Step.Wait(9000), asker.next("C901", null, now))
    }

    @Test
    fun anOldAnswerIsBetterThanNone() {
        asker.next("C902", null, 40 * day)
        asker.take(null, "", 40 * day)
        val step = assertIs<Step.Use>(asker.next("C901", KeptAnswer(found, 0), 40 * day))
        assertTrue(step.isOld)
    }

    @Test
    fun whatIsNoAnswerIsNotKept() {
        assertEquals(EasyEdaAnswer.Refused(""), EasyEda.read("<html>"))
        assertEquals(EasyEdaAnswer.Refused("slow down"), EasyEda.read("""{"success": false, "code": 429, "message": "slow down"}"""))
        assertEquals(EasyEdaAnswer.NotFound, EasyEda.read("""{"success": true, "result": null}"""))
        assertTrue(!asker.answered(null, 1000))
        assertTrue(asker.answered(200, 1000))
    }
}
