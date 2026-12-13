package com.unciv.audit

import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.automation.unit.WorkerAutomation
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.screens.worldscreen.WorldScreen
import com.unciv.ui.screens.worldscreen.unit.AutoPlay
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@RunWith(BaseTestRunner::class)
class FalloutSupplementaryTest {
    private fun withHumanAutomation(block: () -> Unit) {
        val current = UncivGame.Current
        val worldField = UncivGame::class.java.getDeclaredField("worldScreen").apply { isAccessible = true }
        val oldWorld = current.worldScreen
        val oldReplace = current.settings.automatedWorkersReplaceImprovements
        val world = mock(WorldScreen::class.java)
        `when`(world.autoPlay).thenReturn(mock(AutoPlay::class.java))
        try {
            worldField.set(current, world)
            current.settings.automatedWorkersReplaceImprovements = false
            block()
        } finally {
            current.settings.automatedWorkersReplaceImprovements = oldReplace
            worldField.set(current, oldWorld)
        }
    }

    @Test
    fun noFalloutKeepsExistingImprovementsWithMovementAvailable() {
        val game = TestGame()
        game.makeHexagonalMap(2, Constants.grassland)
        val civ = game.addCiv(isPlayer = true)
        game.addCity(civ, game.tileMap[0, 0])
        // All nearby tiles are already improved, so moving elsewhere cannot satisfy the assertion.
        for (tile in game.tileMap.values)
            if (!tile.isCityCenter()) tile.setImprovementBasic("Farm")
        val tile = game.tileMap[1, 0]
        val worker = game.addUnit("Worker", civ, tile)
        val view = GameView(civ.gameInfo, civ).getMapUnitView(worker)
        assertTrue(worker.currentMovement > 0f)
        withHumanAutomation {
            WorkerAutomation(civ, 3).automateWorkerAction(view, hashSetOf(), AutomationCache())
        }
        assertEquals(tile, worker.getTile())
        assertEquals("Farm", tile.improvement)
        assertTrue(game.tileMap.values.all { it.improvementInProgress == null })
    }

    @Test
    fun workerReachesThePollutedTileAndStartsClearingIt() {
        val game = TestGame()
        game.makeHexagonalMap(3, Constants.grassland)
        val civ = game.addCiv(isPlayer = true)
        game.addCity(civ, game.tileMap[0, 0])
        val target = game.tileMap[1, 0]
        target.setImprovementBasic("Farm")
        target.addTerrainFeature("Fallout")
        val worker = game.addUnit("Worker", civ, game.tileMap[2, 0])
        target.setExplored(civ, true)
        val view = GameView(civ.gameInfo, civ).getMapUnitView(worker)
        withHumanAutomation {
            WorkerAutomation(civ, 3).automateWorkerAction(view, hashSetOf(), AutomationCache())
            assertEquals("Worker must reach the polluted tile", target, worker.getTile())
            // Reaching the tile may consume the worker's movement; start work on the next action.
            worker.currentMovement = 2f
            WorkerAutomation(civ, 4).automateWorkerAction(view, hashSetOf(), AutomationCache())
        }
        assertEquals("Worker must reach the polluted tile", target, worker.getTile())
        assertEquals("Remove Fallout", target.improvementInProgress)
        assertEquals("Farm", target.improvement)
    }

    @Test
    fun aiWorkerStartsClearingFalloutOnItsCurrentTile() {
        val game = TestGame()
        game.makeHexagonalMap(2, Constants.grassland)
        val civ = game.addCiv(isPlayer = false)
        game.addCity(civ, game.tileMap[0, 0])
        val target = game.tileMap[1, 0]
        target.setImprovementBasic("Farm")
        target.addTerrainFeature("Fallout")
        val worker = game.addUnit("Worker", civ, target)
        val view = GameView(civ.gameInfo, civ).getMapUnitView(worker)
        WorkerAutomation(civ, 3).automateWorkerAction(view, hashSetOf(), AutomationCache())
        assertEquals("Remove Fallout", target.improvementInProgress)
        assertEquals("Farm", target.improvement)
    }
}
