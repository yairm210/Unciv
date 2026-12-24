package com.unciv.logic.automation.unit

import com.unciv.view.CityView
import com.unciv.view.getWorkableTiles
import com.unciv.view.getBaseTerrain
import com.unciv.view.hasMovement
import com.unciv.view.isMilitary
import com.unciv.view.TileView
import com.unciv.logic.automation.civilization.AutomationCache
import com.unciv.logic.automation.Automation
import com.unciv.logic.automation.unit.CivilianUnitAutomation.tryRunAwayIfNeccessary
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.models.UnitActionType
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.Building.BuildingType
import com.unciv.models.ruleset.tile.TerrainType
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.stats.Stat
import com.unciv.view.MapUnitView
import yairm210.purity.annotations.Readonly
import kotlin.math.roundToInt

object SpecificUnitAutomation {

    fun automateGreatGeneral(unitView: MapUnitView): Boolean {
        //try to follow nearby units. Do not garrison in city if possible
        val maxAffectedTroopsTile = getBestAffectedTroopsTile(unitView)
            ?: return false

        unitView.tryHeadTowards(maxAffectedTroopsTile)
        return true
    }

    /**
     * Find a tile for accompanying a military unit where the total bonus for all affected units is maximized.
     */
    @Readonly
    private fun getBestAffectedTroopsTile(general: MapUnitView): TileView? {
        // Normally we have only one Unique here. But a mix is not forbidden,
        // (imagine several GreatGeneralAura uniques - +50% at radius 1, +25% at radius 2, +5% at radius 3 - possibly learnable from promotions via buildings or natural wonders?)
        // However, rang-1 generals are difficult to use fully without getting it killed, so it's probably best placed to support 2nd and 3rd row ranged units
        // a 3 or more range generals are less sensitive to positioning, and thus probably suffice with 2-range general logic

        val civ = general.civ()
        val militaryUnitTilesInDistance = general.getDistanceToTiles().keys
            .filter { tile ->
                tile.militaryUnit?.civ() == civ
                    && (tile.civilianUnit == null || tile.civilianUnit == general)
            }

        // With one candidate or none there is nothing to score, so skip the path searches below
        if (militaryUnitTilesInDistance.size <= 1) return militaryUnitTilesInDistance.firstOrNull()

        val closestReachableEnemyCityTile = HeadTowardsEnemyCityAutomation.getEnemyCitiesByPriority(general)
            .map { it.getCenterTile() }
            .firstOrNull { general.canReach(it) }
        // Send generals to the same place as our units, so they don't get stuck at the wrong side of our empire. Update this when changing global unit movement

        val militaryUnitTile = militaryUnitTilesInDistance.maxByOrNull { unitTile ->
            val nearbyTiles = unitTile.getExploredTilesInDistance(2).toList()
            (2 * nearbyTiles.count { it.militaryUnit?.civ() == civ }
                - nearbyTiles.count { it.militaryUnit?.civ() != civ }
                - if (closestReachableEnemyCityTile != null) 3 * unitTile.aerialDistanceTo(closestReachableEnemyCityTile) else 0)
            // Scoring here is found to help AI defeat former AI,
            // a more robust scoring may be necessary to avoid leaving generals en-prise,
            // and improve handling of multiple generals, e.g. use one to support bomber stacks and the other for frontline troops.
        }
        return militaryUnitTile
    }

    /** Uses a "Repair Fleet"-like ability ([UniqueType.OneTimeUnitsInRadiusHeal]) once it would restore enough HP to be worth the unit */
    fun tryHealUnitsInRadius(unitView: MapUnitView): Boolean {
        val worthHealing = unitView.getMatchingUniques(UniqueType.OneTimeUnitsInRadiusHeal)
            .any { unitView.hpRestoredByHealingUnitsInRadius(it) >= MIN_HP_RESTORED_TO_HEAL_UNITS_IN_RADIUS }
        if (!worthHealing) return false
        return unitView.tryInvokeTriggerUniqueAction(UniqueType.OneTimeUnitsInRadiusHeal)
    }
    private const val MIN_HP_RESTORED_TO_HEAL_UNITS_IN_RADIUS = 150

    fun automateCitadelPlacer(unitView: MapUnitView): Boolean {
        val civ = unitView.civ()
        val ruleset = civ.ruleset
        val canPlaceCitadel = unitView.getMatchingUniques(UniqueType.ConstructImprovementInstantly)
            .mapNotNull { ruleset.tileImprovements[it.params[0]] }
            .any { it.hasUnique(UniqueType.OneTimeTakeOverTilesInRadius) }
        if (!canPlaceCitadel) return false
        // Keep at least 2 generals alive
        if (unitView.hasUnique(UniqueType.StrengthBonusInRadius) 
                && civ.getUnits().count { it.hasUnique(UniqueType.StrengthBonusInRadius) } < 3) 
            return false
        // try to revenge and capture their tiles
        val enemyCities = civ.getKnownCivs()
                .filter { civ.getDiplomacyManagerWith(it)!!.hasModifier(DiplomaticModifiers.StealingTerritory) }
                .flatMap { it.cities() }
        // find the suitable tiles (or their neighbours)
        val tileToSteal = enemyCities.asSequence().flatMap { it.getTiles() } // City tiles
                .filter { it.getNeighbors().any { tile -> tile.getOwner() != civ } } // Edge city tiles
                .flatMap { it.getNeighbors() } // Neighbors of edge city tiles
                .filter {
                    civ.canSeeTile(it) // we can see them
                            && it.getNeighbors().any { tile -> tile.getOwner() == civ }// they are close to our borders
                }
                .sortedBy {
                    // get closest tiles
                    val distance = it.aerialDistanceTo(unitView.getTile())
                    // ...also get priorities to steal the most valuable for them
                    val owner = it.getOwner()
                    if (owner != null)
                        distance - owner.getCiv().getWorkerAutomation().getBasePriority(it, unitView).roundToInt()
                    else distance
                }
                .firstOrNull { unitView.canReach(it) } // canReach is performance-heavy and always a last resort
        // if there is a good tile to steal - go there
        if (tileToSteal != null) {
            unitView.tryHeadTowards(tileToSteal)
            if (unitView.hasMovement() && unitView.getTile() == tileToSteal)
                unitView.tryInvokeUnitAction(UnitActionType.CreateImprovement)
            return true
        }

        // keep in mind that citadels can be stolen by other citadels.
        // you need 1 more general than your opponent, or be able to place it on a totally unreachable tile,
        // for it to make sense to make the first move as the defender.
        // so, let's focus only on the stealing part for now (the old defensive citadel placement logic turned out negative in simulation result)

        return false
    }

    fun automateSettlerActions(unitView: MapUnitView, dangerousTiles: HashSet<TileView>, cache: AutomationCache) {
        val civ = unitView.civ()
        val gameView = unitView.gameView
        // City-state starts are predetermined by map gen / editor — trust that tile by default.
        // Mods can opt out via CityStatesSearchForFirstCitySite.
        if (civ.isCityState && civ.cities().isEmpty()
            && !civ.ruleset.modOptions.hasUnique(UniqueType.CityStatesSearchForFirstCitySite)
        ) {
            if (unitView.tryInvokeUnitAction(UnitActionType.FoundCity)) return
            // Cannot found here (blocked / invalid) — fall through to normal search.
        }

        // If we don't have any cities, we are probably at the start of the game with only one settler
        // If we are at the start of the game lets spend a maximum of 3 turns to settle our first city
        // As our turns progress lets shrink the area that we look at to make sure that we stay on target
        // If we have gone more than 3 turns without founding a city lets search a wider area
        // TODO: Figure out a way to not use turns as it might not be the best metric, what if we are a civ starting in the middle of a game?
        val rangeToSearch = if (civ.cities().isEmpty() && gameView.getTurn() < 4) (3 - gameView.getTurn()).coerceAtLeast(1) else null

        // It's possible that we'll see a tile "over the sea" that's better than the tiles close by, but that's not a reason to abandon the close tiles!
        // Also this lead to some routing problems, see https://github.com/yairm210/Unciv/issues/3653
        val minimumTileValue = civ.ruleset.modOptions.constants.minimumCityLocationTileValue // To prevent AI from settling snow regions, could use a better implementation
        val bestTilesInfo = CityLocationTileRanker.getBestTilesToFoundCity(unitView, rangeToSearch, minimumTileValue)
        var bestCityLocation: TileView? = null

        if (gameView.getTurn() == 0 && civ.cities().isEmpty() && bestTilesInfo.tileRankMap.containsKey(unitView.getTile())) {   // Special case, we want AI to settle in place on turn 1.
            // Depending on era and difficulty we might start with more than one settler. In that case settle the one with the best location
            val allUnsettledSettlers = civ.getUnits().filter { it.hasMovement() && it.getBaseUnit() == unitView.getBaseUnit() }

            // Don't settle immediately if we only have one settler, look for a better location
            val bestSettlerInRange = allUnsettledSettlers.maxByOrNull {
                if (bestTilesInfo.tileRankMap.containsKey(it.getTile()))
                    bestTilesInfo.tileRankMap[it.getTile()]!!
                else -1f
            }
            if (bestSettlerInRange?.id == unitView.id && unitView.tryInvokeUnitAction(UnitActionType.FoundCity)) return
            // Since this settler is not in the best location, lets assume the best settler will found their city where they are
            if (bestSettlerInRange != null)
                bestTilesInfo.tileRankMap = HashMap(bestTilesInfo.tileRankMap.filter { it.key.aerialDistanceTo(bestSettlerInRange.getTile()) > 4 })
        }


        // If the tile we are currently on is close to the best tile, then lets just settle here instead
        if (bestTilesInfo.tileRankMap.containsKey(unitView.getTile())
                && (bestTilesInfo.bestTile == null || bestTilesInfo.tileRankMap[unitView.getTile()]!! >= bestTilesInfo.bestTileRank - 2)) {
                bestCityLocation = unitView.getTile()
        }

        //Shortcut, if the best tile is nearby than lets just take it
        if (bestCityLocation == null && bestTilesInfo.bestTile != null && unitView.getShortestPath(bestTilesInfo.bestTile!!).size in 1..3) {
            bestCityLocation = bestTilesInfo.bestTile
        }

        if (bestCityLocation == null) {
            // Find the best tile that is within
            @Readonly
            fun isTileRankOK(it: Map.Entry<TileView, Float>): Boolean {
                if (it.key in dangerousTiles && it.key != unitView.getTile()) return false
                val pathSize = unitView.getShortestPath(it.key).size
                return pathSize in 1..3
            }

            bestCityLocation = bestTilesInfo.tileRankMap.entries.asSequence()
                .filter { bestTilesInfo.bestTile == null || it.value >= bestTilesInfo.bestTileRank - 5 }
                .sortedByDescending { it.value }
                .firstOrNull(::isTileRankOK)
                ?.key
        }

        // We still haven't found a best city tile within 3 turns so lets just head to the best tile
        // Note that we must check that the shortest path exists or else an error will be thrown
        if (bestCityLocation == null && bestTilesInfo.bestTile != null && unitView.getShortestPath(bestTilesInfo.bestTile!!).size in 1..8) {
            bestCityLocation = bestTilesInfo.bestTile
        }

        /** No usable city location - try to move towards the frontier, explore, or at least wander */
        fun headTowardsFrontierOrExplore() {
            /** @return the number of tiles 4 (un-modded) out from this city that could hold a city, ie how lonely this city is */
            fun getFrontierScore(city: CityView): Int {
                var frontierScore = 0
                city.getCenterTile().getExploredTilesAtDistance(civ.ruleset.modOptions.constants.minimalCityDistance + 1).forEach {
                    if (unitView.canInvokeUnitAction(UnitActionType.FoundCity, it)) frontierScore++
                }
                return frontierScore
            }

            val frontierCity = civ.cities().maxByOrNull { getFrontierScore(it) }
            if (frontierCity != null && getFrontierScore(frontierCity) > 0  && unitView.canReach(frontierCity.getCenterTile()))
                unitView.tryHeadTowards(frontierCity.getCenterTile())
            if (UnitAutomation.tryExplore(unitView, cache)) return // try to find new areas
            UnitAutomation.wander(unitView, tilesToAvoid = dangerousTiles) // go around aimlessly
        }

        if (bestCityLocation == null) { // We got a badass over here, all tiles within 5 are taken?
            headTowardsFrontierOrExplore()
            return
        }

        if (!unitView.canInvokeUnitAction(UnitActionType.FoundCity, bestCityLocation)) { // either currentMove == 0, or the tile isn't actually settleable
            // Tile ranking only uses what the civ knows, so the tile can be too close to a city (or in territory)
            // we haven't discovered yet. Not an error - explore, which will reveal it
            if (unitView.hasMovement()) headTowardsFrontierOrExplore()
            return
        }

        if (unitView.getTile() == bestCityLocation) {
            unitView.tryInvokeUnitAction(UnitActionType.FoundCity)
            return
        }
        if (tryRunAwayIfNeccessary(unitView, cache)) return
        unitView.tryHeadTowards(bestCityLocation)
        if (unitView.getTile() == bestCityLocation && unitView.hasMovement())
            unitView.tryInvokeUnitAction(UnitActionType.FoundCity)
    }

    /** @return whether there was any progress in placing the improvement. A return value of `false`
     * can be interpreted as: the unit doesn't know where to place the improvement or is stuck. */
    fun automateImprovementPlacer(unit: MapUnitView) : Boolean {
        val improvementBuildingUnique = unit.getMatchingUniques(UniqueType.ConstructImprovementInstantly).firstOrNull()
            ?: return false

        val civ = unit.civ()
        val ruleset = unit.getTile().getRuleset()
        val improvementName = improvementBuildingUnique.params[0]
        val improvement = ruleset.tileImprovements[improvementName]
            ?: return false
        val relatedStat = improvement.maxByOrNull { it.value }?.key ?: Stat.Culture

        val citiesByStatBoost = civ.cities().sortedByDescending {
            it.getStatPercentBonusTree().totalStats[relatedStat]
        }

        val averageTerrainStatsValue = ruleset.terrains.values.asSequence()
            .filter { it.type == TerrainType.Land }
            .map { Automation.rankStatsValue(it, civ) }
            .average()

        for (city in citiesByStatBoost) {
            val applicableTiles = city.getWorkableTiles().filter {
                it.isLand && (it.getViewableResource(civ)?.isImprovedBy(improvementName) != false) && !it.isCityCenter()
                    && (unit.getTile() == it || unit.canMoveTo(it))
                    // okay if we replace regular improvements by great improvements, but not the other way around
                    && (it.improvement == null || ruleset.tileImprovements[it.improvement!!]?.hasUnique(UniqueType.GreatImprovement) != true)
                    && it.canBuildImprovement(improvement, unit)
                    && (!improvement.hasUnique(UniqueType.GreatImprovement) || Automation.rankStatsValue(it.getBaseTerrain().cloneStats(), civ) > averageTerrainStatsValue)
            }

            if (applicableTiles.none()) continue

            val pathToCity = unit.getShortestPath(city.getCenterTile())

            if (pathToCity.isEmpty()) continue
            if (pathToCity.size > 2 && unit.getTile().getCity() != city) {
                // Radius 5 is quite arbitrary. Few units have such a high movement radius although
                // streets might modify it. Also there might be invisible units, so this is just an
                // approximation for relative safety and simplicity.
                val enemyUnitsNearby = unit.getTile().getExploredTilesInDistance(5).any { tileNearby ->
                    tileNearby.getVisibleUnits().any { unitOnTileNearby ->
                        unitOnTileNearby.isMilitary() && unitOnTileNearby.civ().isAtWarWith(civ)
                    }
                }
                // Don't move until you're accompanied by a military unit if there are enemies nearby.
                if (unit.getTile().militaryUnit == null && enemyUnitsNearby) return true
                unit.tryHeadTowards(city.getCenterTile())
                return true
            }

            // if we got here, we're pretty close, start looking!
            val chosenTile = applicableTiles.sortedByDescending { Automation.rankTile(it, civ) }
                .firstOrNull { unit.canReach(it) }
                ?: continue // to another city

            val unitTileBeforeMovement = unit.getTile()
            unit.tryHeadTowards(chosenTile)
            if (unit.getTile() == chosenTile) {
                if (chosenTile.improvementIsPillaged || chosenTile.roadIsPillaged)
                    unit.tryInvokeUnitAction(UnitActionType.Repair)
                else unit.tryInvokeUnitAction(UnitActionType.CreateImprovement)
                return true
            }
            return unitTileBeforeMovement != unit.getTile()
        }
        // No city needs this improvement.
        return false
    }

    /** @return whether there was any progress in conducting the trade mission. A return value of
     * `false` can be interpreted as: the unit doesn't know where to go or there are no city
     * states. */
    fun conductTradeMission(unitView: MapUnitView): Boolean {
        if (unitView.tryInvokeUnitAction(UnitActionType.ConductTradeMission)) return true

        val civ = unitView.civ()
        val unitTile = unitView.getTile()
        val relevantTiles = civ.getKnownCivs().asSequence()
            .filter { it.isCityState && !it.isAtWarWith(civ) }
            .mapNotNull { it.cities().firstOrNull() }
            .flatMap { it.getTiles() }
            .filter { it.isExplored() }
            .sortedBy { unitTile.aerialDistanceTo(it) }
            .toList()

        val closestCityStateTile = relevantTiles.firstOrNull { tile ->
            if (!unitView.canPassThrough(tile)) return@firstOrNull false
            val path = unitView.getShortestPath(tile)
            // 0 is unreachable, 10 is too far away
            path.size in 1..10
        }
        if (closestCityStateTile == null) return false

        unitView.tryHeadTowards(closestCityStateTile)

        return unitTile != unitView.getTile()
    }

    /**
     * If there's a city nearby that can construct a wonder, walk there an get it built. Typically I
     * like to build all wonders in the same city to have the bonuses accumulate (and it typically ends
     * up being my capital), but that would need too much logic (e.g. how far away is the capital,
     * is the wonder likely still available by the time I'm there, is this particular wonder even
     * buildable in the capital, etc.)
     *
     * @return whether there was any progress in speeding up a wonder construction. A return value
     * of `false` can be interpreted as: the unit doesn't know where to go or is stuck. */
    fun speedupWonderConstruction(unit: MapUnitView): Boolean {
        val nearbyCityWithAvailableWonders = unit.civ().cities().filter { city ->
            // Don't speed up construction in small cities. There's a risk the great
            // engineer can't get it done entirely and then it takes forever for the small
            // city to finish the rest.
            city.getPopulationCount() >= 3 &&
            (unit.canMoveTo(city.getCenterTile()) || unit.getTile() == city.getCenterTile())
                    && getWonderThatWouldBenefitFromBeingSpedUp(city) != null
        }.mapNotNull { city ->
            val path = unit.getShortestPath(city.getCenterTile())
            if (path.any() && path.size <= 5) city to path.size else null
        }.minByOrNull { it.second }
            ?.first ?: return false

        if (unit.getTile() == nearbyCityWithAvailableWonders.getCenterTile()) {
            val wonderToHurry =
                    getWonderThatWouldBenefitFromBeingSpedUp(nearbyCityWithAvailableWonders)!!
            nearbyCityWithAvailableWonders.tryAddToQueueConstruction(wonderToHurry, addToTop = true)
            return unit.tryInvokeUnitAction(UnitActionType.HurryBuilding)
                || unit.tryInvokeUnitAction(UnitActionType.HurryWonder)
        }

        // Walk towards the city.
        val tileBeforeMoving = unit.getTile()
        unit.tryHeadTowards(nearbyCityWithAvailableWonders.getCenterTile())
        return tileBeforeMoving != unit.getTile()
    }

    @Readonly
    private fun getWonderThatWouldBenefitFromBeingSpedUp(city: CityView): Building? {
        val constructions = city.constructions
        return constructions.getBuildableBuildings().filter { building ->
            building.type == BuildingType.Wonder && !building.hasUnique(UniqueType.CannotBeHurried)
                    && constructions.turnsToConstruction(building.name) >= 5
        }.minByOrNull { -constructions.getRemainingWork(it.name) }
    }

    fun automateAddInCapital(unit: MapUnitView) {
        val capitalTile = unit.civ().cities().firstOrNull { it.isCapital() }?.getCenterTile() ?: return // safeguard
        if (unit.canReach(capitalTile))
            unit.tryHeadTowards(capitalTile)
        if (unit.canSwapTo(capitalTile))
            unit.trySwapMoveToTile(capitalTile)
        if (unit.getTile() == capitalTile) {
            unit.tryInvokeUnitAction(UnitActionType.AddInCapital)
        }
    }

}
