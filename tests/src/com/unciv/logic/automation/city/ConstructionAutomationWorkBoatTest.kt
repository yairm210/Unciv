package com.unciv.logic.automation.city

import com.unciv.Constants
import com.unciv.logic.civilization.Civilization
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
internal class ConstructionAutomationWorkBoatTest {
    private val testGame = TestGame()
    private lateinit var civ: Civilization

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(6)
        civ = testGame.addCiv()
        civ.tech.addTechnology("Sailing")
    }

    private fun makeCoastalCityWithSeaResource(barrierTerrain: String, barrierFeature: String? = null): com.unciv.logic.city.City {
        // Put city on land at (0, 0), surrounded by land except a single water corridor at (1, 0) -> (2, 0) -> (3, 0)
        for (tile in testGame.tileMap.values) {
            tile.baseTerrain = Constants.grassland
            tile.setTerrainTransients()
            tile.setExplored(civ, true)
        }
        val coast1 = testGame.tileMap[1, 0]
        coast1.baseTerrain = "Coast"
        coast1.setTerrainTransients()

        val barrier = testGame.tileMap[2, 0]
        barrier.baseTerrain = barrierTerrain
        if (barrierFeature != null) barrier.addTerrainFeature(barrierFeature)
        barrier.setTerrainTransients()

        val target = testGame.tileMap[3, 0]
        target.baseTerrain = "Coast"
        target.setTileResource(testGame.ruleset.tileResources["Whales"]!!)
        target.setTerrainTransients()

        val city = testGame.addCity(civ, testGame.tileMap[0, 0])
        city.expansion.takeOwnership(barrier)
        city.expansion.takeOwnership(target)
        return city
    }

    @Test
    fun `does not queue Work Boats for sea resources blocked by Ice`() {
        val city = makeCoastalCityWithSeaResource("Coast", barrierFeature = Constants.ice)

        ConstructionAutomation(city.cityConstructions).chooseNextConstruction()

        assertNotEquals(
            "Work Boats cannot pass through Ice so the city must not queue one",
            "Work Boats",
            city.cityConstructions.currentConstructionName()
        )
    }

    @Test
    fun `does not queue Work Boats across Ocean before Astronomy, and queues them after Astronomy`() {
        val city = makeCoastalCityWithSeaResource(Constants.ocean)

        ConstructionAutomation(city.cityConstructions).chooseNextConstruction()
        assertNotEquals(
            "Work Boats cannot enter Ocean before Astronomy",
            "Work Boats",
            city.cityConstructions.currentConstructionName()
        )

        civ.tech.addTechnology("Astronomy")
        city.cityConstructions.editQueue { clear() }
        ConstructionAutomation(city.cityConstructions).chooseNextConstruction()
        assertEquals(
            "Work Boats should be queued once Astronomy enables entering Ocean",
            "Work Boats",
            city.cityConstructions.currentConstructionName()
        )
    }
}
