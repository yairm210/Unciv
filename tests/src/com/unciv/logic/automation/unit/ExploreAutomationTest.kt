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
}
