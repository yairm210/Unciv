package com.unciv.logic.automation.unit

import com.unciv.UncivGame
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.managers.ReligionManager
import com.unciv.logic.civilization.managers.ReligionState
import com.unciv.models.ruleset.BeliefType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
internal class ReligiousUnitAutomationTest {
    private val testGame = TestGame()
    private lateinit var civ: Civilization

    @Before
    fun setUp() {
        UncivGame.Current.settings.useAStarPathfinding = true
        testGame.makeHexagonalMap(10)
        civ = testGame.addCiv()
        val religion = testGame.addReligion(civ)
        religion.addBeliefs(listOf(testGame.createBelief(BeliefType.Founder, "[+1 Faith] from every [Shrine]")))
        testGame.addCity(civ, testGame.tileMap[-6, 0]).religion.addPressure(religion.name, 1000)
    }

    private fun setReligionState(targetCiv: Civilization, state: ReligionState) {
        ReligionManager::class.java.getDeclaredField("religionState").apply {
            isAccessible = true
            set(targetCiv.religionManager, state)
        }
    }

    @Test
    fun `Great Prophet enhancing religion skips occupied closest city center instead of deadlocking`() {
        val religion = civ.religionManager.religion!!
        setReligionState(civ, ReligionState.Religion)
        val closestCity = civ.cities.first() // at [-6, 0]
        val secondCity = testGame.addCity(civ, testGame.tileMap[-2, 0])
        for (tile in testGame.tileMap.values) tile.setExplored(civ, true)

        // Occupy the closest city center with another friendly civilian
        testGame.addUnit("Worker", civ, closestCity.getCenterTile())
        // Place Great Prophet adjacent to closestCity (distance 1 to closestCity, distance 3 to secondCity)
        val prophet = testGame.addUnit("Great Prophet", civ, testGame.tileMap[-5, 0])
        prophet.religion = religion.name

        repeat(5) {
            if (!prophet.isDestroyed) {
                prophet.currentMovement = prophet.getMaxMovement().toFloat()
                CivilianUnitAutomation.automateCivilianUnit(
                    GameView(civ.gameInfo, civ).getMapUnitView(prophet),
                    hashSetOf(),
                    AutomationCache()
                )
            }
        }

        assertNotEquals(
            "Great Prophet must skip the occupied closest city, enter the empty second city, and enhance the religion",
            ReligionState.Religion,
            civ.religionManager.religionState
        )
        assertTrue(
            "Great Prophet should be consumed after enhancing at the open second city",
            prophet.isDestroyed && secondCity.getCenterTile().isCityCenter()
        )
    }

    @Test
    fun `tryEnterOwnClosestCity succeeds without moving when unit is already on own city center`() {
        val city = civ.cities.first()
        val prophet = testGame.addUnit("Great Prophet", civ, city.getCenterTile())
        prophet.currentMovement = prophet.getMaxMovement().toFloat()

        val result = UnitAutomation.tryEnterOwnClosestCity(GameView(civ.gameInfo, civ).getMapUnitView(prophet))

        assertTrue(result)
        assertEquals(city.getCenterTile(), prophet.getTile())
        assertEquals(prophet.getMaxMovement().toFloat(), prophet.currentMovement, 0.001f)
    }

    @Test
    fun `tryEnterOwnClosestCity still heads toward closest city when all city centers are occupied`() {
        val city = civ.cities.first() // at [-6, 0]
        for (tile in testGame.tileMap.values) tile.setExplored(civ, true)
        testGame.addUnit("Worker", civ, city.getCenterTile())
        val prophet = testGame.addUnit("Great Prophet", civ, testGame.tileMap[-3, 0])
        prophet.currentMovement = prophet.getMaxMovement().toFloat()

        val result = UnitAutomation.tryEnterOwnClosestCity(GameView(civ.gameInfo, civ).getMapUnitView(prophet))

        assertTrue(result)
        assertTrue(
            "Prophet should move closer to the occupied city center when no open city exists",
            prophet.getTile().aerialDistanceTo(city.getCenterTile()) < 3
        )
    }
}
