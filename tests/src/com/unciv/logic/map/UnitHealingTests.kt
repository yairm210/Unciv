package com.unciv.logic.map

import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(GdxTestRunner::class)
class UnitHealingTests {
    private lateinit var civInfo: Civilization
    private var testGame = TestGame()

    @Before
    fun initTheWorld() {
        UncivGame.Current.settings.useAStarPathfinding = false
        testGame.makeHexagonalMap(3)
        civInfo = testGame.addCiv()
    }

    private fun addAirUnit(vararg uniques: String): MapUnit {
        val cityTile = testGame.tileMap[-1, 0]
        testGame.addCity(civInfo, cityTile)
        return testGame.addUnit(testGame.createBaseUnit("Fighter", *uniques).name, civInfo, cityTile)
    }

    @Test
    fun pillageOnlyUnitCannotHealPassivelyOnNeutralLand() {
        val unit = testGame.addDefaultMeleeUnitWithUniques(civInfo, testGame.tileMap[0, 0], "Can only heal by pillaging")
        unit.health = 50

        assertEquals(0, unit.healingAmountForTile(testGame.tileMap[1, 0]))
        assertEquals(0, unit.getHealAmountForCurrentTile())
    }

    @Test
    fun waterHealingRequiresLandUnitToBeAbleToWalkOnWater() {
        val water = testGame.setTileTerrain(HexCoord(1, 0), Constants.coast)
        val healsOutside = "May heal outside of friendly territory"
        val embarked = testGame.addDefaultMeleeUnitWithUniques(civInfo, testGame.tileMap[0, 0], healsOutside)
        val waterWalker = testGame.addDefaultMeleeUnitWithUniques(
            civInfo, testGame.tileMap[-1, 0], healsOutside, "May travel on Water tiles without embarking"
        )

        assertEquals(0, embarked.healingAmountForTile(water))
        assertEquals(10, waterWalker.healingAmountForTile(water))
    }

    @Test
    fun supplyReplacesBaseHealingOnForeignWater() {
        val water = testGame.setTileTerrain(HexCoord(0, 0), Constants.coast)
        val ship = testGame.addUnit(testGame.createBaseUnit("Melee Water").name, civInfo, water)
        ship.promotions.addPromotion("Supply", isFree = true)
        ship.health = 50

        assertEquals(15, ship.getHealAmountForCurrentTile())
    }

    @Test
    fun tileConditionalHealingUsesTheEvaluatedTile() {
        val origin = testGame.setTileTerrain(HexCoord(0, 0), Constants.plains)
        val destination = testGame.setTileTerrain(HexCoord(1, 0), Constants.grassland)
        val unit = testGame.addDefaultMeleeUnitWithUniques(civInfo, origin, "[+5] HP when healing <in [Grassland] tiles>")
        unit.health = 50

        assertEquals(10, unit.getHealAmountForCurrentTile())
        assertEquals(15, unit.healingAmountForTile(destination))
    }

    @Test
    fun onlyHealersAdjacentToTheDestinationApply() {
        val unit = testGame.addDefaultMeleeUnitWithUniques(civInfo, testGame.tileMap[0, 0])
        testGame.addDefaultMeleeUnitWithUniques(
            civInfo, testGame.tileMap[-1, 0], "All adjacent units heal [+5] HP when healing"
        )
        testGame.addDefaultMeleeUnitWithUniques(
            civInfo, testGame.tileMap[2, 0], "All adjacent units heal [+10] HP when healing"
        )
        unit.health = 50

        assertEquals(15, unit.getHealAmountForCurrentTile())
        assertEquals(20, unit.healingAmountForTile(testGame.tileMap[1, 0]))
    }

    @Test
    fun airUnitWithHealsOutsideFriendlyTerritoryHealsOnWaterOutsideTerritory() {
        val oceanTile = testGame.setTileTerrain(HexCoord(1, 0), Constants.ocean)

        val airUnit = addAirUnit("May heal outside of friendly territory")
        assertEquals(10, airUnit.healingAmountForTile(oceanTile))
    }

    @Test
    fun airUnitWithoutHealsOutsideFriendlyTerritoryDoesNotHealOnWaterOutsideTerritory() {
        val oceanTile = testGame.setTileTerrain(HexCoord(1, 0), Constants.ocean)

        val airUnit = addAirUnit()
        assertEquals(0, airUnit.healingAmountForTile(oceanTile))
    }
}
