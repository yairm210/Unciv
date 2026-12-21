@file:Suppress("UNUSED_VARIABLE")  // These are tests and the names serve readability

package com.unciv.logic.civilization

import com.badlogic.gdx.utils.JsonReader
import com.badlogic.gdx.utils.JsonWriter
import com.unciv.json.json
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
    fun `legacy grants retain city order when earlier cities had the building`() {
        val civ = testGame.addCiv()
        val cities = (0..2).map { testGame.addCity(civ, testGame.getTile(it, 1)) }
        val aqueduct = testGame.ruleset.buildings.getValue("Aqueduct")
        for (city in cities.take(2)) city.cityConstructions.addBuilding(aqueduct)
        civ.civConstructions.addFreeBuildings(aqueduct, 3)

        val save = JsonReader().parse(json().toJson(civ.civConstructions))
        save.remove("firstCitySlots")
        civ.civConstructions = json().fromJson(CivConstructions::class.java, save.toJson(JsonWriter.OutputType.json))
        civ.civConstructions.setTransients(civ)
        civ.civConstructions.addFreeBuildings(aqueduct, 3)
        cities[1].cityConstructions.removeBuilding(aqueduct)
        civ.civConstructions.addFreeBuildings(aqueduct, 2)
        Assert.assertTrue(cities[1].cityConstructions.isBuilt("Aqueduct"))
    }

    @Test
    fun `a reduced allowance excludes later slots even when earlier ones are deferred`() {
        val civ = testGame.addCiv()
        val cities = (0..2).map { testGame.addCity(civ, testGame.getTile(it, 1)) }
        val aqueduct = testGame.ruleset.buildings.getValue("Aqueduct")
        for (city in cities.drop(1)) city.cityConstructions.addBuilding(aqueduct)
        civ.civConstructions.addFreeBuildings(aqueduct, 3)
        cities[2].cityConstructions.removeBuilding(aqueduct)
        civ.civConstructions.addFreeBuildings(aqueduct, 2)
        Assert.assertFalse(cities[2].cityConstructions.isBuilt("Aqueduct"))
        cities[1].cityConstructions.removeBuilding(aqueduct)
        civ.civConstructions.addFreeBuildings(aqueduct, 2)
        Assert.assertTrue(cities[1].cityConstructions.isBuilt("Aqueduct"))
    }

    @Test
    fun `deferred grants respect a reduced allowance`() {
        val civ = testGame.addCiv()
        val cities = (0..2).map { testGame.addCity(civ, testGame.getTile(it, 1)) }
        for (city in cities.take(2)) city.cityConstructions.addBuilding("Monument")
        civ.civConstructions.addFreeStatBuildings(Stat.Culture, 3)
        Assert.assertTrue(cities.last().cityConstructions.isBuilt("Monument"))

        civ.tech.addTechnology("Drama and Poetry")
        civ.civConstructions.addFreeStatBuildings(Stat.Culture, 2)
        Assert.assertEquals(1, cities.count { it.cityConstructions.isBuilt("Amphitheater") })
    }

    @Test
    fun `a returning city keeps its deferred grant even when last in the list`() {
        val civ = testGame.addCiv()
        val other = testGame.addCiv()
        testGame.addCity(other, testGame.getTile(-2, -2))
        val cities = (0..2).map { testGame.addCity(civ, testGame.getTile(it, 1)) }
        cities[1].cityConstructions.addBuilding("Monument")
        civ.civConstructions.addFreeStatBuildings(Stat.Culture, 2)
        cities[1].moveToCiv(other)
        cities[1].moveToCiv(civ)
        Assert.assertSame(cities[1], civ.cities.last())
        civ.tech.addTechnology("Drama and Poetry")
        civ.civConstructions.addFreeStatBuildings(Stat.Culture, 2)
        Assert.assertTrue(cities[1].cityConstructions.isBuilt("Amphitheater"))
        Assert.assertFalse(cities[2].cityConstructions.isBuilt("Monument"))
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

        val saved = json().toJson(civ.civConstructions.clone())
        civ.civConstructions = json().fromJson(CivConstructions::class.java, saved)
        civ.civConstructions.setTransients(civ)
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
