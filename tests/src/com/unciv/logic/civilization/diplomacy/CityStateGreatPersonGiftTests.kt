package com.unciv.logic.civilization.diplomacy

import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class CityStateGreatPersonGiftTests {
    @Test
    fun `landlocked civ is not gifted a water Great Person`() {
        val game = TestGame()
        game.makeHexagonalMap(4)
        game.ruleset.units.entries.removeIf {
            it.value.isGreatPerson && it.key !in setOf("Great Admiral", "Great Engineer")
        }

        val patron = game.addCiv()
        val cityState = game.addCiv(cityStateType = "Cultured")
        game.addCity(patron, game.getTile(0, 0))
        game.addCity(cityState, game.getTile(3, 0))
        cityState.diplomacyFunctions.makeCivilizationsMeet(patron)

        cityState.cityStateFunctions.giveGreatPersonToPatron(patron)

        val gifted = patron.units.getCivUnits().single()
        assertEquals("Great Engineer", gifted.name)
    }

    @Test
    fun `water Great Person gift spawns at a coastal city even when a landlocked city is closer`() {
        val game = TestGame()
        game.makeHexagonalMap(6)
        game.ruleset.units.entries.removeIf {
            it.value.isGreatPerson && it.key != "Great Admiral"
        }

        // Make (-3, 0) coastal by turning its neighbor (-4, 0) into Coast
        val coastTile = game.getTile(-4, 0)
        coastTile.baseTerrain = "Coast"
        coastTile.setTransients()

        val patron = game.addCiv()
        val cityState = game.addCiv(cityStateType = "Cultured")
        game.addCity(patron, game.getTile(0, 0)) // closer to CS, landlocked
        val coastalCity = game.addCity(patron, game.getTile(-3, 0)) // farther from CS, coastal
        game.addCity(cityState, game.getTile(4, 0))
        cityState.diplomacyFunctions.makeCivilizationsMeet(patron)

        assertTrue(coastalCity.isNaval())
        cityState.cityStateFunctions.giveGreatPersonToPatron(patron)

        val admiral = patron.units.getCivUnits().single()
        assertEquals("Great Admiral", admiral.name)
        assertEquals(coastalCity.getCenterTile(), admiral.getTile())
    }
}
