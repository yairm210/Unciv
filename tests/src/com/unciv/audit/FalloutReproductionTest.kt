package com.unciv.audit

import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.automation.unit.WorkerAutomation
import com.unciv.logic.map.mapunit.UnitTurnManager
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.screens.worldscreen.WorldScreen
import com.unciv.ui.screens.worldscreen.unit.AutoPlay
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@RunWith(BaseTestRunner::class)
class FalloutReproductionTest {
    @Test
    fun shouldClearFalloutWithPreserveImprovements() = checkFallout(existingFarm = true, allowReplacement = false)

    @Test
    fun shouldClearUnimprovedFalloutWithSameSetting() = checkFallout(existingFarm = false, allowReplacement = false)

    @Test
    fun shouldClearFalloutWhenReplacementIsAllowed() = checkFallout(existingFarm = true, allowReplacement = true)

    private fun checkFallout(existingFarm: Boolean, allowReplacement: Boolean) {
        val game = TestGame()
        game.makeHexagonalMap(5, Constants.grassland)
        val civ = game.addCiv(isPlayer = true)
        game.addCity(civ, game.tileMap[0, 0])
        val polluted = game.tileMap[1, 0]
        polluted.addTerrainFeature("Fallout")
        if (existingFarm) polluted.setImprovementBasic("Farm")
        val worker = game.addUnit("Worker", civ, polluted)
        val view = GameView(civ.gameInfo, civ).getMapUnitView(worker)

        val world = mock(WorldScreen::class.java)
        `when`(world.autoPlay).thenReturn(mock(AutoPlay::class.java))
        val current = UncivGame.Current
        val worldField = UncivGame::class.java.getDeclaredField("worldScreen").apply { isAccessible = true }
        val oldWorld = current.worldScreen
        val oldReplace = current.settings.automatedWorkersReplaceImprovements
        try {
            worldField.set(current, world)
            current.settings.automatedWorkersReplaceImprovements = allowReplacement
            WorkerAutomation(civ, 3).automateWorkerAction(view, hashSetOf(), AutomationCache())
        } finally {
            current.settings.automatedWorkersReplaceImprovements = oldReplace
            worldField.set(current, oldWorld)
        }

        assertEquals("Remove Fallout", polluted.improvementInProgress)
        assertEquals(if (existingFarm) "Farm" else null, polluted.improvement)
        repeat(polluted.turnsToImprovement) {
            worker.currentMovement = 2f
            UnitTurnManager(worker).endTurn()
        }
        assertFalse("Fallout" in polluted.terrainFeatures)
        assertEquals(if (existingFarm) "Farm" else null, polluted.improvement)
    }

    // === Gems+Mine+Fallout regression tests (non-Bonus resource + Fallout) ===

    @Test
    fun shouldClearFalloutOnLuxuryResourceWithPreserveImprovements() {
        // Key regression test: Luxury resource (Gems) on tile with Mine + Fallout + preserve improvements.
        // The finalImprovement decision hierarchy (line 487-489) was short-circuiting for non-Bonus
        // resources, returning null without checking for NullifyYields removal.
        assertPollutedGemsTileClearsFallout(allowReplacement = false)
    }

    @Test
    fun shouldClearFalloutOnLuxuryResourceWhenReplacementAllowed() {
        // Same tile but with replace improvements on (should also work)
        assertPollutedGemsTileClearsFallout(allowReplacement = true)
    }

    @Test
    fun shouldClearFalloutOnStrategicResource() =
        assertPollutedGemsTileClearsFallout(allowReplacement = false, resource = "Iron")

    @Test
    fun shouldClearFalloutWhenResourceImprovementRequiresMissingTech() =
        assertPollutedGemsTileClearsFallout(allowReplacement = false, canBuildMine = false)

    @Test
    fun shouldClearFalloutWithAWorkerThatCannotBuildMines() =
        assertPollutedGemsTileClearsFallout(allowReplacement = false, limitedWorker = true)

    private fun assertPollutedGemsTileClearsFallout(
        allowReplacement: Boolean,
        resource: String = "Gems",
        canBuildMine: Boolean = true,
        limitedWorker: Boolean = false,
    ) {
        val game = TestGame()
        game.makeHexagonalMap(5, Constants.grassland)
        val civ = game.addCiv(isPlayer = true)
        game.addCity(civ, game.tileMap[0, 0])

        val tile = game.tileMap[1, 0]
        tile.baseTerrain = Constants.grassland
        tile.addTerrainFeature(Constants.hill)
        tile.addTerrainFeature("Fallout")
        tile.setTileResource(resource)
        tile.setImprovementBasic("Mine")

        // Set only the fixture's required techs; technology discovery is outside this test.
        val mining = game.ruleset.tileImprovements["Mine"]!!.techRequired!!
        if (canBuildMine) civ.tech.techsResearched.add(mining)
        else civ.tech.techsResearched.remove(mining)
        game.ruleset.tileResources[resource]!!.revealedBy?.let { civ.tech.techsResearched.add(it) }

        val workerName = if (limitedWorker)
            game.createBaseUnit("Civilian", "Can build [Remove Fallout] improvements on tiles")
                .apply { movement = 2 }.name
        else "Worker"
        val worker = game.addUnit(workerName, civ, tile)
        val view = GameView(civ.gameInfo, civ).getMapUnitView(worker)
        if (limitedWorker) {
            assertFalse(view.canBuildImprovement(game.ruleset.tileImprovements["Mine"]!!))
            assertTrue(view.canBuildImprovement(game.ruleset.tileImprovements["Remove Fallout"]!!))
        }

        val world = mock(WorldScreen::class.java)
        `when`(world.autoPlay).thenReturn(mock(AutoPlay::class.java))
        val current = UncivGame.Current
        val worldField = UncivGame::class.java.getDeclaredField("worldScreen").apply { isAccessible = true }
        val oldWorld = current.worldScreen
        val oldReplace = current.settings.automatedWorkersReplaceImprovements
        try {
            worldField.set(current, world)
            current.settings.automatedWorkersReplaceImprovements = allowReplacement
            WorkerAutomation(civ, 3).automateWorkerAction(view, hashSetOf(), AutomationCache())
        } finally {
            current.settings.automatedWorkersReplaceImprovements = oldReplace
            worldField.set(current, oldWorld)
        }

        assertEquals("$resource+Mine+Fallout tile should start Remove Fallout",
            "Remove Fallout", tile.improvementInProgress)
        assertEquals("Mine improvement should be preserved during Fallout removal",
            "Mine", tile.improvement)

        // If the tile has turnsToImprovement > 0, run renovation turns
        repeat(tile.turnsToImprovement) {
            worker.currentMovement = 2f
            UnitTurnManager(worker).endTurn()
        }
        assertFalse("Fallout should be removed after renovation completes",
            "Fallout" in tile.terrainFeatures)
        assertEquals("Mine improvement should still be present after Fallout removal",
            "Mine", tile.improvement)
    }
}
