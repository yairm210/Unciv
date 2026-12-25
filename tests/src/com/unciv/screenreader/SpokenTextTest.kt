package com.unciv.screenreader

import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.fonts.DiacriticSupport
import com.unciv.ui.components.fonts.Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class SpokenTextTest {
    @Before
    fun setUp() {
        TestGame() // for the language setting used by tr()
    }

    private fun check(expected: String, text: String) = assertEquals(expected, SpokenText.clean(text))

    @Test
    fun plainTextIsUnchanged() {
        check("Start new game", "Start new game")
        check("Do you want to exit the game?", "Do you want to exit the game?")
        check("", "  ")
    }

    @Test
    fun markupAndRulesetIconsAreRemoved() {
        check("Declare war!", "[#ff0000ff]Declare war![]")
        check("Warrior", "\uE123Warrior")
    }

    @Test
    fun languagesWithAFakeAlphabetAreSpokenInTheirRealOne() {
        val bangla = "বাংলা"
        DiacriticSupport.reset()
        try {
            val support = DiacriticSupport(true, '\u0980'..'\u09FF', "", "", "\u09CD")
            val displayed = support.remapDiacritics(bangla)
            assertNotEquals("This should test something", bangla, displayed)
            check(bangla, "\uE000$displayed")
            assertTrue(SpokenText.hasWords(displayed))
        } finally {
            DiacriticSupport.reset()
        }
    }

    @Test
    fun symbolsBecomeWords() {
        check("5 Gold", "5${Fonts.gold}")
        check("8 Strength, 2 Movement", "8${Fonts.strength}, 2${Fonts.movement}")
    }

    @Test
    fun symbolNextToItsNameIsNotSaidTwice() {
        check("Gold", "${Fonts.gold}Gold")
        check("+3 Gold", "+3 ${Fonts.gold}Gold")
    }

    @Test
    fun turnsAreCounted() {
        check("Pottery 5 turns", "Pottery 5${Fonts.turn}")
        check("Pottery 1 turn", "Pottery 1${Fonts.turn}")
        check("12 turns", "${Fonts.turn}12")
    }

    @Test
    fun separatorsBecomePausesWithoutPilingUp() {
        check("Rome, Greece", "Rome • Greece")
        check("Rome, Greece", "Rome, | Greece")
    }
}
