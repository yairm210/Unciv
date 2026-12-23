//  Taken from https://github.com/TomGrill/gdx-testing
package com.unciv.uniques

import com.unciv.Constants
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.CityStateFunctions
import com.unciv.logic.civilization.diplomacy.DiplomacyTurnManager.nextTurn
import com.unciv.logic.civilization.managers.TurnManager
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.tile.RoadStatus
import com.unciv.logic.map.tile.Tile
import com.unciv.models.ruleset.BeliefType
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.nation.CityStateType
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueTriggerActivation
import com.unciv.models.stats.Stats
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(BaseTestRunner::class)
class GlobalUniquesTests {

    private lateinit var game: TestGame
    private val epsilon = 0.01 // for float comparisons

    @Before
    fun initTheWorld() {
        game = TestGame()
    }

    // region base stat bonus providing uniques

    @Test
    fun statsOnBuilding() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val building = game.createBuilding("[+1 Food]")

        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.equals(Stats(food=1f)))
    }


    @Test
    fun statsNotOnBuilding() {
        val civInfo = game.addCiv("[+2 Gold]")
        civInfo.updateStatsForNextTurn()
        Assert.assertTrue(civInfo.stats.statsForNextTurn.equals(Stats(gold=2f)))
    }

    @Test
    fun statsHappinessNotOnBuilding() {
        val civInfo = game.addCiv("[+7 Happiness]")
        civInfo.updateStatsForNextTurn()
        Assert.assertTrue(civInfo.stats.happiness == civInfo.getDifficulty().baseHappiness + 7)
    }


    @Test
    fun statsPerCity() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo,  game.getTile(HexCoord.Zero), true)
        val building = game.createBuilding("[+1 Production] [in this city]")

        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.equals(Stats(production=1f)))
    }

    @Test
    fun statsPerSpecialist() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, initialPopulation = 2)
        val building = game.createBuilding("[+3 Gold] from every specialist [in this city]")
        val specialistName = game.createSpecialist()
        building.specialistSlots.add(specialistName, 2)
        city.population.specialistAllocations[specialistName] = 2

        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Specialists"]!!.equals(Stats(gold=6f)))
    }

    @Test
    fun statsPerPopulation() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, initialPopulation = 4)
        val building = game.createBuilding("[+3 Gold] per [2] population [in this city]")

        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.gold == 6f)
    }

    @Test
    fun statsPerXPopulation() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, initialPopulation = 2)
        val building = game.createBuilding("[+3 Gold] <in cities with at least [3] [Population]>")

        city.cityConstructions.addBuilding(building)

        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.gold == 0f)
        city.population.setPopulation(5)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.gold == 3f)
    }

    @Test
    fun statsFromCitiesOnSpecificTiles() {
        val civInfo = game.addCiv()
        val tile = game.setTileTerrain(HexCoord.Zero, Constants.desert)
        val city = game.addCity(civInfo, tile, true)
        val building = game.createBuilding("[+3 Gold] in cities on [${Constants.desert}] tiles")
        city.cityConstructions.addBuilding(building)

        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.gold == 3f)
        tile.baseTerrain = Constants.grassland
        tile.setTransients()
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.gold == 0f)
    }

    @Test
    fun statsFromTiles() {
        game.makeHexagonalMap(2)
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val building = game.createBuilding("[+4 Gold] from [${Constants.grassland}] tiles [in all cities]")
        city.cityConstructions.addBuilding(building)

        val tile2 = game.setTileTerrain(HexCoord(0,1), Constants.grassland)
        Assert.assertTrue(tile2.stats.getTileStats(city, civInfo).gold == 4f)
    }

    @Test
    fun statsFromTilesMultifilter() {
        game.makeHexagonalMap(2)
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val building = game.createBuilding("[+4 Gold] from [{${Constants.grassland}} {Farm}] tiles [in all cities]")
        city.cityConstructions.addBuilding(building)

        val tile2 = game.setTileTerrain(HexCoord(0,1), Constants.grassland)
        tile2.setImprovement("Farm")
        Assert.assertTrue(tile2.stats.getTileStats(city, civInfo).gold == 4f)
    }
    
    @Test
    fun statsFromTilesWithout() {
        game.makeHexagonalMap(3)
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val building = game.createBuilding("[+4 Gold] from [${Constants.grassland}] tiles without [${Constants.forest}] [in this city]")
        city.cityConstructions.addBuilding(building)

        val tile2 = game.setTileTerrain(HexCoord(0,1), Constants.grassland)
        game.addTileToCity(city, tile2)
        Assert.assertEquals(4f, tile2.stats.getTileStats(city, civInfo).gold, 0.005f)

        val tile3 = game.setTileTerrainAndFeatures(HexCoord(0,2), Constants.grassland, Constants.forest)
        game.addTileToCity(city, tile3)
        Assert.assertFalse(tile3.stats.getTileStats(city, civInfo).gold == 4f)
    }

    @Test
    fun statsFromObject() {
        game.makeHexagonalMap(1)
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, initialPopulation = 2)
        val specialist = game.createSpecialist()
        val building = game.createBuilding("[+3 Faith] from every [${specialist}]")

        city.cityConstructions.addBuilding(building)
        city.population.specialistAllocations[specialist] = 2

        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Specialists"]!!.faith == 6f)

        city.cityConstructions.removeBuilding(building)
        val building2 = game.createBuilding("[+3 Faith] from every [${Constants.grassland}]")
        city.cityConstructions.addBuilding(building2)

        val tile2 = game.setTileTerrain(HexCoord(0,1), Constants.grassland)
        Assert.assertTrue(tile2.stats.getTileStats(city, civInfo).faith == 3f)

        city.cityConstructions.removeBuilding(building2)

        val emptyBuilding = game.createBuilding()

        val building3 = game.createBuilding("[+3 Faith] from every [${emptyBuilding.name}]")
        city.cityConstructions.addBuilding(emptyBuilding)
        city.cityConstructions.addBuilding(building3)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.faith == 3f)
    }

    @Test
    fun statsFromTradeRoute() {
        game.makeHexagonalMap(3)
        val civInfo = game.addCiv("[+30 Science] from each Trade Route")
        civInfo.tech.addTechnology("The Wheel") // Required to form trade routes
        val tile1 = game.getTile(HexCoord.Zero)
        val tile2 = game.getTile(HexCoord(0,2))
        tile1.roadStatus = RoadStatus.Road
        tile2.roadStatus = RoadStatus.Road
        @Suppress("UNUSED_VARIABLE")
        val city1 = game.addCity(civInfo, tile1)
        val city2 = game.addCity(civInfo, tile2)
        val inBetweenTile = game.getTile(HexCoord(0,1))
        inBetweenTile.roadStatus = RoadStatus.Road
        civInfo.cache.updateCitiesConnectedToCapital()
        city2.cityStats.update()

        Assert.assertTrue(city2.cityStats.finalStatList["Trade routes"]!!.science == 30f)
    }

    @Test
    fun statsFromPolicies() {
        game.makeHexagonalMap(3)
        val civInfo = game.addCiv("[+30 Science] per [2] social policies adopted")
        val policiesToAdopt = listOf("Tradition", "Aristocracy", "Legalism")
        civInfo.policies.freePolicies = 3
        for (policyName in policiesToAdopt) {
            val policy = game.ruleset.policies[policyName]!!
            civInfo.policies.adopt(policy)
        }
        Assert.assertTrue(civInfo.stats.getStatMapForNextTurn()["Policies"]!!.science == 30f)
    }

    @Test
    fun uniqueTypeOneTimeAdoptPolicyOrBelief() {
        val civ = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civ, tile, true)

        // Policy
        Assert.assertFalse(civ.policies.isAdopted("Legalism"))
        city.cityConstructions.addBuilding(game.createBuilding("Adopt [Legalism]"))
        Assert.assertTrue(civ.policies.isAdopted("Legalism"))

        // Belief
        Assert.assertFalse(civ.religionManager.religion?.hasBelief("Dance of the Aurora") ?: false)
        city.cityConstructions.addBuilding(game.createBuilding("Adopt [Dance of the Aurora]")) // Expected to not work, since we require a Religion
        Assert.assertFalse(civ.religionManager.religion?.hasBelief("Dance of the Aurora") ?: false)
        game.addReligion(civ) // With the Religion, we should be able to adopt the belief
        Assert.assertFalse(civ.religionManager.religion?.hasBelief("Dance of the Aurora") ?: false)
        city.cityConstructions.addBuilding(game.createBuilding("Adopt [Dance of the Aurora]"))
        Assert.assertTrue(civ.religionManager.religion?.hasBelief("Dance of the Aurora") ?: false)
    }

    @Test
    fun statsFromGlobalCitiesFollowingReligion() {
        val civ1 = game.addCiv()
        val religion = game.addReligion(civ1)
        val belief = game.createBelief(BeliefType.Founder, "[+30 Science] for each global city following this religion")
        religion.addBeliefs(listOf(belief))
        val civ2 = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val cityOfCiv2 = game.addCity(civ2, tile, initialPopulation = 1) // Need someone to be converted
        cityOfCiv2.religion.addPressure(religion.name, 1000)

        Assert.assertTrue(cityOfCiv2.religion.getMajorityReligionName() == religion.name)

        civ1.updateStatsForNextTurn()

        Assert.assertTrue(civ1.stats.statsForNextTurn.science == 30f)
    }

    @Test
    fun happinessFromGlobalCitiesFollowingReligion() {
        val civ1 = game.addCiv()
        val religion = game.addReligion(civ1)
        val belief = game.createBelief(BeliefType.Founder, "[+42 Happiness] for each global city following this religion")
        religion.addBeliefs(listOf(belief))
        val civ2 = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val cityOfCiv2 = game.addCity(civ2, tile, initialPopulation = 1) // Need someone to be converted
        cityOfCiv2.religion.addPressure(religion.name, 1000)

        civ1.updateStatsForNextTurn()

        val baseHappiness = civ1.getDifficulty().baseHappiness
        // Since civ1 has no cities, there are no other happiness sources
        Assert.assertTrue(civ1.stats.happiness == baseHappiness + 42)
    }

    @Test
    fun statsFromGlobalFollowers() {
        val civ1 = game.addCiv()
        val religion = game.addReligion(civ1)
        val belief = game.createBelief(BeliefType.Founder, "[+30 Science] from every [3] global followers [in all cities]")
        religion.addBeliefs(listOf(belief))
        val civ2 = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val cityOfCiv2 = game.addCity(civ2, tile, initialPopulation = 9) // Need people to be converted
        cityOfCiv2.religion.addPressure(religion.name, 1000000000) // To completely overwhelm the default atheism in a city

        civ1.updateStatsForNextTurn()

        Assert.assertTrue(civ1.stats.statsForNextTurn.science == 90f)
    }

    // endregion

    // region stat percentage bonus providing uniques

    @Test
    fun statPercentBonus() {
        val civ = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civ, tile, true)
        val building = game.createBuilding("[+10 Science]", "[+200]% [Science]")
        city.cityConstructions.addBuilding(building)
        city.cityStats.update()

        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.science == 30f)
    }

    @Test
    fun statPercentBonusCities() {
        val civ = game.addCiv("[+200]% [Science] [in all cities]")
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civ, tile, true)
        val building = game.createBuilding("[+10 Science]")
        city.cityConstructions.addBuilding(building)
        city.cityStats.update()

        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.science == 30f)
    }

    @Test
    fun statPercentFromObject() {
        game.makeHexagonalMap(1)
        val emptyBuilding = game.createBuilding()
        val civInfo = game.addCiv(
                "[+3 Faith] from every [Farm]",
                "[+200]% [Faith] from every [${emptyBuilding.name}]",
                "[+200]% [Faith] from every [Farm]",
            )
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val faithBuilding = game.createBuilding()
        faithBuilding.faith = 3f
        city.cityConstructions.addBuilding(faithBuilding)

        val tile2 = game.setTileTerrain(HexCoord(0,1), Constants.grassland)
        tile2.setImprovement("Farm")
        Assert.assertTrue(tile2.stats.getTileStats(city, civInfo).faith == 9f)

        city.cityConstructions.addBuilding(emptyBuilding)
        city.cityStats.update()

        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.faith == 9f)
    }

    @Test
    fun allStatsPercentFromObject() {
        game.makeHexagonalMap(1)
        val emptyBuilding = game.createBuilding()
        val civInfo = game.addCiv(
                "[+3 Faith] from every [Farm]",
                "[+200]% Yield from every [${emptyBuilding.name}]",
                "[+200]% Yield from every [Farm]",
            )
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val faithBuilding = game.createBuilding()
        faithBuilding.faith = 3f
        city.cityConstructions.addBuilding(faithBuilding)

        val tile2 = game.setTileTerrain(HexCoord(0,1), Constants.grassland)
        tile2.setImprovement("Farm")
        Assert.assertTrue(tile2.stats.getTileStats(city, civInfo).faith == 9f)

        city.cityConstructions.addBuilding(emptyBuilding)
        city.cityStats.update()

        Assert.assertTrue(city.cityStats.finalStatList["Buildings"]!!.faith == 9f)
    }

    @Test
    fun statPercentFromReligionFollowers() {
        game.makeHexagonalMap(1)
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, 1)
        val religion = game.addReligion(civInfo)
        val belief = game.createBelief(BeliefType.Follower, "[+10]% [Faith] from every follower, up to [42]%")
        religion.addBeliefs(listOf(belief))

        city.religion.addPressure(religion.name, 1000000000)

        Assert.assertTrue(city.religion.getMajorityReligionName() == religion.name)

        city.cityStats.update()
        Assert.assertTrue(city.cityStats.statPercentBonusTree.totalStats.faith == 10f)

        city.population.setPopulation(10)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.statPercentBonusTree.totalStats.faith == 42f)
    }

    @Test
    fun bonusStatsFromCityStates() {
        game.makeHexagonalMap(1)
        val civInfo = game.addCiv()
        val cityState = game.addCiv(cityStateType = "Maritime")

        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        val cityStateTile = game.getTile(HexCoord(0,1))
        @Suppress("UNUSED_VARIABLE")
        val cityStateCity = game.addCity(cityState, cityStateTile, true)
        civInfo.diplomacyFunctions.makeCivilizationsMeet(cityState)
        cityState.getDiplomacyManager(civInfo)!!.addInfluence(100f)

        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList[Constants.cityStates]!!.food == 3f)

        val building = game.createBuilding("[+100]% [Food] from City-States")
        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList[Constants.cityStates]!!.food == 6f)
    }

    @Test
    fun statPercentFromTradeRoutes() {
        game.makeHexagonalMap(3)
        val civInfo = game.addCiv("[+30 Science] from each Trade Route", "[+100]% [Science] from Trade Routes")
        civInfo.tech.addTechnology("The Wheel") // Required to form trade routes
        val tile1 = game.getTile(HexCoord.Zero)
        val tile2 =  game.getTile(HexCoord(0,2))
        tile1.roadStatus = RoadStatus.Road
        tile2.roadStatus = RoadStatus.Road
        @Suppress("UNUSED_VARIABLE")
        val city1 = game.addCity(civInfo, tile1)
        val city2 = game.addCity(civInfo, tile2)
        val inBetweenTile =  game.getTile(HexCoord(0,1))
        inBetweenTile.roadStatus = RoadStatus.Road

        civInfo.cache.updateCitiesConnectedToCapital()
        Assert.assertTrue(city2.cityStats.isConnectedToCapital(RoadStatus.Road))

        city2.cityStats.update()
        Assert.assertTrue(city2.cityStats.finalStatList["Trade routes"]!!.science == 60f)
    }


    // endregion

    // region stat nullifying uniques

    @Test
    fun nullifiesStat() {
        game.makeHexagonalMap(1)
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true, 1)

        val building = game.createBuilding("Nullifies [Faith] [in this city]", "[+10 Gold, +10 Faith] [in this city]")
        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList.map { it.value.gold }.sum() >= 10f)
        Assert.assertTrue(city.cityStats.finalStatList.map { it.value.faith }.sum() == 0f)
    }

    @Test
    fun nullifiesGrowth() {
        game.makeHexagonalMap(1)
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true, 1)

        val building = game.createBuilding("Nullifies Growth [in this city]", "[+10 Food, +10 Gold] [in this city]")
        city.cityConstructions.addBuilding(building)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList.map { it.value.gold }.sum() >= 10f)
        Assert.assertTrue(city.cityStats.finalStatList.map { it.value.food }.sum() == 0f)

        city.population.addPopulation(1)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList.map { it.value.food }.sum() == 0f)
    }

    // endregion

    //region production percentage bonus providing uniques based on production

    @Test
    fun percentProductionBuildings() {
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true, 0)

        val buildingToConstruct = game.createBuilding()
        val building = game.createBuilding("[+300]% Production when constructing [${buildingToConstruct.name}] buildings [in all cities]", "[+1 Production]")
        city.cityConstructions.addBuilding(building)
        city.cityConstructions.addToQueue(buildingToConstruct.name)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.statPercentBonusTree.totalStats.production == 300f)
    }

    @Test
    fun percentProductionUnits() {
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true, 0)

        val unitToConstruct = game.createBaseUnit()
        val building = game.createBuilding("[+300]% Production when constructing [${unitToConstruct.name}] units [in all cities]", "[+1 Production]")
        city.cityConstructions.addBuilding(building)
        city.cityConstructions.addToQueue(unitToConstruct.name)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.statPercentBonusTree.totalStats.production == 300f)
    }

    @Test
    fun percentProductionWonders() {
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true, 0)

        // Non-wonder: the "+Production when constructing [X] wonders" bonus should NOT apply
        val nonWonder = game.createBuilding()
        val bonusForNonWonder = game.createBuilding("[+300]% Production when constructing [${nonWonder.name}] wonders [in all cities]", "[+1 Production]")
        city.cityConstructions.addBuilding(bonusForNonWonder)
        city.cityConstructions.addToQueue(nonWonder.name)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.statPercentBonusTree.totalStats.production == 0f)

        // Wonder: the bonus SHOULD apply (buildingType set before any access to `type`, which is lazy)
        val wonder = game.createBuilding().apply { buildingType = Building.BuildingType.Wonder.text }
        val bonusForWonder = game.createBuilding("[+300]% Production when constructing [${wonder.name}] wonders [in all cities]", "[+1 Production]")
        city.cityConstructions.addBuilding(bonusForWonder)
        city.cityConstructions.addToQueue(wonder, addToTop = true)
        city.cityStats.update()
        Assert.assertTrue(city.cityStats.statPercentBonusTree.totalStats.production == 300f)
    }

    @Test
    fun percentProductionBuildingsInCapital() {
        game.makeHexagonalMap(3)
        val civInfo = game.addCiv("[+300]% Production towards any buildings that already exist in the Capital")
        val tile = game.getTile(HexCoord(0,2))
        val city = game.addCity(civInfo, tile, true, 0)
        val city2 = game.addCity(civInfo, game.getTile(HexCoord(0,-2)), initialPopulation = 0)

        val buildingToConstruct = game.createBuilding()
        city2.cityConstructions.addToQueue(buildingToConstruct.name)
        city2.cityStats.update()
        Assert.assertTrue(city2.cityStats.statPercentBonusTree.totalStats.production == 0f)

        city.cityConstructions.addBuilding(buildingToConstruct)
        city2.cityStats.update()
        Assert.assertTrue(city2.cityStats.statPercentBonusTree.totalStats.production == 300f)
    }

    //endregion

    // region Other Global Uniques

    // region growth

    @Test
    fun growthPercentBonusTest() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        // City has 2 food from center -2 from pop, so total of 0
        val building = game.createBuilding("[+100]% growth [in all cities]", "[+2 Food]")
        city.cityConstructions.addBuilding(building)

        city.cityStats.update()
        Assert.assertTrue(city.cityStats.finalStatList["[Buildings] ([Growth])"]!!.equals(Stats(food=2f)))
    }

    @Test
    fun carryOverFoodTest() {
        val civInfo = game.addCiv("[50]% Food is carried over after population increases [in all cities]")
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)

        val foodNecessary = city.population.getFoodToNextPopulation()
        city.population.nextTurn(foodNecessary)

        Assert.assertTrue(city.population.foodStored == (foodNecessary * 0.5f).toInt())
    }


    @Test
    fun foodConsumptionBySpecialistsTest() {
        val civInfo = game.addCiv("[-50]% Food consumption by [Specialists] [in all cities]")
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, initialPopulation = 1)

        val building = game.createBuilding()
        val specialistName = game.createSpecialist()
        building.specialistSlots.add(specialistName, 1)
        city.population.specialistAllocations[specialistName] = 1

        city.cityStats.update()
        print(city.cityStats.finalStatList)
        Assert.assertTrue(city.cityStats.finalStatList["Population"]!!.food == -1f)
    }

    // endregion growth

    // region happiness

    @Test
    fun unhappinessFromCitiesPercentageTest() {
        val civInfo = game.addCiv("[+100]% unhappiness from the number of cities")
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)

        city.cityStats.update()
        println(city.cityStats.happinessList)
        Assert.assertTrue(abs(city.cityStats.happinessList["Cities"]!! - -6f) < epsilon) // Float rounding errors
    }

    @Test
    fun unhappinessFromPopulationTypePercentageChangeTest() {
        val civInfo = game.addCiv("[-50]% Unhappiness from [Population] [in all cities]")
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true, initialPopulation = 4)

        city.cityStats.update()
        println(city.cityStats.happinessList)
        Assert.assertTrue(abs(city.cityStats.happinessList["Population"]!! - -2f) < epsilon)

        val building = game.createBuilding("[-50]% Unhappiness from [Specialists] [in all cities]")
        val specialist = game.createSpecialist()
        building.specialistSlots[specialist] = 2
        city.population.specialistAllocations[specialist] = 2
        city.cityConstructions.addBuilding(building)

        city.cityStats.update()
        println(city.cityStats.happinessList)
        Assert.assertTrue(abs(city.cityStats.happinessList["Population"]!! - -1f) < epsilon)
    }

    /** #16025: a percent Happiness bonus scales the city's happiness sources, not its unhappiness */
    @Test
    fun statPercentBonusAppliesToCityHappiness() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        city.cityConstructions.addBuilding(game.createBuilding("[+2 Happiness]"))
        city.cityStats.update()
        val citiesUnhappiness = city.cityStats.happinessList["Cities"]!!
        Assert.assertEquals(2f, city.cityStats.happinessList["Buildings"]!!, epsilon.toFloat())

        city.cityConstructions.addBuilding(game.createBuilding("[+100]% [Happiness]"))
        city.cityStats.update()
        Assert.assertEquals(4f, city.cityStats.happinessList["Buildings"]!!, epsilon.toFloat())
        Assert.assertEquals(citiesUnhappiness, city.cityStats.happinessList["Cities"]!!, epsilon.toFloat())
    }

    // endregion happiness

    // region Conditionals

    @Test
    fun conditionalDifficulty() {
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true)

        val tests = listOf(
            "<on [Settler] difficulty>" to 0,
            "<on [Chieftain] difficulty>" to 0,
            "<on [Prince] difficulty>" to 1, // TestGame is Prince
            "<on [King] difficulty>" to 0,
            "<on [Emperor] difficulty>" to 0,
            "<on [Settler] difficulty or higher>" to 1,
            "<on [Chieftain] difficulty or higher>" to 1,
            "<on [Prince] difficulty or higher>" to 1,
            "<on [King] difficulty or higher>" to 0,
            "<on [Emperor] difficulty or higher>" to 0,
            "<on [Immortal] difficulty or higher>" to 0,
            "<on [Deity] difficulty or higher>" to 0,
            "<on [Settler] difficulty or lower>" to 0,
            "<on [Chieftain] difficulty or lower>" to 0,
            "<on [Prince] difficulty or lower>" to 1,
            "<on [King] difficulty or lower>" to 1,
            "<on [Emperor] difficulty or lower>" to 1,
            "<on [Immortal] difficulty or lower>" to 1,
            "<on [Deity] difficulty or lower>" to 1,
            "<on [Not Found] difficulty>" to 0,
            "<on [Not Found] difficulty or higher>" to 0,
            "<on [Not Found] difficulty or lower>" to 0
        )

        Assert.assertEquals(civInfo.gold, 0)
        for ((test, expected) in tests) {
            val building = game.createBuilding("Gain [1] [Gold] $test")
            city.cityConstructions.addBuilding(building)
            Assert.assertEquals("Conditional `$test` should be: $expected", civInfo.gold, expected)
            civInfo.addGold(-civInfo.gold) // Reset the gold
        }
    }

    @Test
    fun conditionalFirstCivToAdopt() {
        val civInfo = game.addCiv()
        val city = game.addCity(civInfo, game.getTile(HexCoord.Zero), true)
        // Policy
        civInfo.policies.run {
            freePolicies++
            adopt(getPolicyByName("Tradition"))
        }
        // Belief
        game.addReligion(civInfo)
        civInfo.religionManager.religion?.run {
            addBelief("Ancestor Worship")
            addBelief("Not A Belief")
        }
        val tests = listOf(
            "<if no Civilization has adopted [Oligarchy]>" to 1,
            "<if no Civilization has adopted [Tradition]>" to 0,
            "<if no Civilization has adopted [God of Craftsmen]>" to 1,
            "<if no Civilization has adopted [Not A Policy]>" to 1,
            "<if no Civilization has adopted [Ancestor Worship]>" to 0,
            "<if no Civilization has adopted [Not A Belief]>" to 1,
        )
        Assert.assertEquals(civInfo.gold, 0)
        for ((test, expected) in tests) {
            val building = game.createBuilding("Gain [1] [Gold] $test")
            city.cityConstructions.addBuilding(building)
            Assert.assertEquals("Conditional `$test` should be: $expected", civInfo.gold, expected)
            civInfo.addGold(-civInfo.gold) // Reset the gold
        }
    }

    // endregion

    // region Great Persons
    @Test
    fun statsSpendingGreatPeople() {
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true)
        val unit = game.addUnit("Great Engineer", civInfo, tile)
        val building = game.createBuilding("Gain [250] [Gold] <upon expending a [Great Person] unit>")
        city.cityConstructions.addBuilding(building)

        civInfo.addGold(-civInfo.gold) // reset gold just to be sure

        unit.consume()
        Assert.assertTrue(civInfo.gold == 250)
    }
    // endregion

    // region Gain control over tiles

    @Test
    fun takeOverTilesInCity() {
        game.makeHexagonalMap(5)
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true)
        Assert.assertEquals(7, city.getTiles().count())
        val building = game.createBuilding("Gain control over [8] tiles [in this city]")
        city.cityConstructions.addBuilding(building)
        Assert.assertEquals(15, city.getTiles().count())
    }

    // endregion

    // region Can carry air units

    @Test
    fun testCarryExtraAirUnits() {
        game.makeHexagonalMap(5)
        val civInfo = game.addCiv()
        val tile = game.getTile(HexCoord.Zero)
        val city = game.addCity(civInfo, tile, true)
        Assert.assertEquals(6, city.getMaxAirUnits())
        city.cityConstructions.addBuilding(game.createBuilding("Can carry [6] extra [Air] units <in this city>"))
        Assert.assertEquals(12, city.getMaxAirUnits())
        city.cityConstructions.addBuilding(game.createBuilding("Can carry [-3] extra [Air] units <in this city>"))
        Assert.assertEquals(9, city.getMaxAirUnits())
    }

    // endregion

    // region Reveal entire map

    private val revealEntireMapUnique = Unique("Reveals the entire map")
    private val discoveryGoldUnique =
        "[+100 Gold] for discovering a Natural Wonder (bonus enhanced to [+500 Gold] if first to discover it)"
    private val knownWonderGoldUnique = "[+1 Gold] for every known Natural Wonder"
    private val uponDiscoveringWonderGoldUnique =
        "Gain [250] [Gold] <upon discovering a Natural Wonder>"

    private fun revealEntireMap(civ: Civilization) =
        UniqueTriggerActivation.triggerUnique(revealEntireMapUnique, civ)

    private fun placeNaturalWonder(position: HexCoord, wonderName: String): Tile {
        val tile = game.getTile(position)
        tile.naturalWonder = wonderName
        tile.setTerrainTransients()
        return tile
    }

    private fun setupRevealMapCiv(vararg uniques: String): Civilization {
        game.makeHexagonalMap(5)
        val civ = game.addCiv(*uniques, isPlayer = true)
        game.addCity(civ, game.getTile(HexCoord.Zero), true)
        return civ
    }

    private fun discoveryNotifications(civ: Civilization) =
        civ.notifications.filter { it.text.startsWith("We have discovered [") }

    private fun rewardNotifications(civ: Civilization) =
        civ.notifications.filter { it.text.startsWith("We have received [") }

    private fun assertEntireMapExplored(civ: Civilization) {
        Assert.assertTrue(
            "Revealing the map should explore every tile",
            game.tileMap.values.all { it.isExplored(civ) }
        )
    }

    @Test
    fun revealEntireMapDiscoversRemoteNaturalWonder() {
        val civ = setupRevealMapCiv()
        val wonderTile = placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")

        Assert.assertFalse(wonderTile.isExplored(civ))
        Assert.assertFalse(civ.naturalWonders.contains("Mount Fuji"))
        Assert.assertFalse(civ.viewableTiles.contains(wonderTile))

        Assert.assertTrue(revealEntireMap(civ))

        assertEntireMapExplored(civ)
        Assert.assertTrue(civ.naturalWonders.contains("Mount Fuji"))
        Assert.assertEquals(listOf("Mount Fuji"), civ.naturalWonders)
    }

    @Test
    fun revealEntireMapDoesNotGrantVisionOrMeetCivilizations() {
        val civ = setupRevealMapCiv()
        placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")

        val otherCiv = game.addCiv(isPlayer = true)
        game.addCity(otherCiv, game.getTile(HexCoord(0, -5)), true)
        placeNaturalWonder(HexCoord(4, 0), "Old Faithful")

        val viewableBefore = civ.viewableTiles.toSet()
        val diplomacyBefore = civ.diplomacy.keys.toSet()
        val otherViewableBefore = otherCiv.viewableTiles.toSet()

        Assert.assertTrue(revealEntireMap(civ))

        Assert.assertEquals(viewableBefore, civ.viewableTiles)
        Assert.assertEquals(diplomacyBefore, civ.diplomacy.keys.toSet())
        Assert.assertFalse(civ.knows(otherCiv))
        Assert.assertFalse(otherCiv.knows(civ))
        Assert.assertEquals(otherViewableBefore, otherCiv.viewableTiles)
        Assert.assertFalse(otherCiv.naturalWonders.contains("Mount Fuji"))
        Assert.assertFalse(otherCiv.naturalWonders.contains("Old Faithful"))
        Assert.assertTrue(civ.naturalWonders.contains("Mount Fuji"))
        Assert.assertTrue(civ.naturalWonders.contains("Old Faithful"))
        Assert.assertFalse(game.tileMap.values.all { it.isExplored(otherCiv) })
    }

    @Test
    fun revealEntireMapGrantsFirstDiscoveryRewardsAndKnownWonderStats() {
        val civ = setupRevealMapCiv(discoveryGoldUnique, knownWonderGoldUnique)
        placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")

        Assert.assertEquals(0, civ.gold)
        Assert.assertTrue(revealEntireMap(civ))

        Assert.assertEquals(500, civ.gold)
        Assert.assertTrue(
            civ.stats.getStatMapForNextTurn()["Natural Wonders"]!!.equals(Stats(gold = 1f, happiness = 1f))
        )
        Assert.assertEquals(1, discoveryNotifications(civ).size)
        Assert.assertEquals(1, rewardNotifications(civ).size)
    }

    @Test
    fun revealEntireMapGrantsOrdinaryRewardWhenWonderAlreadyKnown() {
        val civ = setupRevealMapCiv(discoveryGoldUnique, knownWonderGoldUnique)
        placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")

        val otherCiv = game.addCiv()
        otherCiv.naturalWonders.add("Mount Fuji")

        Assert.assertTrue(revealEntireMap(civ))

        Assert.assertEquals(100, civ.gold)
        Assert.assertTrue(
            civ.stats.getStatMapForNextTurn()["Natural Wonders"]!!.equals(Stats(gold = 1f, happiness = 1f))
        )
        Assert.assertEquals(listOf("Mount Fuji"), otherCiv.naturalWonders)
    }

    @Test
    fun revealEntireMapDiscoversEachWonderNameOnce() {
        val civ = setupRevealMapCiv(discoveryGoldUnique)
        placeNaturalWonder(HexCoord(0, 4), "Great Barrier Reef")
        placeNaturalWonder(HexCoord(0, 5), "Great Barrier Reef")
        placeNaturalWonder(HexCoord(4, 0), "Mount Fuji")

        Assert.assertTrue(revealEntireMap(civ))

        Assert.assertEquals(setOf("Great Barrier Reef", "Mount Fuji"), civ.naturalWonders.toSet())
        Assert.assertEquals(2, civ.naturalWonders.size)
        Assert.assertEquals(1000, civ.gold)
        Assert.assertEquals(2, discoveryNotifications(civ).size)
        Assert.assertEquals(2, rewardNotifications(civ).size)

        Assert.assertTrue(revealEntireMap(civ))
        civ.cache.updateViewableTiles()

        Assert.assertEquals(setOf("Great Barrier Reef", "Mount Fuji"), civ.naturalWonders.toSet())
        Assert.assertEquals(2, civ.naturalWonders.size)
        Assert.assertEquals(1000, civ.gold)
        Assert.assertEquals(2, discoveryNotifications(civ).size)
        Assert.assertEquals(2, rewardNotifications(civ).size)
    }

    @Test
    fun revealEntireMapFiresUponDiscoveringNaturalWonderOncePerNewWonder() {
        val civ = setupRevealMapCiv(uponDiscoveringWonderGoldUnique)
        placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")
        placeNaturalWonder(HexCoord(4, 0), "Old Faithful")
        civ.naturalWonders.add("Mount Fuji")

        Assert.assertTrue(revealEntireMap(civ))

        Assert.assertEquals(setOf("Mount Fuji", "Old Faithful"), civ.naturalWonders.toSet())
        Assert.assertEquals(250, civ.gold)
        Assert.assertEquals(1, discoveryNotifications(civ).size)
        Assert.assertEquals(1, civ.notifications.count { it.text.contains("due to discovering a Natural Wonder") })

        Assert.assertTrue(revealEntireMap(civ))
        Assert.assertEquals(250, civ.gold)
        Assert.assertEquals(1, discoveryNotifications(civ).size)
        Assert.assertEquals(1, civ.notifications.count { it.text.contains("due to discovering a Natural Wonder") })
    }

    @Test
    fun revealEntireMapSucceedsWithoutNewDiscoveries() {
        val civ = setupRevealMapCiv(discoveryGoldUnique, uponDiscoveringWonderGoldUnique)

        Assert.assertTrue(revealEntireMap(civ))
        assertEntireMapExplored(civ)
        Assert.assertTrue(civ.naturalWonders.isEmpty())
        Assert.assertEquals(0, civ.gold)
        Assert.assertTrue(discoveryNotifications(civ).isEmpty())
        Assert.assertTrue(rewardNotifications(civ).isEmpty())

        placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")
        civ.naturalWonders.add("Mount Fuji")
        val knownBefore = civ.naturalWonders.toList()

        Assert.assertTrue(revealEntireMap(civ))
        assertEntireMapExplored(civ)
        Assert.assertEquals(knownBefore, civ.naturalWonders)
        Assert.assertEquals(0, civ.gold)
        Assert.assertTrue(discoveryNotifications(civ).isEmpty())
        Assert.assertTrue(rewardNotifications(civ).isEmpty())
    }

    @Test
    fun fountainOfYouthGrantsInBorderHappinessOutsideCityRangeAndTransfersOwner() {
        game.makeHexagonalMap(6)
        val wonderTile = placeNaturalWonder(HexCoord(4, 0), "Fountain of Youth")
        val owner = game.addCiv()
        val spain = game.addCiv("[+100]% Yield from every [Natural Wonder]")
        val ownerCity = game.addCity(owner, game.getTile(HexCoord.Zero))
        val spainCity = game.addCity(spain, game.getTile(HexCoord(5, 0)))

        // Simulate a Citadel capturing the Fountain of Youth 4 tiles away (outside ownerCity.tilesInRange)
        ownerCity.expansion.takeOwnership(wonderTile)
        Assert.assertFalse(wonderTile in ownerCity.tilesInRange)
        Assert.assertEquals(0f, ownerCity.cityStats.happinessList["Tile yields"] ?: 0f, 0f)
        // +1 from discovering the Natural Wonder + 10 from owning Fountain of Youth inside borders
        Assert.assertEquals(11f, owner.stats.getHappinessBreakdown()["Natural Wonders"] ?: 0f, 0f)

        // Transferring ownership to Spain removes the +10 from the previous owner (keeping +1 discovery)
        // and grants Spain +20 via its Natural Wonder yield unique (+1 discovery = 21)
        spainCity.expansion.takeOwnership(wonderTile)
        Assert.assertEquals(1f, owner.stats.getHappinessBreakdown()["Natural Wonders"] ?: 0f, 0f)
        Assert.assertEquals(21f, spain.stats.getHappinessBreakdown()["Natural Wonders"] ?: 0f, 0f)
    }

    @Test
    fun normalSightDoesNotDiscoverWondersOutsideViewableTiles() {
        val civ = setupRevealMapCiv(discoveryGoldUnique, uponDiscoveringWonderGoldUnique)
        val wonderTile = placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")

        civ.cache.updateViewableTiles()

        Assert.assertFalse(civ.viewableTiles.contains(wonderTile))
        Assert.assertFalse(civ.naturalWonders.contains("Mount Fuji"))
        Assert.assertEquals(0, civ.gold)
        Assert.assertFalse(wonderTile.isExplored(civ))
        Assert.assertTrue(civ.viewableTiles.all { it.isExplored(civ) })
    }

    @Test
    fun spectatorRegistersNaturalWondersWithoutRewards() {
        game.makeHexagonalMap(5)
        val spectator = game.addCiv(game.ruleset.nations[Constants.spectator]!!, isPlayer = true)
        placeNaturalWonder(HexCoord(0, 4), "Mount Fuji")

        Assert.assertTrue(revealEntireMap(spectator))

        assertEntireMapExplored(spectator)
        Assert.assertTrue(spectator.naturalWonders.contains("Mount Fuji"))
        Assert.assertEquals(0, spectator.gold)
        Assert.assertTrue(spectator.notifications.none { it.text.contains("discover", ignoreCase = true) })

        spectator.naturalWonders.clear()
        spectator.cache.updateViewableTiles()

        Assert.assertTrue(spectator.naturalWonders.contains("Mount Fuji"))
        Assert.assertEquals(0, spectator.gold)
        Assert.assertTrue(spectator.notifications.none { it.text.contains("discover", ignoreCase = true) })
    }

    // endregion
    
    // region City-State uniques
    private fun setUpAllyOfCityStateWithAllyBonus(allyBonusUnique: String) =
        setUpCivWithCityStateBonus(allyBonusUnique, influence = 100f)

    private fun setUpCivWithCityStateBonus(bonusUnique: String, influence: Float): Civilization {
        game.makeHexagonalMap(3)
        val cityStateType = CityStateType().apply {
            name = "Triggering"
            friendBonusUniques = arrayListOf(bonusUnique)
            allyBonusUniques = arrayListOf(bonusUnique)
        }
        game.ruleset.cityStateTypes[cityStateType.name] = cityStateType
        val cityState = game.addCiv(cityStateType = cityStateType.name)
        game.addCity(cityState, game.getTile(HexCoord(0, 2)))

        val civInfo = game.addCiv()
        game.addCity(civInfo, game.getTile(HexCoord.Zero))
        civInfo.diplomacyFunctions.makeCivilizationsMeet(cityState)
        cityState.getDiplomacyManager(civInfo)!!.addInfluence(influence)
        return civInfo
    }

    @Test
    fun cityStateFriendBonusTriggersUponTurnStart() {
        val civInfo = setUpCivWithCityStateBonus("Free [Warrior] appears <upon turn start>", influence = 40f)
        Assert.assertTrue(civInfo.units.getCivUnits().none { it.name == "Warrior" })

        TurnManager(civInfo).startTurn()

        Assert.assertTrue(civInfo.units.getCivUnits().any { it.name == "Warrior" })
    }

    @Test
    fun cityStateAllyBonusTriggersUponTurnStart() {
        val civInfo = setUpAllyOfCityStateWithAllyBonus("Free [Warrior] appears <upon turn start>")
        Assert.assertTrue(civInfo.units.getCivUnits().none { it.name == "Warrior" })

        TurnManager(civInfo).startTurn()

        Assert.assertTrue(civInfo.units.getCivUnits().any { it.name == "Warrior" })
    }

    @Test
    fun cityStateAllyBonusTriggersUponDeclaringWar() {
        val civInfo = setUpAllyOfCityStateWithAllyBonus("Free [Warrior] appears <upon declaring war on [Major] Civilizations>")
        val enemy = game.addCiv()
        game.addCity(enemy, game.getTile(HexCoord(0, -2)))
        civInfo.diplomacyFunctions.makeCivilizationsMeet(enemy)
        Assert.assertTrue(civInfo.units.getCivUnits().none { it.name == "Warrior" })

        civInfo.getDiplomacyManager(enemy)!!.declareWar()

        Assert.assertTrue(civInfo.units.getCivUnits().any { it.name == "Warrior" })
    }

    @Test
    fun cityStateBNWGunboatDiplomacyInfluenceGainTest() {
        // when
        game.makeHexagonalMap(5)
        val cityState = game.addCiv(cityStateType = "Cultured")
        val cityStateCapitalTile = game.getTile(HexCoord.Zero)
        game.addCity(cityState, cityStateCapitalTile)
        
        val normalCiv = game.addCiv()
        val bullyCiv = game.addCiv(
            "Gain [5] Influence per turn with City-States you could demand tribute from"
        )

        game.addUnit("Giant Death Robot", normalCiv, game.getTile(-2, 0))
        game.addUnit("Giant Death Robot", bullyCiv, game.getTile(2, 0))

        val normalDM = cityState.getDiplomacyManager(normalCiv)
        val bullyDM = cityState.getDiplomacyManager(bullyCiv)
        normalDM!!.nextTurn()
        bullyDM!!.nextTurn()
        
        // then
        Assert.assertTrue(bullyDM.getInfluence() > normalDM.getInfluence())
        Assert.assertTrue(bullyDM.getInfluence() >= 5)
    }

    @Test
    fun cityStateBNWGunboatDiplomacyDreadfulTributeTest() {
        // when
        game.makeHexagonalMap(5)
        val cityState = game.addCiv(cityStateType = "Cultured")
        val cityStateCapitalTile = game.getTile(HexCoord.Zero)
        game.addCity(cityState, cityStateCapitalTile)

        val bullyCiv = game.addCiv(
            "Units are [+25]% more effective at intimidating City-States"
        )

        game.addUnit("Pikeman", bullyCiv, game.getTile(2, 0))

        val bullyTributeRank = CityStateFunctions(cityState)
            .getTributeModifiers(bullyCiv, false)["Military Rank"]
        val bullyTributeForce = CityStateFunctions(cityState)
            .getTributeModifiers(bullyCiv, false)["Military near City-State"]
        val bullyTributeExtra = CityStateFunctions(cityState)
            .getTributeModifiers(bullyCiv, false)["Intimidation bonus"]
        
        // then
        Assert.assertTrue(bullyTributeRank != null
            && bullyTributeForce != null
            && bullyTributeExtra != null
            && (bullyTributeExtra!!.toFloat() / (bullyTributeRank!! + bullyTributeForce!!).toFloat()) == 0.25f
        )
    }

    // endregion

}
