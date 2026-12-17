package com.unciv.logic.automation.unit

import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.map.HexCoord
import com.unciv.models.UnitActionType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.view.GameView
import com.unciv.view.hasUnexploredNeighbor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class ExploreAutomationTest {

    @Test
    fun `unexplored tile view does not leak neighbor existence`() {
        val game = TestGame().apply { makeHexagonalMap(3) }
        val civ = game.addCiv(isPlayer = true)
        val tileMapView = GameView(civ.gameInfo, civ).tileMapView

        // Neither an interior unexplored tile nor an edge unexplored tile may leak neighbor info
        val interiorView = tileMapView.getTile(game.getTile(HexCoord(0, 0)))
        val edgeView = tileMapView.getTile(game.getTile(HexCoord(3, 0)))
        assertFalse(interiorView.hasUnexploredNeighbor())
        assertEquals(0, interiorView.countUnexploredNeighbors())
        assertFalse(edgeView.hasUnexploredNeighbor())
        assertEquals(0, edgeView.countUnexploredNeighbors())
    }

    @Test
    fun `explored edge tile with all existing neighbors explored has zero unexplored neighbors`() {
        val game = TestGame().apply { makeHexagonalMap(2) }
        val civ = game.addCiv(isPlayer = true)
        for (tile in game.tileMap.values) tile.setExplored(civ, true)

        val tileMapView = GameView(civ.gameInfo, civ).tileMapView
        val edgeView = tileMapView.getTile(game.getTile(HexCoord(2, 0)))
        assertFalse(edgeView.hasUnexploredNeighbor())
        assertEquals(0, edgeView.countUnexploredNeighbors())

        // Mark one existing neighbor of the edge tile unexplored — only that real neighbor is counted
        game.getTile(HexCoord(1, 0)).setExplored(civ, false)
        assertTrue(edgeView.hasUnexploredNeighbor())
        assertEquals(1, edgeView.countUnexploredNeighbors())
    }

    @Test
    fun `ship on fully explored map finishes immediately without stepping onto map edge`() {
        val game = TestGame().apply { makeHexagonalMap(3) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = "Coast"
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        for (tile in game.tileMap.values) tile.setExplored(civ, true)

        val startTile = game.getTile(HexCoord(2, 0)) // 1 tile inland from the (3, 0) map edge
        val ship = game.addUnit("Trireme", civ, startTile)
        ship.action = UnitActionType.Explore.value
        ship.currentMovement = ship.getMaxMovement().toFloat()

        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)
        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertNull("Ship should finish exploring immediately when no real unexplored tiles remain", ship.action)
        assertEquals("Ship should not step onto the map edge when everything is explored", startTile.position, ship.getTile().position)
    }

    @Test
    fun `ship near explored map edge moves toward real fog instead of walking onto map edge`() {
        val game = TestGame().apply { makeHexagonalMap(4) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = "Coast"
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        // Explore everything except the opposite side (x <= -3)
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, tile.position.x > -3)
        }

        val startTile = game.getTile(HexCoord(3, 0)) // 1 tile inland from the (4, 0) map edge
        val ship = game.addUnit("Trireme", civ, startTile)
        ship.action = UnitActionType.Explore.value
        ship.currentMovement = ship.getMaxMovement().toFloat()

        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)
        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertTrue(
            "Ship should head inland toward unexplored fog rather than walking onto the map edge (pos=${ship.getTile().position})",
            ship.getTile().position.x < startTile.position.x
        )
    }

    @Test
    fun `fast ship uses full movement into deep fog instead of stopping on explored frontier`() {
        val game = TestGame().apply { makeHexagonalMap(6) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = "Coast"
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        // Explore a small area around start (x <= -2), leaving deep ocean fog ahead (x >= -1)
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, tile.position.x <= -2)
        }

        val startTile = game.getTile(HexCoord(-4, 0))
        val ship = game.addUnit("Trireme", civ, startTile) // 4 movement, 2 sight
        ship.action = UnitActionType.Explore.value
        ship.currentMovement = ship.getMaxMovement().toFloat()

        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)
        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertTrue(
            "Fast ship should move full range into deep fog instead of stopping 2 tiles out on the explored frontier (moved=${startTile.aerialDistanceTo(ship.getTile())}, remaining=${ship.currentMovement})",
            startTile.aerialDistanceTo(ship.getTile()) >= 4
        )
    }

    @Test
    fun `ship does not get stuck against coastal hills or forests hiding unexplored inland tiles`() {
        val game = TestGame().apply { makeHexagonalMap(4) }
        for (tile in game.tileMap.values) {
            when {
                tile.position.x <= 0 -> tile.baseTerrain = "Coast"
                tile.position.x == 1 -> {
                    tile.baseTerrain = "Grassland"
                    tile.addTerrainFeature("Hill") // blocks ship LOS to x >= 2
                }
                else -> tile.baseTerrain = "Grassland"
            }
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        // All ocean (x <= 0) and coastal hills (x == 1) are explored; inland (x >= 2) is unexplored behind hills
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, tile.position.x <= 1)
        }

        val startTile = game.getTile(HexCoord(0, 0))
        val ship = game.addUnit("Trireme", civ, startTile)
        ship.action = UnitActionType.Explore.value
        ship.currentMovement = ship.getMaxMovement().toFloat()

        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)
        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertNull("Ship should finish exploring instead of getting stuck against coastal hills blocking inland fog", ship.action)
    }

    @Test
    fun `fast ship continues exploring with remaining movement after hitting an unexpected island`() {
        val game = TestGame().apply { makeHexagonalMap(6) }
        for (tile in game.tileMap.values) {
            // Place an unexplored land barrier directly ahead at (0, 0) and (0, 1)
            tile.baseTerrain = if (tile.position == HexCoord(0, 0) || tile.position == HexCoord(0, 1)) "Grassland" else "Coast"
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, tile.position.x <= -2)
        }

        val startTile = game.getTile(HexCoord(-3, 0))
        val ship = game.addUnit("Trireme", civ, startTile)
        ship.action = UnitActionType.Explore.value
        ship.currentMovement = 6f // simulates boosted naval movement

        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)
        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertTrue(
            "Ship with 6 movement should keep using remaining movement after encountering land instead of stopping early (remaining=${ship.currentMovement}, pos=${ship.getTile().position})",
            ship.currentMovement < 1f
        )
    }
}
