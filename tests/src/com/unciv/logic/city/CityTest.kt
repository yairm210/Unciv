package com.unciv.logic.city

import com.unciv.Constants
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.map.HexCoord
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class CityTest {
    private lateinit var testCiv: Civilization
    private lateinit var capitalCity: City

    private val testGame = TestGame()

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(4)
        testCiv = testGame.addCiv()
        capitalCity = testGame.addCity(testCiv, testGame.getTile(HexCoord.Zero))
    }

    @Test
    fun `should not destroy city when it's an original capital`() {
        // when
        capitalCity.destroyCity()

        // then
        assertTrue(testCiv.cities.contains(capitalCity))
    }

    @Test
    fun `should destroy city when it's not original capital`() {
        // given
        val nonCapitalCity = testGame.addCity(testCiv, testGame.getTile(1,1))

        // when
        nonCapitalCity.destroyCity()

        // then
        assertTrue(testCiv.cities.contains(capitalCity))
        assertFalse(testCiv.cities.contains(nonCapitalCity))
    }

    @Test
    fun `should move capital when destroyed`() {
        // given
        val nonCapitalCity = testGame.addCity(testCiv, testGame.getTile(1,1))
        nonCapitalCity.name = "Not capital"

        // when
        capitalCity.destroyCity(overrideSafeties = true)

        // then
        assertFalse(testCiv.cities.contains(capitalCity))
        assertTrue(testCiv.cities[0].isCapital())
        assertEquals("Not capital", testCiv.cities[0].name)
    }

    @Test
    fun `should set terrain as city ruin when city is destroyed`() {
        // when
        capitalCity.destroyCity(overrideSafeties = true)

        // then
        assertEquals("City ruins", testGame.getTile(HexCoord.Zero).improvement)
    }

    @Test
    fun `should sell building`() {
        // given
        val expectedMonumentSellingGoldGain = 4
        capitalCity.cityConstructions.addBuilding("Monument")

        // when
        capitalCity.sellBuilding("Monument")

        // then
        assertEquals(expectedMonumentSellingGoldGain, testCiv.gold)
    }

    @Test
    fun `should sell only one building per turn`() {
        // given
        capitalCity.cityConstructions.addBuilding("Monument")

        // when
        capitalCity.sellBuilding("Monument")

        // then
        assertTrue(capitalCity.hasSoldBuildingThisTurn)
    }

    @Test
    fun `should mark selected owned tile when queueing CreatesOneImprovement building`() {
        val farm = testGame.ruleset.tileImprovements["Farm"]!!
        testCiv.tech.techsResearched.add(farm.techRequired!!)
        val building = createFarmPlacingBuilding()
        val targetTile = testGame.setTileTerrain(HexCoord(1, 0), Constants.grassland)

        capitalCity.cityConstructions.addToQueue(building, tile = targetTile)

        assertTrue(capitalCity.cityConstructions.isBeingConstructedOrEnqueued(building.name))
        assertTrue(targetTile.isMarkedForCreatesOneImprovement("Farm"))
    }

    @Test
    fun `should require selected tile when queueing CreatesOneImprovement building`() {
        val building = createFarmPlacingBuilding()

        try {
            capitalCity.cityConstructions.addToQueue(building)
            fail("Expected queueing a CreatesOneImprovement building without a tile to fail")
        } catch (ex: IllegalArgumentException) {
            assertTrue(ex.message!!.contains("target tile"))
        }

        assertFalse(capitalCity.cityConstructions.isBeingConstructedOrEnqueued(building.name))
    }

    @Test
    fun `should fail loudly when marking CreatesOneImprovement tile owned by another city`() {
        val secondCity = testGame.addCity(testCiv, testGame.getTile(0, 2))
        val targetTile = testGame.setTileTerrain(HexCoord(0, 1), Constants.grassland)
        val farm = testGame.ruleset.tileImprovements["Farm"]!!

        assertEquals(capitalCity, targetTile.getCity())
        assertFalse(secondCity.cityConstructions.canPlaceCreateOneImprovementOn(farm, targetTile))

        try {
            secondCity.cityConstructions.tryPlaceCreateOneImprovementMarker(farm, targetTile)
            fail("Expected marking another city's tile to fail")
        } catch (ex: IllegalStateException) {
            assertTrue(ex.message!!.contains("tile is owned by"))
        }

        assertEquals(capitalCity, targetTile.getCity())
        assertFalse(targetTile.isMarkedForCreatesOneImprovement())
    }

    @Test
    fun `should clear marker when removing CreatesOneImprovement building from queue`() {
        val farm = testGame.ruleset.tileImprovements["Farm"]!!
        testCiv.tech.techsResearched.add(farm.techRequired!!)
        val building = createFarmPlacingBuilding()
        val targetTile = testGame.setTileTerrain(HexCoord(1, 0), Constants.grassland)
        capitalCity.cityConstructions.addToQueue(building, tile = targetTile)

        capitalCity.cityConstructions.removeFromQueue(0, false)

        assertFalse(targetTile.isMarkedForCreatesOneImprovement())
        assertFalse(capitalCity.cityConstructions.isBeingConstructedOrEnqueued(building.name))
    }

    @Test
    fun `should not mark CreatesOneImprovement tile outside city range`() {
        val secondCity = testGame.addCity(testCiv, testGame.getTile(0, 2))
        val targetTile = testGame.setTileTerrain(HexCoord(0, -4), Constants.grassland)
        val farm = testGame.ruleset.tileImprovements["Farm"]!!
        secondCity.expansion.takeOwnership(targetTile)

        val markerPlaced = secondCity.cityConstructions.tryPlaceCreateOneImprovementMarker(farm, targetTile)

        assertFalse(markerPlaced)
        assertEquals(secondCity, targetTile.getCity())
        assertFalse(targetTile.isMarkedForCreatesOneImprovement())
    }

    @Test
    fun `should complete CreatesOneImprovement purchase on owned tile`() {
        testGame.gameInfo.gameParameters.godMode = true
        val secondCity = testGame.addCity(testCiv, testGame.getTile(0, 2))
        val targetTile = testGame.setTileTerrain(HexCoord(0, 3), Constants.grassland)
        val building = createFarmPlacingBuilding()

        val purchased = secondCity.cityConstructions.purchaseConstruction(
            building,
            queuePosition = -1,
            autoChooseNextConstruction = false,
            tile = targetTile
        )

        assertTrue(purchased)
        assertTrue(secondCity.cityConstructions.isBuilt(building.name))
        assertEquals(secondCity, targetTile.getCity())
        assertEquals("Farm", targetTile.improvement)
        assertFalse(targetTile.isMarkedForCreatesOneImprovement())
    }

    private fun createFarmPlacingBuilding() =
        testGame.createBuilding("Creates a [Farm] improvement on a specific tile")


    @Test
    fun `tile yielding without population helps the closest city in range when its owning city can't reach it`() {
        testGame.makeHexagonalMap(8)
        val civ = testGame.addCiv()
        val farCity = testGame.addCity(civ, testGame.getTile(-4, 0))
        val fountain = testGame.setTileTerrain(HexCoord(0, 0), "Fountain of Youth")
        farCity.expansion.takeOwnership(fountain)
        farCity.cityStats.update()
        assertEquals("Out of range", 0f, farCity.cityStats.statsFromTiles.happiness, 0.01f)

        val fartherCity = testGame.addCity(civ, testGame.getTile(0, 3))
        val closestCity = testGame.addCity(civ, testGame.getTile(2, 0))
        assertEquals("Claimed tile stays with the far city", farCity, fountain.owningCity)
        for (city in civ.cities) city.cityStats.update()

        assertEquals(0f, farCity.cityStats.statsFromTiles.happiness, 0.01f)
        assertEquals(0f, fartherCity.cityStats.statsFromTiles.happiness, 0.01f)
        assertEquals(10f, closestCity.cityStats.statsFromTiles.happiness, 0.01f)
    }

    @Test
    fun `tile yielding without population only helps its owning city when in range of it`() {
        testGame.makeHexagonalMap(8)
        val civ = testGame.addCiv()
        val owningCity = testGame.addCity(civ, testGame.getTile(-3, 0))
        val fountain = testGame.setTileTerrain(HexCoord(0, 0), "Fountain of Youth")
        owningCity.expansion.takeOwnership(fountain)
        val closerCity = testGame.addCity(civ, testGame.getTile(2, 0))
        for (city in civ.cities) city.cityStats.update()

        assertEquals(10f, owningCity.cityStats.statsFromTiles.happiness, 0.01f)
        assertEquals(0f, closerCity.cityStats.statsFromTiles.happiness, 0.01f)
    }

    @Test
    fun `tile yielding without population does not help another civ's city`() {
        testGame.makeHexagonalMap(8)
        val civ = testGame.addCiv()
        val farCity = testGame.addCity(civ, testGame.getTile(-4, 0))
        val fountain = testGame.setTileTerrain(HexCoord(0, 0), "Fountain of Youth")
        farCity.expansion.takeOwnership(fountain)
        val otherCity = testGame.addCity(testGame.addCiv(), testGame.getTile(2, 0))
        otherCity.cityStats.update()

        assertEquals(0f, otherCity.cityStats.statsFromTiles.happiness, 0.01f)
    }
}
