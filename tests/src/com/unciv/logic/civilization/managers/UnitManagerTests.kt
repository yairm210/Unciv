package com.unciv.logic.civilization.managers

import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class UnitManagerTests {
    @Test
    fun `repeated setTransients does not duplicate units in UnitManager`() {
        val game = TestGame()
        game.makeHexagonalMap(2)
        val civ = game.addCiv(game.ruleset.nations["Rome"]!!, isPlayer = true)
        game.gameInfo.currentPlayer = civ.civID
        val unit = game.addUnit("Warrior", civ, game.getTile(0, 0))

        // Mirrors GameStarter calling tileMap.setTransients(ruleset) before gameInfo.setTransients()
        game.tileMap.setTransients(game.ruleset)
        game.gameInfo.setTransients()

        assertEquals(1, civ.units.getCivUnitsSize())
        assertEquals(listOf(unit), civ.units.getCivUnits().toList())

        unit.destroy()
        assertEquals(0, civ.units.getCivUnitsSize())
        assertTrue(civ.units.getCivUnits().none())
    }
}
