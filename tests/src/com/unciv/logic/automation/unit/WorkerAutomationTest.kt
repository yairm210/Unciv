package com.unciv.logic.automation.unit

import com.unciv.view.GameView
import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.automation.civilization.NextTurnAutomation
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.managers.TurnManager
import com.unciv.logic.map.TileMap
import com.unciv.logic.map.tile.RoadStatus
import com.unciv.logic.map.tile.Tile
import com.unciv.models.stats.Stat
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
internal class WorkerAutomationTest {
    private lateinit var workerAutomation: WorkerAutomation
    private lateinit var civInfo: Civilization

    val testGame = TestGame()

    @Before
    fun setUp() {
        UncivGame.Current.settings.useAStarPathfinding = true
        testGame.makeHexagonalMap(7)
        civInfo = testGame.addCiv()
        workerAutomation = WorkerAutomation(civInfo, 3)
    }

    @Test
    fun `should replace already existing improvement to enable resource`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf(RoadStatus.Road.name, "Farm", "Mine")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }
        civInfo.tech.techsResearched.add(testGame.ruleset.tileResources["Iron"]!!.revealedBy!!)

        testGame.addCity(civInfo, testGame.tileMap[0,0])

        val currentTile = testGame.tileMap[1,1] // owned by city
        currentTile.setImprovementBasic("Farm") // Set existing improvement
        currentTile.setTileResource("Iron") // This tile also has a resource needs to be enabled by a building a Mine

        val mapUnit = testGame.addUnit("Worker", civInfo, currentTile)

        // Act
        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(mapUnit), hashSetOf(), AutomationCache())

        // Assert
        assertEquals("Worker should have replaced already existing improvement 'Farm' with 'Mine' to enable 'Iron' resource",
            "Mine", currentTile.improvementInProgress
        )
        assertTrue(currentTile.turnsToImprovement > 0)
    }

    @Test
    fun `should remove terrain feature enable resource`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf("Remove Forest", "Plantation")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        testGame.addCity(civInfo, testGame.tileMap[0,0])

        val currentTile = testGame.tileMap[1,1]
        currentTile.addTerrainFeature("Hill")
        currentTile.addTerrainFeature("Forest")
        currentTile.setTileResource("Citrus")
        currentTile.resourceAmount = 1

        val mapUnit = testGame.addUnit("Worker", civInfo, currentTile)

        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(mapUnit), hashSetOf(), AutomationCache())

        assertEquals("Worker should begun removing the forest to clear a luxury resource but didn't",
            "Remove Forest", currentTile.improvementInProgress
        )
        assertTrue(currentTile.turnsToImprovement > 0)
    }

    @Test
    fun `should build improvement on unseen resource`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf(RoadStatus.Road.name, "Farm")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        val currentTile = testGame.tileMap[1,1]
        val city = testGame.addCity(civInfo, testGame.tileMap[0,0])
        // Currently worked tile is prioritized for worker actions
        city.clearWorkedTiles()
        city.workTile(currentTile)

        currentTile.baseTerrain = Constants.grassland
        currentTile.setTileResource("Iron")

        val mapUnit = testGame.addUnit("Worker", civInfo, currentTile)

        // Act
        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(mapUnit), hashSetOf(), AutomationCache())

        // Assert
        assertEquals("Worker should be buliding a farm under 'Iron' resource because it can't see it and has nothing else to do",
            "Farm", currentTile.improvementInProgress
        )
        assertTrue(currentTile.turnsToImprovement > 0)
    }
    
    @Test
    fun `should prioritise better tiles`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf(RoadStatus.Road.name, "Farm", "Mine")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        testGame.addCity(civInfo, testGame.tileMap[0,0])
        for (tile in testGame.tileMap[0,0].getTilesInDistance(3)) {
            tile.baseTerrain = Constants.grassland
        }

        val currentTile = testGame.tileMap[1,1]
        currentTile.baseTerrain = Constants.grassland
        currentTile.addTerrainFeature(Constants.hill)
        currentTile.setTileResource("Gold Ore")

        val mapUnit = testGame.addUnit("Worker", civInfo, currentTile)

        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(mapUnit), hashSetOf(), AutomationCache())

        assertEquals("Worker should be buliding a mine on the Gold Ore luxury resource",
            "Mine", currentTile.improvementInProgress
        )
        assertTrue(currentTile.turnsToImprovement > 0)
    }

    /** Places a Worker on a tile with an improvement in progress that is unavailable next to a Mine
     *  @return the tile the Worker is on */
    private fun setupImprovementUnavailableNextToMine(): Tile {
        for (improvement in listOf("Farm", "Mine")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        val city = testGame.addCity(civInfo, testGame.tileMap[0,0])
        val currentTile = testGame.tileMap[1,1]
        for (tile in testGame.tileMap[0,0].getTilesInDistance(3)) tile.baseTerrain = Constants.grassland
        city.clearWorkedTiles()
        city.workTile(currentTile)

        val improvement = testGame.createTileImprovement("[+3 Food]", "Unavailable <in tiles adjacent to [Mine] tiles>")
        improvement.turnsToBuild = 5
        improvement.terrainsCanBeBuiltOn = listOf(Constants.grassland)
        currentTile.queueImprovement(improvement.name, 3)

        testGame.addUnit("Worker", civInfo, currentTile)
        return currentTile
    }

    @Test
    fun `should replace improvement in progress that became unavailable`() {
        val currentTile = setupImprovementUnavailableNextToMine()
        currentTile.neighbors.first { !it.isCityCenter() }.setImprovementBasic("Mine")

        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(currentTile.civilianUnit!!), hashSetOf(), AutomationCache())

        assertEquals("Worker should have switched to a Farm, as it can't finish what was in progress",
            "Farm", currentTile.improvementInProgress
        )
    }

    @Test
    fun `should continue improvement in progress that is still available`() {
        val currentTile = setupImprovementUnavailableNextToMine()
        val improvementInProgress = currentTile.improvementInProgress

        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(currentTile.civilianUnit!!), hashSetOf(), AutomationCache())

        assertEquals(improvementInProgress, currentTile.improvementInProgress)
        assertEquals("Work already done should not be lost", 3, currentTile.turnsToImprovement)
    }

    @Test
    fun `should continue improvement in progress that is unique to another civ`() {
        val currentTile = setupImprovementUnavailableNextToMine()
        val improvement = currentTile.getTileImprovementInProgress()!!
        improvement.uniqueTo = testGame.addCiv().civName
        assertFalse("Our civ should not be able to start this improvement",
            currentTile.improvementFunctions.canBuildImprovement(improvement, civInfo.state))

        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(currentTile.civilianUnit!!), hashSetOf(), AutomationCache())

        assertEquals(improvement.name, currentTile.improvementInProgress)
        assertEquals("Work already done should not be lost", 3, currentTile.turnsToImprovement)
    }

    @Test
    fun `should build improvements in turns`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf(RoadStatus.Road.name, "Farm")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        val centerTile = testGame.tileMap[0,0] // owned by city
        val city = testGame.addCity(civInfo, centerTile)
        civInfo.addGold(100000000)
        for (tile in centerTile.getTilesInDistanceRange(2..3)) {
            city.expansion.buyTile(tile)
        }
        for (tile in centerTile.getTilesInDistance(3)) {
            tile.baseTerrain = Constants.plains
        }
        city.reassignAllPopulation()
        val worker = testGame.addUnit("Worker", civInfo, centerTile)
        for(i in 0..37) {
            worker.currentMovement = 2f
            for (unit in civInfo.units.getCivUnits()) {
                // Disband any workers that may have been built in this time period
                if (unit != worker && unit.isCivilian()) {
                    unit.disband()
                }
            }
            // Prevent any sort of worker spawning
            civInfo.addGold(-civInfo.gold)
            civInfo.policies.freePolicies = 0
            civInfo.addStat(Stat.Science, - 100000)
            
            NextTurnAutomation.automateCivMoves(civInfo)
            TurnManager(civInfo).endTurn()
            // Invalidate WorkerAutomationCache
            testGame.gameInfo.turns++

            // Set the population back to 1
            if (city.population.population != 1)
                city.population.addPopulation( 1 - city.population.population)
        }

        var finishedCount = 0      
        var inProgressCount = 0
        for (tile in centerTile.getTilesInDistance(3)) {
            if (tile.improvement != null && !tile.isCityCenter()) finishedCount++
            if (tile.turnsToImprovement != 0) inProgressCount++
        }
        
        val maxShouldBeInProgress = 1
        assertTrue("Worker improvements in progress was greater than $maxShouldBeInProgress, actual: $inProgressCount",
            inProgressCount <= maxShouldBeInProgress)
        val minShouldHaveFinished = 5
        assertTrue("Worker should have built at least $minShouldHaveFinished improvements but only built $finishedCount",
            finishedCount >= minShouldHaveFinished)
    }

    @Test
    fun `should build improvements in turns without roads`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf("Farm")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        val city1 = testGame.addCity(civInfo, testGame.tileMap[-2,1])
        val city2 = testGame.addCity(civInfo, testGame.tileMap[2,-1])
        val cities = listOf(city1, city2)
        civInfo.addGold(100000000)
        for (city in cities) {
            for (tile in city.getCenterTile().getTilesInDistance(3)) {
                if (tile.owningCity == null)
                    city.expansion.buyTile(tile)
                tile.baseTerrain = Constants.grassland
            }
        }
        for (city in cities) {
            // Make sure that the worker know which tiles to work on first
            city.reassignAllPopulation()
        }
        val worker = testGame.addUnit("Worker", civInfo, city1.getCenterTile())
        for(i in 0..37) {
            worker.currentMovement = 2f
            for (unit in civInfo.units.getCivUnits()) {
                // Disband any workers that may have been built in this time period
                if (unit != worker && unit.isCivilian()) {
                    unit.disband()
                }
            }
            // Prevent any sort of worker spawning
            civInfo.addGold(-civInfo.gold)
            civInfo.policies.freePolicies = 0
            civInfo.addStat(Stat.Science, - 100000)
            
            NextTurnAutomation.automateCivMoves(civInfo)
            TurnManager(civInfo).endTurn()
            // Invalidate WorkerAutomationCache
            testGame.gameInfo.turns++
            for (city in cities) {
                // Set the population back to 1
                if (city.population.population != 1)
                    city.population.addPopulation( 1 - city.population.population)
            }
        }

        var finishedCount = 0
        var inProgressCount = 0
        val checkedTiles = HashSet<Tile>()
        for (city in cities) {
            for (tile in city.getCenterTile().getTilesInDistance(3)) {
                if (checkedTiles.contains(tile)) continue
                if (tile.improvement != null && !tile.isCityCenter()) finishedCount++
                if (tile.turnsToImprovement != 0) inProgressCount++
                checkedTiles.add(tile)
            }
        }

        // This could be wrong for a few reasons, here are a few hints:
        // If workers prioritize tiles that have a polulation working on them and the working population 
        // swiches each turn, the worker will try and build multiple improvements at once.
        val maxShouldBeInProgress = 1
        assertTrue("Worker improvements in progress was greater than $maxShouldBeInProgress, actual: $inProgressCount",
            inProgressCount <= maxShouldBeInProgress)
        val minShouldHaveFinished = 5
        assertTrue("Worker should have built at least $minShouldHaveFinished improvements but only built $finishedCount",
            finishedCount >= minShouldHaveFinished)
    }

    @Test
    fun `should build roads in turns`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf(RoadStatus.Road.name)) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }
        civInfo.tech.techsResearched.remove(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)

        val city1 = testGame.addCity(civInfo, testGame.tileMap[3,3])
        val city2 = testGame.addCity(civInfo, testGame.tileMap[-3,-3])
        // preexisting road along half, just to complicate things
        testGame.tileMap[3,3].setRoadStatus(RoadStatus.Railroad, civInfo)
        testGame.tileMap[2,2].setRoadStatus(RoadStatus.Railroad, civInfo)
        testGame.tileMap[1,1].setRoadStatus(RoadStatus.Railroad, civInfo)
        testGame.tileMap[0,0].setRoadStatus(RoadStatus.Railroad, civInfo)
        //testGame.tileMap[1,1].setRoadStatus(RoadStatus.Railroad, civInfo)
        val cities = listOf(city1, city2)
        civInfo.addGold(100000000)
        for (city in cities) {
            for (tile in city.getCenterTile().getTilesInDistance(3)) {
                if (tile.owningCity == null)
                    city.expansion.buyTile(tile)
            }
        }
        for (city in cities) {
            // Make sure that we want to build a road between the cities
            city.population.addPopulation( 10)
            // Need to make sure that we have gold per turn to want to build the roads
            city.cityConstructions.addBuilding("Stock Exchange")
            city.cityConstructions.addBuilding("Stock Exchange")
            city.cityConstructions.addBuilding("Stock Exchange")
        }
        val worker = testGame.addUnit("Worker", civInfo, city1.getCenterTile())
        for(i in 0..24) {
            worker.currentMovement = 2f
            for (unit in civInfo.units.getCivUnits()) {
                // Disband any workers that may have been built in this time period
                if (unit != worker && unit.isCivilian()) {
                    unit.disband()
                }
            }
            // Prevent any sort of worker spawning
            civInfo.addGold(-civInfo.gold)
            civInfo.policies.freePolicies = 0

            NextTurnAutomation.automateCivMoves(civInfo)
            TurnManager(civInfo).endTurn()
            // Invalidate WorkerAutomationCache
            testGame.gameInfo.turns++
            // Because the civ will annoyingly try to research it again
            civInfo.tech.techsResearched.remove(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        }

        var finishedCount = 0
        var inProgressCount = 0
        for (tile in testGame.tileMap[0,0].getTilesInDistance(5)) {
            if (tile.roadStatus != RoadStatus.None && !tile.isCityCenter()) finishedCount++
            if (tile.turnsToImprovement != 0) inProgressCount++
        }

        val maxShouldBeInProgress = 1
        assertTrue("Worker roads in progress was greater than $maxShouldBeInProgress, actual: $inProgressCount",
            inProgressCount <= maxShouldBeInProgress)
        val minShouldHaveFinished = 5
        assertTrue("Worker should have built $minShouldHaveFinished roads but only built $finishedCount",
            finishedCount >= minShouldHaveFinished)
        civInfo.cache.updateCitiesConnectedToCapital()
        assertTrue("Worker should have built roads to connect the two cities", city2.isConnectedToCapital())
    }

    @Test @Ignore
    fun `should connect small cities with roads despite competing farm tiles`() {
        // Regression test for https://github.com/yairm210/Unciv/issues/15417 (report 3):
        // automated workers used to all but ignore connecting small/new cities with roads,
        // preferring farms and mines almost indefinitely. See connectRoadPriorityOffset.
        //
        // Farm tech is deliberately kept available (unlike the older `should build roads in turns`
        // test, which removes it) so this test actually exercises the road-vs-farm priority
        // competition the offset change is meant to fix, rather than only reaching the road via
        // the tryConnectingCities last-resort fallback.
        for (improvement in listOf(RoadStatus.Road.name, "Farm")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }

        val city1 = testGame.addCity(civInfo, testGame.tileMap[3, 3])
        val city2 = testGame.addCity(civInfo, testGame.tileMap[-3, -3])
        val cities = listOf(city1, city2)
        civInfo.addGold(100000000)
        for (city in cities) {
            for (tile in city.getCenterTile().getTilesInDistance(3)) {
                if (tile.owningCity == null)
                    city.expansion.buyTile(tile)
                tile.baseTerrain = Constants.grassland // plenty of farmable tiles to compete with the road
            }
        }
        // Cities are founded at population 1 by default - deliberately left at that "early game"
        // floor, since that's exactly the case that used to never get roads prioritized.

        val worker = testGame.addUnit("Worker", civInfo, city1.getCenterTile())
        for (i in 0..37) {
            worker.currentMovement = 2f
            for (unit in civInfo.units.getCivUnits()) {
                // Disband any workers that may have been built in this time period
                if (unit != worker && unit.isCivilian()) {
                    unit.disband()
                }
            }
            // Prevent any sort of worker spawning
            civInfo.addGold(-civInfo.gold)
            civInfo.policies.freePolicies = 0

            NextTurnAutomation.automateCivMoves(civInfo)
            TurnManager(civInfo).endTurn()
            // Invalidate WorkerAutomationCache
            testGame.gameInfo.turns++
            for (city in cities) {
                // Keep population at the "early game" floor this test is about
                if (city.population.population != 1)
                    city.population.addPopulation(1 - city.population.population)
            }
        }

        civInfo.cache.updateCitiesConnectedToCapital()
        assertTrue(
            "A single worker should connect two small (population 1), nearby cities with roads " +
                "within a reasonable number of turns, even with farmable tiles competing for its attention",
            city2.isConnectedToCapital()
        )
    }

    @Test
    fun `should repair pillaged tile`() {
        // Add the needed tech to construct the improvements below
        for (improvement in listOf("Mine")) {
            civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements[improvement]!!.techRequired!!)
        }
        civInfo.tech.techsResearched.add(testGame.ruleset.tileResources["Iron"]!!.revealedBy!!)

        testGame.addCity(civInfo, testGame.tileMap[0,0])

        val currentTile = testGame.tileMap[1,1] // owned by city
        currentTile.setTileResource("Iron") // This tile also has a resource needs to be enabled by a building a Mine
        currentTile.setImprovement("Mine")
        currentTile.setPillaged()

        val mapUnit = testGame.addUnit("Worker", civInfo, currentTile)

        // Act
        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(mapUnit), hashSetOf(), AutomationCache())

        // Assert
        assertEquals("Worker should try to repair the mine",
            "Repair", currentTile.improvementInProgress
        )
        assertTrue(currentTile.turnsToImprovement > 0)
    }


    @Test
    fun `automated workers should not target CreatesOneImprovement markers`() {
        civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        val city = testGame.addCity(civInfo, testGame.tileMap[0,0])

        val workerTile = city.getCenterTile()
        val markedTile = testGame.tileMap[1,1]
        markedTile.baseTerrain = Constants.grassland
        markedTile.improvementFunctions.markForCreatesOneImprovement("Farm")

        val worker = testGame.addUnit("Worker", civInfo, workerTile)
        worker.currentMovement = 2f

        workerAutomation.automateWorkerAction(GameView(civInfo.gameInfo, civInfo).getMapUnitView(worker), hashSetOf(), AutomationCache())

        assertNotEquals(
            "Automated worker should not move onto a CreatesOneImprovement marker",
            markedTile,
            worker.getTile()
            )
        assertTrue(
            "CreatesOneImprovement marker should remain on the district tile",
            markedTile.isMarkedForCreatesOneImprovement()
            )
        assertEquals("Automated worker should leave CreatesOneImprovement marker unchanged",
            "Farm", markedTile.improvementInProgress)
        assertEquals("Automated worker should not convert CreatesOneImprovement marker into normal worker progress",
            -1, markedTile.turnsToImprovement)
    }

    @Test
    fun `worker orders should not overwrite CreatesOneImprovement markers`() {
        civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        testGame.addCity(civInfo, testGame.tileMap[0,0])

        val markedTile = testGame.tileMap[1,1]
        markedTile.baseTerrain = Constants.grassland
        markedTile.improvementFunctions.markForCreatesOneImprovement("Farm")

        val worker = testGame.addUnit("Worker", civInfo, markedTile)
        val farm = testGame.ruleset.tileImprovements["Farm"]!!

        markedTile.startWorkingOnImprovement(farm, civInfo, worker)

        assertEquals("Farm", markedTile.improvementInProgress)
        assertEquals(-1, markedTile.turnsToImprovement)
    }

    @Test
    fun `idle worker travels to help another city that already has a worker when multiple tiles need work`() {
        civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        for (tile in testGame.tileMap.values) {
            tile.baseTerrain = Constants.grassland
            tile.setTerrainTransients()
            tile.setExplored(civInfo, true)
        }

        val developedCity = testGame.addCity(civInfo, testGame.tileMap[-4, 0])
        for (tile in developedCity.getTiles()) {
            if (!tile.isCityCenter()) tile.setImprovementBasic("Farm")
        }

        val undevelopedCity = testGame.addCity(civInfo, testGame.tileMap[4, 0])
        // Already has 1 worker, but has 6 unimproved tiles around it
        testGame.addUnit("Worker", civInfo, undevelopedCity.getCenterTile())

        val idleWorkerStart = developedCity.getCenterTile()
        val idleWorker = testGame.addUnit("Worker", civInfo, idleWorkerStart)
        idleWorker.currentMovement = 2f

        workerAutomation.automateWorkerAction(
            GameView(civInfo.gameInfo, civInfo).getMapUnitView(idleWorker),
            hashSetOf(),
            AutomationCache()
        )

        assertTrue(
            "Idle worker in developed city should travel toward undeveloped city instead of staying idle, stayed at ${idleWorker.getTile().position}",
            idleWorker.getTile().aerialDistanceTo(undevelopedCity.getCenterTile()) < idleWorkerStart.aerialDistanceTo(undevelopedCity.getCenterTile())
        )
    }

    @Test
    fun `idle worker travels to unimproved tile beyond 3 tiles inside its own city`() {
        civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        for (tile in testGame.tileMap.values) {
            tile.baseTerrain = Constants.grassland
            tile.setTerrainTransients()
            tile.setExplored(civInfo, true)
        }

        val city = testGame.addCity(civInfo, testGame.tileMap[0, 0])
        civInfo.addGold(100000)
        city.getCenterTile().forEachTileInDistanceRange(2..3) { tile ->
            city.expansion.buyTile(tile)
        }
        for (tile in city.getTiles()) {
            if (!tile.isCityCenter()) tile.setImprovementBasic("Farm")
        }

        // Leave one tile on the opposite edge (distance 6 from worker at [-3, 0]) unimproved
        val distantTile = testGame.tileMap[3, 0]
        distantTile.removeImprovement()

        val workerStart = testGame.tileMap[-3, 0]
        val worker = testGame.addUnit("Worker", civInfo, workerStart)
        worker.currentMovement = 2f

        workerAutomation.automateWorkerAction(
            GameView(civInfo.gameInfo, civInfo).getMapUnitView(worker),
            hashSetOf(),
            AutomationCache()
        )

        assertTrue(
            "Idle worker should travel toward distant unimproved tile in its own city, stayed at ${worker.getTile().position}",
            worker.getTile().aerialDistanceTo(distantTile) < workerStart.aerialDistanceTo(distantTile)
        )
    }

    @Test
    fun `idle worker does not pile onto an undeveloped city that already has enough workers`() {
        civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        for (tile in testGame.tileMap.values) {
            tile.baseTerrain = Constants.grassland
            tile.setTerrainTransients()
            tile.setExplored(civInfo, true)
        }

        val developedCity = testGame.addCity(civInfo, testGame.tileMap[-4, 0])
        for (tile in developedCity.getTiles()) {
            if (!tile.isCityCenter()) tile.setImprovementBasic("Farm")
        }

        val undevelopedCity = testGame.addCity(civInfo, testGame.tileMap[4, 0])
        // 6 unimproved tiles around the city with 3 workers nearby (needs 3 * 2 + 1 = 7 tiles for a 4th worker)
        testGame.addUnit("Worker", civInfo, undevelopedCity.getCenterTile())
        testGame.addUnit("Worker", civInfo, testGame.tileMap[3, 0])
        testGame.addUnit("Worker", civInfo, testGame.tileMap[4, 1])

        val idleWorkerStart = developedCity.getCenterTile()
        val idleWorker = testGame.addUnit("Worker", civInfo, idleWorkerStart)
        idleWorker.currentMovement = 2f

        workerAutomation.automateWorkerAction(
            GameView(civInfo.gameInfo, civInfo).getMapUnitView(idleWorker),
            hashSetOf(),
            AutomationCache()
        )

        assertEquals(
            "Idle worker should stay home once undeveloped city already has enough workers for its unimproved tiles",
            idleWorkerStart.position,
            idleWorker.getTile().position
        )
    }

    @Test
    fun `cross-continent reserve keeps a home worker on the current continent`() {
        civInfo.tech.techsResearched.add(testGame.ruleset.tileImprovements["Farm"]!!.techRequired!!)
        // Enable embarkation so workers can cross water
        civInfo.tech.techsResearched.add("Optics")
        // Split map into two continents separated by a Coast channel at x == 0
        for (tile in testGame.tileMap.values) {
            tile.baseTerrain = if (tile.position.x == 0) "Coast" else Constants.grassland
            tile.setTerrainTransients()
            tile.setExplored(civInfo, true)
        }
        testGame.tileMap.assignContinents(TileMap.AssignContinentsMode.Reassign)

        val homeCity = testGame.addCity(civInfo, testGame.tileMap[-4, 0])
        for (tile in homeCity.getTiles()) {
            if (!tile.isCityCenter()) tile.setImprovementBasic("Farm")
        }
        testGame.addCity(civInfo, testGame.tileMap[4, 0]) // overseas undeveloped city

        // Only 1 worker on the home continent -> reserve of 1 keeps it home
        val homeWorkerStart = homeCity.getCenterTile()
        val homeWorker = testGame.addUnit("Worker", civInfo, homeWorkerStart)
        homeWorker.currentMovement = 2f

        workerAutomation.automateWorkerAction(
            GameView(civInfo.gameInfo, civInfo).getMapUnitView(homeWorker),
            hashSetOf(),
            AutomationCache()
        )

        assertEquals(
            "Last worker on home continent should stay in reserve instead of crossing the ocean",
            homeWorkerStart.position,
            homeWorker.getTile().position
        )
    }

}
