package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextScaleTest {
    @Test
    fun theStepsRunFromNinetyToOneFiftyAndHoldTheDefault() {
        assertEquals(listOf(90, 100, 110, 125, 150), TextScale.STEPS)
        assertTrue(TextScale.DEFAULT in TextScale.STEPS)
        assertEquals(100, TextScale.DEFAULT)
    }

    @Test
    fun aStoredValueThatIsNotAStepReadsAsTheDefault() {
        assertEquals(125, TextScale.fromStored(125))
        assertEquals(100, TextScale.fromStored(null))
        assertEquals(100, TextScale.fromStored(137))
        assertEquals(100, TextScale.fromStored(0))
    }

    @Test
    fun simpleModeKeepsThePhonesOwnSize() {
        assertEquals(100, TextScale.effectivePercent(advancedMode = false, percent = 150))
        assertEquals(150, TextScale.effectivePercent(advancedMode = true, percent = 150))
    }

    @Test
    fun theFactorIsThePercentAsAMultiplier() {
        assertEquals(1.25f, TextScale.factor(125))
        assertEquals(0.9f, TextScale.factor(90))
    }
}
