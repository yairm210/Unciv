@file:Suppress("UNUSED_VARIABLE")  // These are tests and the names serve readability

package com.unciv.logic.civilization

import com.unciv.logic.map.tile.RoadStatus
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class CityMovingTests {

    private lateinit var civInfo: Civilization
    private lateinit var enemy: Civilization
    private var testGame = TestGame()

    @Before
    fun initTheWorld() {
        testGame.makeHexagonalMap(5) // enough space for lots of cities
        civInfo = testGame.addCiv()
        enemy = testGame.addCiv()

        // Required for enemy to utilize roads
        for (tech in testGame.ruleset.technologies.keys)
            enemy.tech.addTechnology(tech)

        for (tech in testGame.ruleset.technologies.keys)
            civInfo.tech.addTechnology(tech)

        civInfo.diplomacyFunctions.makeCivilizationsMeet(enemy)
        civInfo.getDiplomacyManager(enemy)!!.declareWar()
    }

    @Test
    fun moveOtherCityToUs() {
        val ourCapital = testGame.addCity(civInfo, testGame.tileMap[2,2])
        val theirCapital = testGame.addCity(enemy, testGame.tileMap[-2,-2])
        val theirOtherCity = testGame.addCity(enemy, testGame.tileMap[-2, 2])

        theirOtherCity.moveToCiv(civInfo)
        Assert.assertTrue(!theirOtherCity.isCapital())
        Assert.assertTrue(theirOtherCity.civ == civInfo)
    }

    @Test
    fun moveCapitalToUs() {
        val ourCapital = testGame.addCity(civInfo, testGame.tileMap[2,2])
        val theirCapital = testGame.addCity(enemy, testGame.tileMap[-2,-2])
        val theirOtherCity = testGame.addCity(enemy, testGame.tileMap[-2, 2])

        for (i in listOf(-1,0,1)) {
            val tile = testGame.tileMap[-2, i]
            tile.roadStatus = RoadStatus.Road
        }
        enemy.cache.updateCitiesConnectedToCapital()
        Assert.assertTrue(theirOtherCity.isConnectedToCapital())

        theirCapital.moveToCiv(civInfo)
        Assert.assertTrue(theirOtherCity.isCapital())
        Assert.assertTrue(!theirCapital.isCapital())
        Assert.assertTrue(theirCapital.civ == civInfo)
    }

    @Test
    fun moveCapitalToUsWhenWeHaveNoCities() {
        val theirCapital = testGame.addCity(enemy, testGame.tileMap[-2,-2])
        val theirOtherCity = testGame.addCity(enemy, testGame.tileMap[-2, 2])

        for (i in listOf(-1,0,1)) {
            val tile = testGame.tileMap[-2, i]
            tile.roadStatus = RoadStatus.Road
        }
        enemy.cache.updateCitiesConnectedToCapital()
        Assert.assertTrue(theirOtherCity.isConnectedToCapital())

        theirCapital.moveToCiv(civInfo)
        Assert.assertTrue(theirOtherCity.isCapital())
        Assert.assertTrue(theirOtherCity.civ == enemy)
        Assert.assertTrue(theirCapital.isCapital())
        Assert.assertTrue(theirCapital.civ == civInfo)
    }

    @Test
    fun moveNonCapitalToUsWhenWeHaveNoCities() {
        val theirCapital = testGame.addCity(enemy, testGame.tileMap[-2,-2])
        val theirOtherCity = testGame.addCity(enemy, testGame.tileMap[-2, 2])

        for (i in listOf(-1,0,1)) {
            val tile = testGame.tileMap[-2, i]
            tile.roadStatus = RoadStatus.Road
        }
        enemy.cache.updateCitiesConnectedToCapital()
        Assert.assertTrue(theirOtherCity.isConnectedToCapital())

        theirOtherCity.moveToCiv(civInfo)
        Assert.assertTrue(theirOtherCity.isCapital())
        Assert.assertTrue(theirCapital.isCapital())
        Assert.assertTrue(theirOtherCity.civ == civInfo)
    }

    @Test
    fun moveTheirOnlyCityToUsWhenWeHaveNoCities() {
        val theirCapital = testGame.addCity(enemy, testGame.tileMap[-2,-2])
        enemy.cache.updateCitiesConnectedToCapital()

        theirCapital.moveToCiv(civInfo)
        Assert.assertTrue(theirCapital.isCapital())
        Assert.assertTrue(theirCapital.civ == civInfo)
    }

    @Test
    fun moveTheirCityToUsWhenTheyHaveResources() {
        val theirCapital = testGame.addCity(enemy, testGame.tileMap[2,0])

        theirCapital.getCenterTile().setTileResource("Salt")
        theirCapital.getCenterTile().resourceAmount = 1

        val resourceTile = testGame.tileMap[0,1]
        resourceTile.setTileResource("Iron")
        resourceTile.resourceAmount = 3
        resourceTile.setImprovement("Mine")
        theirCapital.expansion.takeOwnership(resourceTile)

        theirCapital.moveToCiv(civInfo)
        Assert.assertTrue(theirCapital.isCapital())
        Assert.assertTrue(theirCapital.civ == civInfo)
        Assert.assertTrue(civInfo.hasResource("Salt"))
        Assert.assertEquals(civInfo.getResourceAmount("Iron"), 3)
    }

    @Test
    fun liberatingResurrectedCivDoesNotDuplicatePalaceOrUseLiberatorIndicator() {
        val founder = testGame.addCiv()
        val liberator = testGame.addCiv()
        val liberatorPalace = testGame.createBuilding("Indicates the capital city").apply {
            replaces = "Palace"
            uniqueTo = liberator.civName
        }

        val city = testGame.addCity(founder, testGame.tileMap[0, 0])
        testGame.addCity(enemy, testGame.tileMap[4, 0])
        testGame.addCity(liberator, testGame.tileMap[-4, 0])

        founder.diplomacyFunctions.makeCivilizationsMeet(enemy)
        founder.diplomacyFunctions.makeCivilizationsMeet(liberator)
        enemy.diplomacyFunctions.makeCivilizationsMeet(liberator)

        city.moveToCiv(enemy)
        Assert.assertTrue(founder.cities.isEmpty())

        city.liberateCity(liberator)
        Assert.assertEquals(1, founder.cities.size)
        Assert.assertTrue(city.isCapital())
        val indicators = city.cityConstructions.getBuiltBuildings().filter {
            it.hasUnique(com.unciv.models.ruleset.unique.UniqueType.IndicatesCapital, city.state)
        }.toList()
        Assert.assertEquals(listOf("Palace"), indicators.map { it.name })
        Assert.assertFalse(city.cityConstructions.isBuilt(liberatorPalace.name))
    }

    @Test
    fun moveCapitalToWithNullOldCapitalRemovesPreviousPalace() {
        val first = testGame.addCity(civInfo, testGame.tileMap[0, 0])
        val second = testGame.addCity(civInfo, testGame.tileMap[3, 0])

        civInfo.moveCapitalTo(second, null)
        Assert.assertEquals(listOf(second), civInfo.cities.filter { it.isCapital() })
        Assert.assertFalse(first.cityConstructions.isBuilt("Palace"))
        Assert.assertTrue(second.cityConstructions.isBuilt("Palace"))
    }

    @Test
    fun addingDuplicateCapitalIndicatorThrows() {
        val first = testGame.addCity(civInfo, testGame.tileMap[0, 0])
        val second = testGame.addCity(civInfo, testGame.tileMap[3, 0])

        Assert.assertThrows(IllegalStateException::class.java) {
            first.cityConstructions.addBuilding("Palace")
        }
        Assert.assertThrows(IllegalStateException::class.java) {
            second.cityConstructions.addBuilding("Palace")
        }
    }
}
