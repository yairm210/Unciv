package com.unciv.logic.city

import com.unciv.json.json
import com.unciv.logic.civilization.PlayerType
import com.unciv.models.stats.Stats
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(GdxTestRunner::class)
class BlockedUnitProductionTest {
    private fun crowdedCity(playerType: PlayerType): City {
        val game = TestGame()
        game.makeHexagonalMap(1)
        val civ = game.addCiv()
        civ.playerType = playerType
        val city = game.addCity(civ, game.getTile(0, 0))
        for (tile in civ.gameInfo.tileMap.tileList)
            game.addUnit("Scout", civ, tile)
        val scout = city.getRuleset().units.getValue("Scout")
        city.cityConstructions.apply {
            setCurrentConstruction(scout.name)
            inProgressConstructions[scout.name] = scout.getProductionCost(civ, city) + 3
        }
        return city
    }

    @Test
    fun blockedScoutKeepsOriginalWorkAndCountsOnceWhenSpaceOpens() {
        val city = crowdedCity(PlayerType.Human)
        val cc = city.cityConstructions
        val counts = city.civ.civConstructions.builtItemsWithIncreasingCost
        val work = cc.getWorkDone("Scout")
        val units = city.civ.units.getCivUnits().count()
        cc.productionOverflow = 5
        repeat(3) {
            cc.constructIfEnough()
            cc.endTurn(Stats(production = 8f))
            assertEquals(0, counts["Scout"])
            assertEquals(work, cc.getWorkDone("Scout"))
            assertEquals(5, cc.productionOverflow)
            assertEquals(units, city.civ.units.getCivUnits().count())
        }
        city.getCenterTile().militaryUnit!!.destroy()
        cc.constructIfEnough()
        assertEquals(1, counts["Scout"])
        assertEquals(units, city.civ.units.getCivUnits().count())
        assertEquals(0, cc.getWorkDone("Scout"))
        assertEquals(8, cc.productionOverflow)
    }

    @Test
    fun aiRedirectsProductionWithoutLosingBlockedUnit() {
        val city = crowdedCity(PlayerType.AI)
        val cc = city.cityConstructions
        val work = cc.getWorkDone("Scout")
        cc.editQueue { add("Monument") }
        cc.constructIfEnough()
        assertEquals("Monument", cc.currentConstructionName())
        cc.endTurn(Stats(production = 8f))
        assertEquals(8, cc.getWorkDone("Monument"))
        assertEquals(work, cc.getWorkDone("Scout"))
        assertEquals(0, city.civ.civConstructions.builtItemsWithIncreasingCost["Scout"])

        city.getCenterTile().militaryUnit!!.destroy()
        cc.editQueue { add(0, "Scout") }
        cc.constructIfEnough()
        assertEquals(1, city.civ.civConstructions.builtItemsWithIncreasingCost["Scout"])
        assertEquals(3, cc.productionOverflow)
        assertEquals("Monument", cc.currentConstructionName())
    }

    @Test
    fun aiDoesNotImmediatelyReselectBlockedUnit() {
        val city = crowdedCity(PlayerType.AI)
        val cc = city.cityConstructions
        cc.constructIfEnough()
        val alternative = cc.currentConstructionName()
        assertNotEquals("Scout", alternative)
        cc.endTurn(Stats(production = 8f))
        assertEquals(8, cc.getWorkDone(alternative))
    }

    @Test
    fun unblockedFullyFundedUnitStillCollectsTurnProduction() {
        val game = TestGame().apply { makeHexagonalMap(2) }
        val civ = game.addCiv()
        val city = game.addCity(civ, game.getTile(0, 0))
        val scout = city.getRuleset().units.getValue("Scout")
        val cost = scout.getProductionCost(civ, city)
        val cc = city.cityConstructions
        cc.setCurrentConstruction(scout.name)
        cc.inProgressConstructions[scout.name] = cost // funded mid-turn without failing placement
        cc.endTurn(Stats(production = 8f))
        assertEquals(cost + 8, cc.getWorkDone(scout.name))
    }

    @Test
    fun blockedUnitPersistsAcrossSaveReloadBetweenTurnStartAndEndTurn() {
        val city = crowdedCity(PlayerType.Human)
        val originalWork = city.cityConstructions.getWorkDone("Scout")
        assertFalse(
            "blockedUnit should be omitted from JSON when null",
            json().toJson(city.cityConstructions).contains("blockedUnit")
        )
        repeat(3) {
            city.cityConstructions.constructIfEnough()
            val serialized = json().toJson(city.cityConstructions)
            val reloaded = json().fromJson(CityConstructions::class.java, serialized).apply {
                this.city = city
                setTransients()
            }
            city.cityConstructions = reloaded
            city.cityConstructions.endTurn(Stats(production = 8f))
            assertEquals(originalWork, city.cityConstructions.getWorkDone("Scout"))
        }
        city.getCenterTile().militaryUnit!!.destroy()
        city.cityConstructions.constructIfEnough()
        assertEquals(1, city.civ.civConstructions.builtItemsWithIncreasingCost["Scout"])
        assertEquals(3, city.cityConstructions.productionOverflow)
    }
}
