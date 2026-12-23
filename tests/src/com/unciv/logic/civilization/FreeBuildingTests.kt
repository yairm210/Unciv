@file:Suppress("UNUSED_VARIABLE")  // These are tests and the names serve readability

package com.unciv.logic.civilization

import com.unciv.models.stats.Stat
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class FreeBuildingTests {

    private val testGame = TestGame()

    @Before
    fun setup() {
        testGame.makeHexagonalMap(5)
    }

    @Test
    fun `a skipped city keeps its place even after another recipient is lost`() {
        val civ = testGame.addCiv()
        val other = testGame.addCiv()
        testGame.addCity(other, testGame.getTile(-2, -2))
        val cities = (0..4).map { testGame.addCity(civ, testGame.getTile(it, 1)) }
        val first = cities.first().cityConstructions
        first.addBuilding("Aqueduct")
        first.addBuilding("Monument")

        fun grant() {
            civ.civConstructions.addFreeBuildings(testGame.ruleset.buildings.getValue("Aqueduct"), 4)
            civ.civConstructions.addFreeStatBuildings(Stat.Culture, 4)
        }
        grant()
        Assert.assertTrue(civ.civConstructions.getFreeBuildingNames(cities.first()).isEmpty())
        Assert.assertTrue(cities[1].cityConstructions.isBuilt("Aqueduct"))
        Assert.assertTrue(cities[1].cityConstructions.isBuilt("Monument"))

        cities[1].moveToCiv(other)
        civ.tech.addTechnology("Drama and Poetry")
        grant()
        Assert.assertFalse(cities.last().cityConstructions.isBuilt("Aqueduct"))
        Assert.assertFalse(cities.last().cityConstructions.isBuilt("Monument"))
        Assert.assertTrue(first.isBuilt("Amphitheater"))
    }

    @Test
    fun `losing a recipient does not renew first four city grants`() {
        val civ = testGame.addCiv(
            "Provides a [Aqueduct] in your first [4] cities for free",
            "Provides the cheapest [Culture] building in your first [4] cities for free"
        )
        val other = testGame.addCiv()
        testGame.addCity(other, testGame.getTile(-2, -2))
        for (tech in testGame.ruleset.technologies.keys)
            civ.tech.addTechnology(tech)
        val cities = (0..4).map { testGame.addCity(civ, testGame.getTile(it, 1)) }
        for (city in cities.take(4)) {
            Assert.assertTrue(city.cityConstructions.isBuilt("Aqueduct"))
            Assert.assertTrue(city.cityConstructions.isBuilt("Monument"))
        }
        cities[1].moveToCiv(other)
        civ.civConstructions.startTurn()
        Assert.assertFalse(cities.last().cityConstructions.isBuilt("Aqueduct"))
        Assert.assertFalse(cities.last().cityConstructions.isBuilt("Monument"))
    }

    @Test
    fun `should only give cheapest stat building in set amount of cities`() {
        val civ = testGame.addCiv("Provides the cheapest [Culture] building in your first [4] cities for free")
        for (tech in testGame.ruleset.technologies.keys)
            civ.tech.addTechnology(tech)
        val capitalCity = testGame.addCity(civ, testGame.getTile(1,1))
        val city2 = testGame.addCity(civ, testGame.getTile(1,2))
        val city3 = testGame.addCity(civ, testGame.getTile(2,2))
        val city4 = testGame.addCity(civ, testGame.getTile(2,1))
        val city5 = testGame.addCity(civ, testGame.getTile(0,1))

        val numberOfMonuments = civ.cities.count { it.cityConstructions.isBuilt("Monument") }

        Assert.assertTrue(numberOfMonuments == 4)
    }

    @Test
    fun `should only give 1 stat building`() {
        val civ = testGame.addCiv("Provides the cheapest [Culture] building in your first [4] cities for free")
        for (tech in testGame.ruleset.technologies.keys)
            civ.tech.addTechnology(tech)
        val capitalCity = testGame.addCity(civ, testGame.getTile(1,1))

        Assert.assertTrue(capitalCity.cityConstructions.isBuilt("Monument"))
        Assert.assertFalse(capitalCity.cityConstructions.getBuiltBuildings().any { it.name != "Monument" && it.name != "Palace" })
    }

    @Test
    fun `should only give the specific building in set amount of cities`() {
        val civ = testGame.addCiv("Provides a [Monument] in your first [4] cities for free")
        for (tech in testGame.ruleset.technologies.keys)
            civ.tech.addTechnology(tech)
        val capitalCity = testGame.addCity(civ, testGame.getTile(1,1))
        val city2 = testGame.addCity(civ, testGame.getTile(1,2))
        val city3 = testGame.addCity(civ, testGame.getTile(2,2))
        val city4 = testGame.addCity(civ, testGame.getTile(2,1))
        val city5 = testGame.addCity(civ, testGame.getTile(0,1))

        val numberOfMonuments = civ.cities.count { it.cityConstructions.isBuilt("Monument") }

        Assert.assertTrue(numberOfMonuments == 4)
    }

    @Test
    fun `free specific buildings should ONLY give the specific building`() {
        val civ = testGame.addCiv("Provides a [Monument] in your first [4] cities for free")
        for (tech in testGame.ruleset.technologies.keys)
            civ.tech.addTechnology(tech)
        val capitalCity = testGame.addCity(civ, testGame.getTile(1,1))

        val numberOfMonuments = civ.cities.count { it.cityConstructions.isBuilt("Monument") }

        Assert.assertTrue(capitalCity.cityConstructions.isBuilt("Monument"))
        Assert.assertFalse(capitalCity.cityConstructions.getBuiltBuildings().any { it.name != "Monument" && it.name != "Palace" })
    }

    @Test
    fun `can give specific buildings in all cities`() {
        val civ = testGame.addCiv("Gain a free [Monument] [in all cities]")
        for (tech in testGame.ruleset.technologies.keys)
            civ.tech.addTechnology(tech)
        val capitalCity = testGame.addCity(civ, testGame.getTile(1,1))
        val city2 = testGame.addCity(civ, testGame.getTile(1,2))
        val city3 = testGame.addCity(civ, testGame.getTile(2,2))
        val city4 = testGame.addCity(civ, testGame.getTile(2,1))
        val city5 = testGame.addCity(civ, testGame.getTile(0,1))

        val numberOfMonuments = civ.cities.count { it.cityConstructions.isBuilt("Monument") }

        Assert.assertTrue(numberOfMonuments == 5)
    }
}
