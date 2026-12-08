package com.unciv.logic.automation.unit

import com.unciv.Constants
import com.unciv.json.json
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.civilization.ExploredRegion
import com.unciv.logic.map.HexCoord
import com.unciv.models.UnitActionType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class ExploreAutomationTest {

    @Test
    fun `map edge is not leaked before a unit actually observes it`() {
        val game = TestGame().apply { makeHexagonalMap(3) }
        val civ = game.addCiv(isPlayer = true)
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, true)
        }

        // No unit has observed the edge yet, so TileView must still estimate using the unbounded hex ring
        val edgeTileView = GameView(civ.gameInfo, civ).tileMapView.getTile(game.getTile(HexCoord(3, 0)))
        assertTrue(
            "Before observing the edge, TileView must not leak map bounds",
            edgeTileView.estimateUnexploredTilesAtDistance(2) > 0
        )
        assertTrue(
            "Before observing the edge, estimateUnexploredTilesInDistance must not leak map bounds",
            edgeTileView.estimateUnexploredTilesInDistance(2) > 0
        )

        // Once a unit with sight 2 observes the edge directly, its off-map coords are recorded
        val scout = game.addUnit("Scout", civ, game.getTile(HexCoord(3, 0)))
        val updatedEdgeTileView = GameView(civ.gameInfo, civ).tileMapView.getTile(scout.getTile())
        assertEquals(0, updatedEdgeTileView.estimateUnexploredTilesAtDistance(2))
        assertEquals(0, updatedEdgeTileView.estimateUnexploredTilesInDistance(2))
    }

    @Test
    fun `mountain blocks observing off-map coordinates behind it`() {
        val game = TestGame().apply { makeHexagonalMap(2) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = Constants.grassland
            tile.setTerrainTransients()
        }
        val mountainTile = game.getTile(HexCoord(2, 0))
        mountainTile.baseTerrain = Constants.mountain
        mountainTile.setTerrainTransients()

        val civ = game.addCiv(isPlayer = true)
        // Warrior (sight 2, unitHeight 0) stands at (1, 0): (2, 0) has 3 off-map neighbors: (3, 0), (3, 1), (2, -1).
        // (3, 0) is directly behind the mountain at (2, 0) and must stay blocked, while (3, 1) and (2, -1) are seen via grassland at (2, 1) and (1, -1).
        game.addUnit("Warrior", civ, game.getTile(HexCoord(1, 0)))

        assertEquals(
            "Off-map coord (3, 0) behind the mountain must stay blocked while the 2 flanking off-map coords are visible",
            2,
            civ.exploredRegion.countObservedOffMapAtDistance(HexCoord(2, 0), 1)
        )

        // With mountains on all three flanking tiles, all 3 off-map neighbors of (2, 0) must stay blocked
        val game2 = TestGame().apply { makeHexagonalMap(2) }
        for (coord in listOf(HexCoord(2, 0), HexCoord(2, 1), HexCoord(1, -1))) {
            game2.getTile(coord).baseTerrain = Constants.mountain
            game2.getTile(coord).setTerrainTransients()
        }
        val civ2 = game2.addCiv(isPlayer = true)
        game2.addUnit("Warrior", civ2, game2.getTile(HexCoord(1, 0)))
        assertEquals(
            "Off-map coords completely behind a mountain wall must not be recorded as observed",
            0,
            civ2.exploredRegion.countObservedOffMapAtDistance(HexCoord(2, 0), 1)
        )
    }

    @Test
    fun `ship exploring fully explored map observes edges and finishes instead of oscillating forever`() {
        val game = TestGame().apply { makeHexagonalMap(3) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = "Coast"
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, true)
        }

        val ship = game.addUnit("Trireme", civ, game.getTile(HexCoord(3, 0)))
        ship.action = UnitActionType.Explore.value

        // Allow enough turns to observe the perimeter; previously this oscillated forever
        repeat(15) {
            if (ship.action == null) return@repeat
            ship.currentMovement = ship.getMaxMovement().toFloat()
            val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)
            UnitAutomation.automatedExplore(unitView, AutomationCache())
        }

        assertNull("Ship should finish exploring once it observes the map edges instead of looping forever", ship.action)
    }

    @Test
    fun `observed off-map coordinates survive clone and JSON serialization`() {
        val game = TestGame().apply { makeHexagonalMap(2) }
        val civ = game.addCiv(isPlayer = true)
        game.addUnit("Scout", civ, game.getTile(HexCoord(2, 0)))

        val expectedCount = civ.exploredRegion.countObservedOffMapInDistance(HexCoord(2, 0), 2)
        assertTrue("Scout on map edge should observe off-map coords", expectedCount > 0)

        val cloned = civ.exploredRegion.clone()
        assertEquals(expectedCount, cloned.countObservedOffMapInDistance(HexCoord(2, 0), 2))

        val roundTripped = json().fromJson(ExploredRegion::class.java, json().toJson(civ.exploredRegion))
        assertEquals(expectedCount, roundTripped.countObservedOffMapInDistance(HexCoord(2, 0), 2))
    }
}
