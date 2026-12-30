package com.unciv.logic.automation

import com.unciv.logic.civilization.Civilization
import com.unciv.models.ruleset.PerpetualConstruction
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
internal class AutomationTryTrainMilitaryUnitTest {
    private val testGame = TestGame()
    private lateinit var civ: Civilization

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(4)
        civ = testGame.addCiv()
    }

    @Test
    fun `prepends military unit ahead of in-progress non-perpetual construction instead of evicting it`() {
        val city = testGame.addCity(civ, testGame.tileMap[0, 0])
        val cc = city.cityConstructions
        cc.setCurrentConstruction("Monument")
        cc.inProgressConstructions["Monument"] = 15

        Automation.tryTrainMilitaryUnit(city)

        assertEquals(2, cc.constructionQueue.size)
        assertTrue(
            "Prepended item should be a military unit",
            (cc.getCurrentConstruction() as? com.unciv.models.ruleset.unit.BaseUnit)?.isMilitary == true
        )
        assertEquals("Monument", cc.constructionQueue[1])
        assertEquals(15, cc.getWorkDone("Monument"))
    }

    @Test
    fun `replaces zero-progress or perpetual construction without growing the queue`() {
        val city = testGame.addCity(civ, testGame.tileMap[0, 0])
        val cc = city.cityConstructions
        cc.setCurrentConstruction("Monument")

        Automation.tryTrainMilitaryUnit(city)
        assertEquals(1, cc.constructionQueue.size)
        assertTrue((cc.getCurrentConstruction() as? com.unciv.models.ruleset.unit.BaseUnit)?.isMilitary == true)

        cc.setCurrentConstruction(PerpetualConstruction.Science.name)
        Automation.tryTrainMilitaryUnit(city)
        assertEquals(1, cc.constructionQueue.size)
        assertTrue((cc.getCurrentConstruction() as? com.unciv.models.ruleset.unit.BaseUnit)?.isMilitary == true)
    }

    @Test
    fun `moves already-queued copy of chosen military unit to front without duplicating`() {
        val city = testGame.addCity(civ, testGame.tileMap[0, 0])
        val cc = city.cityConstructions
        cc.setCurrentConstruction("Monument")
        cc.inProgressConstructions["Monument"] = 15
        val chosen = Automation.chooseMilitaryUnit(city, civ.gameInfo.ruleset.units.values.asSequence())!!
        cc.editQueue { add(chosen.name) }

        Automation.tryTrainMilitaryUnit(city)

        assertEquals(listOf(chosen.name, "Monument"), cc.constructionQueue)
    }
}
