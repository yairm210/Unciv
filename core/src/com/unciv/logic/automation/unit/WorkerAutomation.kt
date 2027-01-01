package com.unciv.logic.automation.unit

import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.view.TileView
import com.unciv.view.getUnpillagedRoad
import com.unciv.view.hasMovement
import com.unciv.view.shortDisplayName
import com.unciv.view.ForeignCityView
import com.unciv.view.CivView
import com.unciv.view.MapUnitView
import com.unciv.view.GameView
import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.automation.Automation
import com.unciv.logic.automation.unit.UnitAutomation.wander
import com.unciv.logic.city.City
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.MapUnitAction
import com.unciv.logic.civilization.NotificationCategory
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.logic.map.tile.ImprovementBuildingProblem
import com.unciv.logic.map.tile.Tile
import com.unciv.models.UnitActionType
import com.unciv.models.ruleset.tile.ResourceType
import com.unciv.models.ruleset.tile.Terrain
import com.unciv.models.ruleset.tile.TerrainType
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.models.ruleset.tile.TileResource
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.stats.Stat
import com.unciv.models.stats.Stats
import com.unciv.logic.map.mapunit.actions.UnitActions
import com.unciv.logic.map.mapunit.actions.UnitActionsFromUniques
import com.unciv.utils.debug
import yairm210.purity.annotations.Cache
import yairm210.purity.annotations.LocalState
import yairm210.purity.annotations.Readonly
import com.unciv.logic.automation.Timers.Companion.timeThis
import com.unciv.models.Counter

/**
 * Contains the logic for worker automation.
 *
 * This is instantiated from [Civilization.getWorkerAutomation] and cached there.
 *
 * @param civInfo       The Civilization - data common to all automated workers is cached once per Civ
 * @param cachedForTurn The turn number this was created for - a recreation of the instance is forced on different turn numbers
 */
class WorkerAutomation(
    val civInfo: Civilization,
    val cachedForTurn: Int,
    cloningSource: WorkerAutomation? = null
) {
    ///////////////////////////////////////// Cached data /////////////////////////////////////////

    val roadToAutomation = RoadToAutomation(civInfo)
    val roadBetweenCitiesAutomation: RoadBetweenCitiesAutomation =
        RoadBetweenCitiesAutomation(GameView(civInfo.gameInfo, civInfo).civView, cachedForTurn, cloningSource?.roadBetweenCitiesAutomation)

    private val ruleSet = civInfo.gameInfo.ruleset

    /** Terrain features required by tile improvements unique to [civInfo] (e.g. Marsh for Dutch Polder). */
    private val reservedFeatureImprovements: Map<String, List<TileImprovement>> = getReservedFeatureImprovements()

    @Readonly
    private fun getReservedFeatureImprovements(): Map<String, List<TileImprovement>> {
        val result = HashMap<String, MutableList<TileImprovement>>()
        for (imp in civInfo.cache.uniqueImprovements) {
            if (imp.name.startsWith(Constants.remove)) continue
            for (terrain in imp.terrainsCanBeBuiltOn) {
                if (ruleSet.terrains[terrain]?.type != TerrainType.TerrainFeature) continue
                @LocalState val improvements = result.getOrPut(terrain) { ArrayList() }
                improvements.add(imp)
            }
        }
        return result
    }



    //todo: UnitMovement.canReach still very expensive and could benefit from caching, it's not using BFS


    ///////////////////////////////////////// Helpers /////////////////////////////////////////

    /**
     * Each object has two stages, this first one is checking the basic priority without any improvements.
     * If tilePriority is -1 then it must be a dangerous tile.
     * The improvementPriority and bestImprovement are by default not set.
     * Once improvementPriority is set we have already checked for the best improvement, repairImprovement.
     */
    data class TileImprovementRank(val tilePriority: Float, var improvementPriority: Float? = null,
                                   var bestImprovement: TileImprovement? = null,
                                   var repairImprovment: Boolean? = null)

    @Cache private val tileRankings = HashMap<TileView, TileImprovementRank>()
    
    @Cache private val workersPerCity = Counter<ForeignCityView>()

    ///////////////////////////////////////// Methods /////////////////////////////////////////


    /**
     * Automate one Worker - decide what to do and where, move, start or continue work.
     */
    fun automateWorkerAction(unitView: MapUnitView, dangerousTiles: HashSet<TileView>, cache: AutomationCache): Unit = timeThis("automateWorkerAction") {
        val currentTile = unitView.getTile()
        val currentTileIsCreatesOneImprovementMarker = currentTile.isMarkedForCreatesOneImprovement()
        // Must be called before any getPriority checks to guarantee the local road cache is processed
        val citiesToConnect = roadBetweenCitiesAutomation.getNearbyCitiesToConnect(unitView, cache)
        // Shortcut, we are working a suitable tile, and we're better off minimizing worker-turns by finishing everything on this tile
        if (!currentTileIsCreatesOneImprovementMarker
            && currentTile.improvementInProgress != null && !dangerousTiles.contains(unitView.getTile())
            && getFullPriority(unitView.getTile(), unitView) >= 2) {
            return
        }
        val tileToWork = findTileToWork(unitView, dangerousTiles)

        if (tileToWork != currentTile && tileToWork != null) {
            headTowardsTileToWork(unitView, tileToWork)
            return
        }

        if (!currentTileIsCreatesOneImprovementMarker && currentTile.improvementInProgress != null) return // we're working!

        if (tileToWork == currentTile && tileHasWorkToDo(unitView.getTile(), unitView)) 
            return startWorkOnCurrentTile(unitView)

        // Support Alpha Frontier-Style Workers that _also_ have the "May create improvements on water resources" unique
        if (unitView.hasUnique(UniqueType.CreateWaterImprovements) && automateWorkBoats(unitView)) return

        if (tryHeadTowardsUndevelopedCity(unitView, unitView.getTile(), dangerousTiles)) return

        // Nothing to do, try again to connect cities
        if (roadBetweenCitiesAutomation.tryConnectingCities(unitView, citiesToConnect, cache)) return


        debug("WorkerAutomation: %s -> nothing to do", unitView)
        unitView.tryAddNotification("${unitView.shortDisplayName()} has no work to do.", NotificationCategory.Units, unitView.name, "OtherIcons/Sleep")

        // Idle CS units should wander so they don't obstruct players so much
        if (unitView.civ().isCityState)
            wander(unitView, stayInTerritory = true, tilesToAvoid = dangerousTiles)
    }
    
    @Readonly private fun MapUnitView.closestCity(): ForeignCityView {
        val tile = getTile()
        return tile.owningCity() ?: civ().cities().minBy { tile.aerialDistanceTo(it.getCenterTile()) }
    }

    private fun fillWorkersPerCity(unitView: MapUnitView) {
        if (!workersPerCity.isEmpty()) return
        for (unit in unitView.civ().getUnits().filter { it.hasUnique(UniqueType.BuildImprovements) })
            workersPerCity.add(unit.closestCity(), 1)
    }

    @Readonly
    private fun tileNeedsWorkerInCity(
        tile: TileView,
        unitView: MapUnitView,
        currentTile: TileView,
        dangerousTiles: HashSet<TileView>
    ): Boolean =
        tile.isLand
            && tile != currentTile
            && isAutomationWorkableTile(tile, dangerousTiles, currentTile, unitView)
            && tile.getVisibleUnits().none { it.hasUnique(UniqueType.BuildImprovements) }
            && (tile.improvementIsPillaged || tile.roadIsPillaged || tileHasWorkToDo(tile, unitView))

    private fun tryHeadTowardsUndevelopedCity(
        unitView: MapUnitView,
        currentTile: TileView,
        dangerousTiles: HashSet<TileView>
    ): Boolean = timeThis("WorkerAutomation.tryHeadTowardsUndevelopedCity") {
        val civ = unitView.civ()
        if (civ.cities().isEmpty()) return false

        // First check if the worker's own city has a reachable unimproved tile beyond findTileToWork's 3-tile radius
        val currentContinent = currentTile.getContinent()
        var unreachableContinents: HashSet<Int>? = null
        val owningCity = currentTile.owningCity()
        if (owningCity != null) {
            for (tile in owningCity.getTiles()) {
                if (tile.aerialDistanceTo(currentTile) <= 3) continue
                val continent = tile.getContinent()
                if (unreachableContinents != null && continent in unreachableContinents) continue
                if (!tileNeedsWorkerInCity(tile, unitView, currentTile, dangerousTiles)) continue
                if (!unitView.canReach(tile)) {
                    if (continent != currentContinent) {
                        (unreachableContinents ?: HashSet<Int>(2).also { unreachableContinents = it }).add(continent)
                    }
                    continue
                }
                debug("WorkerAutomation: %s -> head towards distant tile %s in %s", unitView, tile, owningCity.name)
                val previousTile = unitView.getTile()
                unitView.tryHeadTowards(tile)
                if (unitView.hasMovement() && unitView.getTile() != previousTile)
                    unitView.tryDoAction()
                return true
            }
        }

        synchronized(workersPerCity) {
            fillWorkersPerCity(unitView)
            val currentClosestCity = unitView.closestCity()
            // Prefer cities with fewer workers nearby, then closer cities. Allow an idle worker to help
            // any city that still has enough unimproved tiles (~2 per worker, up to MAX_WORKERS_PER_UNDEVELOPED_CITY).
            val candidateCities = civ.cities()
                .filter { it != owningCity }
                .sortedWith(compareBy({ workersPerCity[it] }, { it.getCenterTile().aerialDistanceTo(currentTile) }))

            var canLeaveCurrentContinent: Boolean? = null
            for (city in candidateCities) {
                if (workersPerCity[city] >= MAX_WORKERS_PER_UNDEVELOPED_CITY) continue
                val cityContinent = city.getCenterTile().getContinent()
                if (unreachableContinents != null && cityContinent in unreachableContinents) continue
                if (cityContinent != currentContinent && currentContinent != -1) {
                    val allowedOverseas = canLeaveCurrentContinent ?: run {
                        val citiesOnContinent = civ.cities().count { it.getCenterTile().getContinent() == currentContinent }
                        val reserve = ((citiesOnContinent + 1) / 2).coerceAtLeast(1)
                        val workersByCity = workersPerCity.entries.sumOf { (c, count) ->
                            if (c.getCenterTile().getContinent() == currentContinent) count else 0
                        }
                        val workersOnLand = civ.getUnits().count {
                            it.hasUnique(UniqueType.BuildImprovements) && it.getTile().getContinent() == currentContinent
                        }
                        (minOf(workersByCity, workersOnLand) > reserve).also { canLeaveCurrentContinent = it }
                    }
                    if (!allowedOverseas) continue
                }

                val neededWorkTiles = workersPerCity[city] * 2 + 1
                var workTilesFound = 0
                var targetTile: TileView? = null
                var targetDist = Int.MAX_VALUE
                for (tile in city.getTiles()) {
                    if (!tileNeedsWorkerInCity(tile, unitView, currentTile, dangerousTiles)) continue
                    workTilesFound++
                    val dist = tile.aerialDistanceTo(currentTile)
                    if (dist < targetDist) {
                        targetTile = tile
                        targetDist = dist
                    }
                    if (workTilesFound >= neededWorkTiles) break
                }
                if (workTilesFound < neededWorkTiles || targetTile == null) continue

                val targetContinent = targetTile.getContinent()
                if (unreachableContinents != null && targetContinent in unreachableContinents) continue
                if (!unitView.canReach(targetTile)) {
                    if (targetContinent != currentContinent) {
                        (unreachableContinents ?: HashSet<Int>(2).also { unreachableContinents = it }).add(targetContinent)
                    }
                    continue
                }

                debug("WorkerAutomation: %s -> head towards undeveloped city %s (%s)", unitView, city.name, targetTile)
                workersPerCity.add(currentClosestCity, -1)
                workersPerCity.add(city, +1)
                val previousTile = unitView.getTile()
                unitView.tryHeadTowards(targetTile)
                // re-trigger automation if we've arrived close
                if (unitView.hasMovement() && unitView.getTile() != previousTile)
                    unitView.tryDoAction()
                return true
            }
            return false
        }
    }

    private fun startWorkOnCurrentTile(unitView: MapUnitView) {
        val currentTile = unitView.getTile()
        val tileRanking = tileRankings[currentTile]!!
        if (tileRanking.repairImprovment == true) {
            debug("WorkerAutomation: $unitView -> repairs $currentTile")
            unitView.tryInvokeUnitAction(UnitActionType.Repair)
            return
        }
        
        if (tileRanking.bestImprovement != null) {
            debug("WorkerAutomation: $unitView -> start improving $currentTile")
            unitView.tryStartWorkingOnImprovement(tileRanking.bestImprovement!!)
        } else {
            throw IllegalStateException("We didn't find anything to improve on this tile even though there was supposed to be something to improve!")
        }
    }

    private fun headTowardsTileToWork(
        unitView: MapUnitView,
        tileToWork: TileView,
    ) {
        debug("WorkerAutomation: %s -> head towards %s", unitView, tileToWork)
        val currentTile = unitView.getTile()
        unitView.tryHeadTowards(tileToWork)
        val reachedTile = unitView.getTile()

        if (reachedTile.getNeighbors().any { it == tileToWork }
            && unitView.canSwapTo(tileToWork)
            && !unitView.canMoveTo(tileToWork)
        ) {
            // There must be a unit on the target tile! Let's swap with it.
            unitView.trySwapMoveToTile(tileToWork)
        }

        if (reachedTile != currentTile)  // otherwise, we get a situation where the worker is automated, so it tries to move but doesn't, then tries to automate, then move, etc, forever. Stack overflow exception!
            unitView.tryDoAction()

        // If we have reached a fort tile that is in progress and shouldn't be there, cancel it.
        // TODO: Replace this code entirely and change [chooseImprovement] to not continue building the improvement by default
        if (reachedTile == tileToWork && reachedTile.improvementInProgress == Constants.fort) {
            debug("Replacing fort in progress with new improvement")
            unitView.tryStopWorkingOnImprovement()
        }

        if (!unitView.hasMovement() || reachedTile != tileToWork) return
        
        // If there's move still left, and this is even a tile we want, perform action
        // Unit may stop due to Enemy Unit within walking range during doAction() call

        // tileRankings is updated in getBasePriority, which is only called if isAutomationWorkableTile is true
        // Meaning, there are tiles we can't/shouldn't work, and they won't even be in tileRankings
        if (tileHasWorkToDo(unitView.getTile(), unitView))
            startWorkOnCurrentTile(unitView)
    }

    /**
     * Looks for a worthwhile tile to improve
     * @return Null if no tile to work was found
     */
    @Readonly
    private fun findTileToWork(unitView: MapUnitView, tilesToAvoid: Set<TileView>): TileView? = timeThis("findTileToWork") {
        val currentTile = unitView.getTile()
        val civ = unitView.civ()
        
        if (isAutomationWorkableTile(currentTile, tilesToAvoid, currentTile, unitView)
            && getBasePriority(currentTile, unitView) >= 3
            && (currentTile.improvementIsPillaged || currentTile.roadIsPillaged || hasFalloutEquivalent(currentTile) || tileHasWorkToDo(currentTile, unitView)))
            return currentTile
        
        val workableTilesCenterFirst = currentTile.getExploredTilesInDistance(3)
            .filter {
                val owner = it.getOwner()
                (owner == null || owner == civ || owner.isCityState)
                    && isAutomationWorkableTile(it, tilesToAvoid, currentTile, unitView) 
                    && getTileSelectionPriority(it, unitView) >= 0
            }

        val workableTilesPrioritized = workableTilesCenterFirst.groupBy { getTileSelectionPriority(it, unitView) }
            .asSequence().sortedByDescending { it.key }

        // Search through each group by priority
        // If we can find an eligible best tile in the group lets return that
        // under the assumption that best tile is better than tiles in all lower groups
        for (tilePriorityGroup in workableTilesPrioritized) {
            var bestTile: TileView? = null
            for (tileInGroup in tilePriorityGroup.value.sortedBy { currentTile.aerialDistanceTo(it) }) {
                // These are the expensive calculations (tileCanBeImproved, canReach), so we only apply these filters after everything else it done.
                if (!tileHasWorkToDo(tileInGroup, unitView)) continue
                if (currentTile == tileInGroup) return currentTile
                if (!unitView.canReach(tileInGroup)) continue
                if (bestTile == null || getFullPriority(tileInGroup, unitView) > getFullPriority(bestTile, unitView)) {
                    bestTile = tileInGroup
                }
            }
            if (bestTile != null) {
                return bestTile
            }
        }
        return null
    }

    /**
     * Road tiles may be outside our borders, so their normal tile priority can be lower than nearby
     * improvements even though [getImprovementRanking] gives the planned road a positive value.
     * Use the road plan priority when ordering tile groups so those strategic tiles get considered.
     */
    @Readonly
    private fun getTileSelectionPriority(tile: TileView, unitView: MapUnitView): Float {
        val basePriority = getBasePriority(tile, unitView)
        val roadPlan = roadBetweenCitiesAutomation.tilesOfRoadsMap[tile] ?: return basePriority
        val bestRoad = roadBetweenCitiesAutomation.bestRoadAvailable
        val roadImprovement = bestRoad.improvement(ruleSet) ?: return basePriority

        if (tile.getUnpillagedRoad() >= bestRoad || !unitView.canBuildImprovement(roadImprovement, tile))
            return basePriority

        return maxOf(basePriority, roadPlan.priority)
    }

    @Readonly
    private fun isAutomationWorkableTile(
        tile: TileView,
        tilesToAvoid: Set<TileView>,
        currentTile: TileView,
        unitView: MapUnitView
    ): Boolean {
        val civ = unitView.civ()
        if (tile in tilesToAvoid) return false
        if (tile.isMarkedForCreatesOneImprovement()) return false
        if (!(tile == currentTile
                    || (unitView.getBaseUnit().isCivilian() && (tile.civilianUnit == null || !tile.civilianUnit!!.hasUnique(UniqueType.BuildImprovements)))
                    || (unitView.getBaseUnit().isMilitary && (tile.militaryUnit == null || !tile.militaryUnit!!.hasUnique(UniqueType.BuildImprovements)))))
            return false
        if (tile.owningCity() != null && tile.getOwner() != civ) return false
        if (tile.isCityCenter()) return false
        if (tile in roadBetweenCitiesAutomation.tilesOfRoadsMap) return true
        // Don't try to improve tiles we can't benefit from at all
        val cityWorkRange = tile.getRuleset().modOptions.constants.cityWorkRange
        if (tile.getViewableResource(civ) == null && civ.cities().none { it.getCenterTile().aerialDistanceTo(tile) <= cityWorkRange })
            return false
        val improvement = tile.improvement?.let { tile.getRuleset().tileImprovements[it] }
        if (improvement?.hasUnique(UniqueType.AutomatedUnitsWillNotReplace) == true && !tile.improvementIsPillaged) return false
        return true
    }

    /**
     * Calculate a priority for the tile without accounting for the improvement it'self
     * This is a cheap guess on how helpful it might be to do work on this tile
     */
    @Readonly
    fun getBasePriority(tile: TileView, unitView: MapUnitView): Float {
        val civ = unitView.civ()
        val unitSpecificPriority = 2 - (tile.aerialDistanceTo(unitView.getTile()) / 2.0f).coerceIn(0f, 2f) * 3
        if (tileRankings.containsKey(tile))
            return tileRankings[tile]!!.tilePriority + unitSpecificPriority

        var priority = 0f
        if (tile.getOwner() == civ) {
            priority += 1f // the fact it's inside our borders means we can do something
            if (tile.providesYield()) priority += 2
            if (hasFalloutEquivalent(tile)) priority += 1
            if (tile.terrainFeatures.isNotEmpty()) {
                val lastTerrain = tile.getAllTerrains().last()
                if (lastTerrain.hasUnique(UniqueType.ProductionBonusWhenRemoved)) priority += 0.5f 
                else if (lastTerrain.hasUnique(UniqueType.Vegetation)) priority -= 0.3f
            } // Removing our forests is good for tempo, jungles not as much
            if (tile.getAllTerrains().any { it.hasUnique(UniqueType.FreshWater) }) priority += 1
            // we want our farms up when unlocking Civil Service
        }

        val resource = tile.getViewableResource(civ)
        if (resource != null) {
            priority += 1
            if (resource.resourceType == ResourceType.Luxury) priority += 5
            //luxuries are more important than other types of resources
        }
            
        tileRankings[tile] = TileImprovementRank(priority)
        return priority + unitSpecificPriority
    }

    /**
     * Calculates the priority building the improvement on the tile
     */
    @Readonly
    private fun getImprovementPriority(tile: TileView, unitView: MapUnitView): Float = timeThis("getImprovementPriority") {
        val civ = unitView.civ()
        getBasePriority(tile, unitView)
        @LocalState val rank = tileRankings[tile]
        if (rank!!.improvementPriority == null) {
            // All values of rank have to be initialized
            rank.improvementPriority = -100f
            rank.bestImprovement = null
            rank.repairImprovment = false

            val bestImprovement = chooseImprovement(unitView, tile)
            if (bestImprovement != null) {
                rank.bestImprovement = bestImprovement
                // Increased priority if the improvement has been worked on longer
                val timeSpentPriority = if (tile.improvementInProgress == bestImprovement.name)
                    unitView.getTurnsToBuild(bestImprovement) - tile.turnsToImprovement else 0

                rank.improvementPriority = getImprovementRanking(tile, unitView, rank.bestImprovement!!) + timeSpentPriority
            }

            val currentImprovement = tile.improvement?.let { ruleSet.tileImprovements[it] }
            if (currentImprovement != null && (tile.improvementIsPillaged || tile.roadIsPillaged) && tile.owningCity() != null) {
                // Value repairing higher when it is quicker and is in progress
                var repairBonusPriority = unitView.getTurnsToBuild(tile.getImprovementToRepair()!!) - unitView.getRepairTurns()
                if (tile.improvementInProgress == Constants.repair) repairBonusPriority += unitView.getRepairTurns() - tile.turnsToImprovement

                val repairPriority = repairBonusPriority + Automation.rankStatsValue(tile.getStatDiffForAlternative(setImprovement = currentImprovement), civ)
                if (repairPriority > rank.improvementPriority!!) {
                    rank.improvementPriority = repairPriority
                    rank.bestImprovement = null
                    rank.repairImprovment = true
                }
            }
        }
        // A better tile than this unit can build might have been stored in the cache
        if (!rank.repairImprovment!! && (rank.bestImprovement == null ||
                !unitView.canBuildImprovement(rank.bestImprovement!!, tile))) return -100f
        return rank.improvementPriority!!
    }

    /**
     * Calculates the full priority of the tile
     */
    @Readonly
    private fun getFullPriority(tile: TileView, unitView: MapUnitView): Float {
        return getBasePriority(tile, unitView) + getImprovementPriority(tile, unitView)
    }

    /**
     * Returns the best improvement
     */
    @Readonly
    private fun tileHasWorkToDo(tile: TileView, unitView: MapUnitView): Boolean = timeThis("tileHasWorkToDo") {
        if (getImprovementPriority(tile, unitView) <= 0) return false
        val tileRanking = tileRankings[tile]!!
        if (!(tileRanking.bestImprovement != null || tileRanking.repairImprovment!!))
            throw IllegalStateException("There was an improvementPriority > 0 and nothing to do")
        return true
    }

    /**
     * Determine the improvement appropriate to a given tile and worker
     * Returns null if none is worth it
     * */
    @Readonly
    private fun chooseImprovement(unitView: MapUnitView, 
          tile: TileView, 
          ignoreImprovements: Sequence<TileImprovement> = NO_IGNORED_IMPROVEMENTS
    ): TileImprovement? = timeThis("chooseImprovement") {
        val civ = unitView.civ()
        if (tile.isMarkedForCreatesOneImprovement()) return null
        // You can keep working on half-built improvements, even if they're unique to another civ
        if (tile.improvementInProgress != null) return ruleSet.tileImprovements[tile.improvementInProgress]

        val currentImprovement = tile.improvement?.let { ruleSet.tileImprovements[it] }
        val potentialTileImprovements = ruleSet.tileImprovements.filter {
            !ignoreImprovements.contains(it.value)
                    && unitView.canBuildImprovement(it.value, tile)
                    && tile.canBuildImprovement(it.value, unitView)
                    && !shouldPreserveFeatureForUniqueImprovement(tile, unitView, it.value.name)
                // Properly exclude removing forest and jungle tiles from potentialTileImprovements.
                    && !(UncivGame.Current.settings.stopAutomatedWorkersRemoveVegetation &&
                        tile.getAllTerrains().any { terrain -> terrain.hasUnique(UniqueType.Vegetation) } &&
                        it.value.name.startsWith(Constants.remove) &&
                        civ.isHuman()) // Make sure to only apply this to player automated workers.
        }
        if (potentialTileImprovements.isEmpty()) return null

        val currentTileStats = tile.getTileStats(civ)
        val allBuildableImprovements = potentialTileImprovements.values.asSequence()
            .map { Pair(it, getImprovementRanking(tile, unitView, it, currentTileStats, ignoreImprovements + potentialTileImprovements.values)) }
        var bestBuildableImprovement = allBuildableImprovements
            .filter { it.second > 0f }
            .maxByOrNull { it.second }?.first

        val lastTerrain = tile.getAllTerrains().last()
        val removeNullifyYields = if (lastTerrain.hasUnique(UniqueType.NullifyYields))
            potentialTileImprovements[Constants.remove + lastTerrain.name]
        else null
        if (currentImprovement != null && civ.isHuman() && !UncivGame.Current.settings.automatedWorkersReplaceImprovements
            && UncivGame.Current.worldScreen?.autoPlay?.isAutoPlayingAndFullAutoPlayAI() == false) {
            // Removing fallout restores the tile without replacing its improvement.
            bestBuildableImprovement = removeNullifyYields
        }

        @Readonly fun isRemovable(terrain: Terrain): Boolean =
            potentialTileImprovements.containsKey(Constants.remove + terrain.name)

        val resource = tile.getViewableResource(civ)
        val improvementForResource: TileImprovement? = when {
            resource == null -> null
            
            tile.terrainFeatures.isNotEmpty() &&
                lastTerrain.unbuildable &&
                isRemovable(lastTerrain) &&
                !tile.providesResources(civ) &&
                !isResourceImprovementAllowedOnFeature(tile, resource, potentialTileImprovements)
                    -> potentialTileImprovements[Constants.remove + lastTerrain.name]
            
            else -> resource.getImprovements().asSequence()
                .mapNotNull { potentialTileImprovements[it] }
                .filter { it.name in potentialTileImprovements || it == currentImprovement }
                .maxByOrNull { getImprovementRanking(tile, unitView, it, null, ignoreImprovements + potentialTileImprovements.values) }
        }

        // After gathering all the data, we conduct the hierarchy in one place
        val finalImprovement = when {
            bestBuildableImprovement != null && bestBuildableImprovement.isRoad() -> bestBuildableImprovement
            
            // For bonus resources we just want the highest-yield improvement, not necessarily the resource-yielding improvement
            improvementForResource != null && resource!!.resourceType != ResourceType.Bonus ->
                if (improvementForResource == currentImprovement) removeNullifyYields else improvementForResource
            
            // If this is a resource that HAS an improvement that we can see, but this unit can't build it, don't waste your time
            resource != null &&
                resource.resourceType != ResourceType.Bonus &&
                resource.getImprovements().any() -> removeNullifyYields
            
            bestBuildableImprovement == null -> null

            tile.improvement != null &&
                    getImprovementRanking(tile, unitView, ruleSet.tileImprovements[tile.improvement!!]!!, null, ignoreImprovements + potentialTileImprovements.values)
                    > getImprovementRanking(tile, unitView, bestBuildableImprovement, null, ignoreImprovements + potentialTileImprovements.values)
                -> null // What we have is better, even if it's pillaged we should repair it

            lastTerrain.let {
                isRemovable(it) &&
                    (Automation.rankStatsValue(it, civ) < 0 || it.hasUnique(UniqueType.NullifyYields))
            } -> potentialTileImprovements[Constants.remove + lastTerrain.name]

            else -> bestBuildableImprovement
        }
        return finalImprovement
    }

    /** The ruleset resource on the tile, whether or not the viewer can see it */
    @Readonly private fun TileView.getRawResource(): TileResource? = resource?.let { getRuleset().tileResources[it] }

    /** Preserve features required by this civ's unique improvements (e.g. Marsh for Dutch Polder) unless a
     *  strategic/luxury resource needs clearing or no matching unique improvement can be built on this tile. */
    @Readonly
    private fun shouldPreserveFeatureForUniqueImprovement(
        tile: TileView,
        unitView: MapUnitView,
        improvementName: String
    ): Boolean {
        if (reservedFeatureImprovements.isEmpty()) return false
        if (!improvementName.startsWith(Constants.remove)) return false
        val featureName = improvementName.removePrefix(Constants.remove)
        val uniqueImps = reservedFeatureImprovements[featureName] ?: return false
        if (featureName !in tile.terrainFeatures) return false
        val viewableResource = tile.getViewableResource(unitView.civ())
        if (viewableResource != null && viewableResource.resourceType != ResourceType.Bonus) return false

        val ignorableProblems = if (tile.getOwner() == null)
            // Unowned tiles may be inside our borders by the time the unique improvement is buildable
            setOf(ImprovementBuildingProblem.MissingTech, ImprovementBuildingProblem.OutsideBorders)
        else setOf(ImprovementBuildingProblem.MissingTech)

        for (imp in uniqueImps) {
            if (tile.improvement == imp.name) return true
            if (!unitView.canBuildImprovement(imp, tile)) continue
            val problems = tile.getImprovementBuildingProblems(imp, unitView)
            if (ignorableProblems.containsAll(problems)) return true
        }
        return false
    }

    @Readonly
    private fun getImprovementRanking(
        tile: TileView,
        unitView: MapUnitView,
        improvement: TileImprovement,
        /** Provide for performance */ currentTileStats: Stats? = null,
        ignoreImprovements: Sequence<TileImprovement> = NO_IGNORED_IMPROVEMENTS
    ): Float {
        val civ = unitView.civ()

        // Add the value of roads if we want to build it here
        if (improvement.isRoad() && roadBetweenCitiesAutomation.bestRoadAvailable.improvement(ruleSet) == improvement
            && tile in roadBetweenCitiesAutomation.tilesOfRoadsMap) {
            val roadPlan = roadBetweenCitiesAutomation.tilesOfRoadsMap[tile]!!
            // We still want good farm/mine building to be able to outrank a low-value road (e.g. an
            // upgrade-only Road -> Railroad on an already-connected route), but connecting a genuinely
            // disconnected city (see #15417) shouldn't need a near-maximum roadPlan.priority (previously -9)
            // to ever get built - that left roads languishing for dozens of turns behind minor tile upgrades.
            val value = (roadPlan.priority - WorkerAutomationConst.connectRoadPriorityOffset)
            return value
        }

        // If this tile is not in our territory or neighboring it, it has no value
        if (tile.getOwner() != civ &&
            // Check if it is not an unowned neighboring tile that can be in city range
            (!improvement.hasUnique(UniqueType.CanBuildOutsideBorders) ||
                tile.getNeighbors().none {
                    val owningCity = it.owningCity()
                    it.getOwner() == civ && owningCity != null &&
                        tile.aerialDistanceTo(owningCity.getCenterTile()) <= tile.getRuleset().modOptions.constants.cityWorkRange
                })
        )
            return 0f
        

        @LocalState val stats = tile.getStatDiffForAlternative(setImprovement = improvement, currentTileStats = currentTileStats)

        improvement.forEachMatchingUnique(UniqueType.ImprovementStatsForAdjacencies, GameContext.EmptyState) { unique ->
            if (unique.params[1] == improvement.name) //for Moai-like improvements, add the yields of future self-adjacencies
                stats.add(unique.stats * tile.getNeighbors().count { (it.improvement != improvement.name && it.canBuildImprovement(improvement)) })
        }

        var isResourceImprovedByNewImprovement = tile.getViewableResource(civ)?.isImprovedBy(improvement.name) == true

        if (improvement.name.startsWith(Constants.remove)) {
            // We need to look beyond what we are doing right now and at the final improvement that will be on this tile
            val removalObject = improvement.name.replace(Constants.remove, "")
            val removedFeature = tile.terrainFeatures.firstOrNull { it == removalObject }
            val removalImprovement = if (removalObject == tile.improvement) removalObject else null

            if (removedFeature != null || removalImprovement != null) {
                val newTile = tile.withRemovals(removedFeature, removalImprovement != null)
                val wantedFinalImprovement = chooseImprovement(unitView, newTile, ignoreImprovements = ignoreImprovements)
                if (wantedFinalImprovement != null){
                    val statDiff = newTile.getStatDiffForAlternative(setImprovement = wantedFinalImprovement)
                    stats.add(statDiff)
                    // Take into account that the resource might be improved by the *final* improvement
                    isResourceImprovedByNewImprovement = newTile.getRawResource()?.isImprovedBy(wantedFinalImprovement.name) == true
                    if (tile.terrainFeatures.isNotEmpty() && tile.getAllTerrains().last().hasUnique(UniqueType.ProductionBonusWhenRemoved))
                        stats.add(Stat.Production, 0.5f) //We're gaining tempo by chopping the forest, adding an imaginary yield per turn is a way to correct for this
                }

            }
        }

        // If the tile is a neighboring tile it has a lower value
        if (tile.getOwner() != civ)
            stats.div(3f)

        var value = Automation.rankStatsValue(stats, civ)
        // Calculate the bonus from gaining the resources, this isn't included in the stats above
        val resource = tile.getRawResource()
        val currentImprovement = tile.improvement?.let { ruleSet.tileImprovements[it] }
        if (resource != null) {
            // A better resource ranking system might be required, we don't want the improvement
            // ranking for resources to be too high
            if (resource.resourceType != ResourceType.Bonus) {
                // Always build the resource-specific improvement for luxuries and strategics,
                // as it's nontrivial to tell when we won't need them
                if (currentImprovement != null && resource.isImprovedBy(currentImprovement)) {
                    value -= 2f
                }
                if (isResourceImprovedByNewImprovement) {
                    value += 2f
                }
            } else {
                // For bonus resources, we want to build just enough resource-specific improvements
                // to unlock stone works and stables, otherwise farms are better
                if (currentImprovement != null && resource.isImprovedBy(currentImprovement)) {
                    value -= 0.3f // enough to offset the 0.2f food vs production value difference
                }
                if (isResourceImprovedByNewImprovement && tile.getExploredTilesInDistance(4).none { it.improvement == improvement.name }) {
                    value += 0.3f
                }
            }
        }
        if (currentImprovement != null && isImprovementProbablyAFort(currentImprovement)) {
            // Replace/build improvements on other tiles before this one
            // the old fort building logic was found to be detrimental (PR #14309), but let's keep the forts we got around for a bit
            value /= 2
        }
        return value
    }

    @Readonly
    private fun getImprovementRanking(
        tile: TileView,
        unitView: MapUnitView,
        improvementName: String,
        
        /** Provide for performance */ currentTileStats: Stats? = null
    ): Float = timeThis("getImprovementRanking") {
        val improvement = ruleSet.tileImprovements[improvementName]!!
        return getImprovementRanking(tile, unitView, improvement, currentTileStats)
    }

    /**
     * Checks whether the improvement matching the tile resource requires any terrain feature to be removed first.
     *
     * Assumes the caller ensured that terrainFeature and resource are both present!
     */
    @Readonly
    private fun isResourceImprovementAllowedOnFeature(
        tile: TileView,
        resource: TileResource,
        potentialTileImprovements: Map<String, TileImprovement>
    ): Boolean {
        return resource.getImprovements().any { resourceImprovementName ->
            if (resourceImprovementName !in potentialTileImprovements) return@any false
            val resourceImprovement = potentialTileImprovements[resourceImprovementName]!!
            tile.terrainFeatures.mapNotNull { tile.getRuleset().terrains[it] }.any { resourceImprovement.isAllowedOnFeature(it) }
        }
    }

    @Readonly fun isImprovementProbablyAFort(improvement: TileImprovement): Boolean = improvement.hasUnique(UniqueType.DefensiveBonus)


    /** Try improving a Water Resource
     *
     *  todo: No logic to avoid capture by enemies yet!
     *
     *  @return Whether any progress was made (improved a tile or at least moved towards an opportunity)
     */
    fun automateWorkBoats(unitView: MapUnitView): Boolean {
        val civ = unitView.civ()
        val unitTile = unitView.getTile()
        val closestReachableResource = civ.cities().asSequence()
            .flatMap { city -> city.getTiles() }
            .filter {
                hasWorkableSeaResource(it, civ)
                    && (unitTile == it || unitView.canMoveTo(it))
            }
            .sortedBy { it.aerialDistanceTo(unitTile) }
            .firstOrNull { unitView.canReach(it) && isNotBonusResourceOrWorkable(it, civ) }
            ?: return false

        unitView.tryHeadTowards(closestReachableResource)
        if (unitView.getTile() != closestReachableResource) return true // moving counts as progress

        return unitView.tryInvokeUnitAction(UnitActionType.CreateImprovement)
    }

    companion object {
        private const val MAX_WORKERS_PER_UNDEVELOPED_CITY = 4
        val NO_IGNORED_IMPROVEMENTS: Sequence<TileImprovement> = sequenceOf()
        
        // Static methods so they can be reused in ConstructionAutomation
        /** Fallout or an equivalent terrain feature - same check as [Tile.hasFalloutEquivalent] */
        @Readonly fun hasFalloutEquivalent(tile: TileView): Boolean =
            tile.terrainFeatures.any { tile.getRuleset().terrains[it]!!.hasUnique(UniqueType.NullifyYields) }

        /** Checks whether [tile] is water and has a resource [civ] can improve
         *
         *  Does check whether a matching improvement can currently be built (e.g. Oil before Refrigeration).
         *  Can return `true` if there is an improvement that does not match the resource (for future modding abilities).
         *  Does not check tile ownership - caller [automateWorkBoats] already did, other callers need to ensure this explicitly.
         */
        @Readonly
        fun hasWorkableSeaResource(tile: TileView, civ: CivView): Boolean {
            val resource = tile.getViewableResource(civ)
            return when {
                resource == null || !tile.isWater -> false
                tile.improvement != null && resource.isImprovedBy(tile.improvement!!) -> false
                else -> resource.getImprovements().any {
                    tile.canBuildImprovement(tile.getRuleset().tileImprovements[it]!!)
                }
            }
        }

        /** Test whether improving the resource on [tile] benefits [civ] (yields or strategic or luxury)
         *
         *  Only tests resource type and city range, not any improvement requirements.
         *  @throws NullPointerException on tiles without a resource
         */
        @Readonly
        fun isNotBonusResourceOrWorkable(tile: TileView, civ: CivView): Boolean =
            tile.getViewableResource(civ)!!.resourceType != ResourceType.Bonus
                || civ.cities().any { it.isInRange(tile) }
    }
}
