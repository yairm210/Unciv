package com.unciv.logic.civilization

import com.unciv.logic.map.HexCoord
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class EspionageTests {
    private val testGame = TestGame()

    val civA = testGame.addCiv()
    val civB = testGame.addCiv()
    @Before
    fun setup() {
        testGame.gameInfo.gameParameters.espionageEnabled = true
        civA.diplomacyFunctions.makeCivilizationsMeet(civB)
        testGame.makeHexagonalMap(3)
    }

    @Test
    fun `Espionage manager add spy`() {
        val espionageManagerA = civA.espionageManager
        assertEquals(0, espionageManagerA.spyList.size)
        espionageManagerA.addSpy()
        assertEquals(1, espionageManagerA.spyList.size)
    }

    @Test
    fun `Espionage check spy effectiveness reduction unique`() {
        val espionageManagerA = civA.espionageManager
        val spy = espionageManagerA.addSpy()
        val city = civB.addCity(HexCoord(1,1))
        spy.moveTo(city)
        assertEquals(1.0, spy.getEfficiencyModifier(), 0.1)
        city.cityConstructions.addBuilding("Constabulary")
        assertEquals(0.75, spy.getEfficiencyModifier(), 0.1)
    }

    @Test
    fun `Spy effectiveness can't go below zero`() {
        val espionageManagerA = civA.espionageManager
        val spy = espionageManagerA.addSpy()
        val city = civB.addCity(HexCoord(1,1))
        spy.moveTo(city)
        city.cityConstructions.addBuilding("Constabulary")
        city.cityConstructions.addBuilding("Police Station")
        city.cityConstructions.addBuilding("National Intelligence Agency")
        city.cityConstructions.addBuilding("Great Firewall")
        assertTrue(spy.getEfficiencyModifier() >= 0)
    }

    @Test
    fun `Coup requires an existing ally and swaps influence on success`() {
        val civC = testGame.addCiv()
        val cityState = testGame.addCiv(cityStateType = "Cultured")
        val csCity = testGame.addCity(cityState, testGame.getTile(HexCoord.Zero))
        testGame.addCity(civA, testGame.getTile(HexCoord(3, 0)))
        testGame.addCity(civB, testGame.getTile(HexCoord(-3, 0)))
        testGame.addCity(civC, testGame.getTile(HexCoord(0, 3)))
        for (civ in listOf(civA, civB, civC)) civ.diplomacyFunctions.makeCivilizationsMeet(cityState)

        val spy = civA.espionageManager.addSpy()
        spy.moveTo(csCity)
        spy.setAction(com.unciv.models.SpyAction.RiggingElections, 10)
        org.junit.Assert.assertFalse(spy.canDoCoup())

        cityState.getDiplomacyManager(civA)!!.setInfluence(75f)
        cityState.getDiplomacyManager(civB)!!.setInfluence(191f)
        cityState.getDiplomacyManager(civC)!!.setInfluence(10f)
        cityState.cityStateFunctions.updateAllyCivForCityState()
        assertEquals(civB, cityState.allyCiv)
        assertTrue(spy.canDoCoup())

        com.unciv.models.Spy.applyCoupSuccessInfluence(cityState, civA)

        assertEquals(191f, cityState.getDiplomacyManager(civA)!!.getInfluence(), 0.01f)
        assertEquals(55f, cityState.getDiplomacyManager(civB)!!.getInfluence(), 0.01f)
        assertEquals(0f, cityState.getDiplomacyManager(civC)!!.getInfluence(), 0.01f)
        assertEquals(civA, cityState.allyCiv)
    }

}
