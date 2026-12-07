package com.unciv.logic.automation.unit

import com.unciv.Constants
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.map.HexCoord
import com.unciv.models.UnitActionType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class ExploreAutomationTest {

    @Test
    fun `ship on fully explored map edge finishes exploring instead of oscillating`() {
        val game = TestGame().apply { makeHexagonalMap(3) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = Constants.coast
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        for (tile in game.tileMap.values) {
            tile.setExplored(civ, true)
        }

        val edgeTile = game.getTile(HexCoord(3, 0))
        val ship = game.addUnit("Trireme", civ, edgeTile)
        ship.action = UnitActionType.Explore.value
        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)

        assertFalse(
            "Fully explored map edge must not be treated as having unexplored tiles",
            unitView.getTile().hasUnexploredTilesInDistance(unitView.getVisibilityRange())
        )
        assertEquals(0, unitView.getTile().countUnexploredTilesAtDistance(unitView.getVisibilityRange()))

        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertNull("Ship should finish exploring when all existing tiles are explored", ship.action)
        assertEquals("Ship should not oscillate along a fully explored map edge", edgeTile, ship.getTile())
    }

    @Test
    fun `ship near map edge heads toward actual unexplored tiles instead of off-map void`() {
        val game = TestGame().apply { makeHexagonalMap(4) }
        for (tile in game.tileMap.values) {
            tile.baseTerrain = Constants.coast
            tile.setTerrainTransients()
        }
        val civ = game.addCiv(isPlayer = true)
        // Explore everything except the opposite side of the map (x <= -2)
        for (tile in game.tileMap.values) {
            if (tile.position.x > -2) tile.setExplored(civ, true)
        }

        val startTile = game.getTile(HexCoord(2, 0))
        val ship = game.addUnit("Trireme", civ, startTile)
        ship.action = UnitActionType.Explore.value
        val unitView = GameView(civ.gameInfo, civ).getMapUnitView(ship)

        UnitAutomation.automatedExplore(unitView, AutomationCache())

        assertEquals("Ship should still be exploring toward unexplored tiles", UnitActionType.Explore.value, ship.action)
        assertTrue(
            "Ship should move away from the explored map edge (x=4) toward unexplored tiles (x <= -2), got ${ship.getTile().position}",
            ship.getTile().position.x < startTile.position.x
        )
    }
}
