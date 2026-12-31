package com.unciv.logic.automation.city

import com.unciv.logic.city.City
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.tile.RoadStatus
import com.unciv.models.ruleset.Building
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class ConstructionAutomationTest {
    private val testGame = TestGame()
    private lateinit var civ: Civilization
    private lateinit var capital: City
    private lateinit var secondCity: City
    private lateinit var tradeRouteBuilding: Building

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(4)
        civ = testGame.addCiv()
        civ.tech.addTechnology("The Wheel")
        for (y in 0..2) testGame.getTile(HexCoord(0, y)).roadStatus = RoadStatus.Road
        capital = testGame.addCity(civ, testGame.getTile(HexCoord.Zero))
        secondCity = testGame.addCity(civ, testGame.getTile(HexCoord(0, 2)))
        civ.cache.updateCitiesConnectedToCapital()

        // Issue #16336: a heavily weighted building the AI never built
        tradeRouteBuilding = testGame.createBuilding("[+200 Science] from each Trade Route", "[+10000]% weight to this choice for AI decisions")
        tradeRouteBuilding.cost = 40
        tradeRouteBuilding.maintenance = 1
    }

    /** [com.unciv.logic.city.CityConstructions.removeAll] lets the AI choose the next construction */
    private fun aiChoiceIn(city: City): String {
        city.cityConstructions.removeAll()
        return city.cityConstructions.currentConstructionName()
    }

    @Test
    fun `AI values stats from each trade route in a connected city`() {
        assertTrue(secondCity.isConnectedToCapital())
        assertEquals(tradeRouteBuilding.name, aiChoiceIn(secondCity))
    }

    @Test
    fun `AI values stats from each trade route in the capital when another city is connected`() {
        assertEquals(tradeRouteBuilding.name, aiChoiceIn(capital))
    }

    @Test
    fun `AI does not value stats from each trade route without trade routes`() {
        testGame.getTile(HexCoord(0, 1)).roadStatus = RoadStatus.None
        civ.cache.updateCitiesConnectedToCapital()
        assertFalse(secondCity.isConnectedToCapital())

        assertNotEquals(tradeRouteBuilding.name, aiChoiceIn(secondCity))
    }

    @Test
    fun `AI counts only the city's own trade route for an in this city version`() {
        val localBuilding = testGame.createBuilding("[+200 Science] from each Trade Route <in this city>", "[+10000]% weight to this choice for AI decisions")
        localBuilding.cost = 40
        localBuilding.maintenance = 1
        testGame.ruleset.buildings.remove(tradeRouteBuilding.name)

        assertEquals(localBuilding.name, aiChoiceIn(secondCity))
        assertNotEquals(localBuilding.name, aiChoiceIn(capital)) // The capital has no trade route of its own
    }

    @Test
    fun `AI checks the conditions of each city that gets the stats`() {
        // The capital never has a trade route, so this pays nothing anywhere
        val capitalOnlyBuilding = testGame.createBuilding("[+200 Science] from each Trade Route <in [Capital] cities>", "[+10000]% weight to this choice for AI decisions")
        capitalOnlyBuilding.cost = 40
        capitalOnlyBuilding.maintenance = 1
        testGame.ruleset.buildings.remove(tradeRouteBuilding.name)

        assertNotEquals(capitalOnlyBuilding.name, aiChoiceIn(capital))
    }

    @Test
    fun `AI applies the for every multiplier of each city that gets the stats`() {
        val perTurnBuilding = testGame.createBuilding("[+200 Science] from each Trade Route <for every [turns]>", "[+10000]% weight to this choice for AI decisions")
        perTurnBuilding.cost = 40
        perTurnBuilding.maintenance = 1
        testGame.ruleset.buildings.remove(tradeRouteBuilding.name)

        assertEquals(0, testGame.gameInfo.turns)
        assertNotEquals(perTurnBuilding.name, aiChoiceIn(secondCity)) // Pays nothing on turn 0

        testGame.gameInfo.turns = 10
        assertEquals(perTurnBuilding.name, aiChoiceIn(secondCity))
    }
}
