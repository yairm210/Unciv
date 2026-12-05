

package com.unciv.logic.map.mapunit.movement

import com.badlogic.gdx.utils.IntFloatMap
import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.automation.Timers.Companion.timeThis
import com.unciv.logic.civilization.diplomacy.RelationshipLevel
import com.unciv.logic.map.BFS
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.HexMath
import com.unciv.logic.map.MapPathing
import com.unciv.logic.map.pathingmap.PathingMap
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.logic.map.tile.Tile
import com.unciv.models.UnitActionType
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.ui.components.UnitMovementMemoryType
import com.unciv.utils.Log
import com.unciv.utils.getOrPut
import yairm210.purity.annotations.Cache
import yairm210.purity.annotations.InternalState
import yairm210.purity.annotations.LocalState
import yairm210.purity.annotations.Readonly
import java.util.BitSet

/**
 * Handles all movement-related logic for a [MapUnit]
 *
 * getMovementToTilesAtPosition does a breadth-first search outwards from a given position,
 * calculating the movement cost to each tile within the units remaining movement, with no specific
 * target destination. In some cases, this involves a small amount of backtracking. This creates
 * a PathsToTilesWithinTurn - a hashmap of tiles to fastest-paths.
 *
 * getShortestPath is the multi-turn pathing logic.  This calls getMovementToTilesAtPosition, and
 * then for each edge tile, starting with the closest to the destination, it calls getMovementToTilesAtPosition
 * again, until it finds a path to the destination.  This shares caching with getMovementToTilesAtPosition
 * so that it doesn't recalculate the same tiles multiple times. This doesn't find optimal paths,
 * but it finds reasonably good paths.
 *
 * teleportToClosestMoveableTile has something akin to pathing logic as well, iterating over nearby
 * tiles, and calling getPathBetweenTiles to see if the unit can reach them.
 *
 * [AirUnitAutomation.getAerialPathsToCities][com.unciv.logic.automation.unit.AirUnitAutomation] is the aerial equivalent of getMovementToTilesAtPosition.
 *
 * getPathBetweenTiles uses {@link com.unciv.logic.map.BFS} for single-turn pathing to a target.
 */
class UnitMovement(val unit: MapUnit) {

    @Cache private val pathfindingCache = PathfindingCache(unit)
    @Cache private val aStarPathing by lazy { PathingMap.createUnitPathingMap(unit) }
    @Cache private val aStarPathingWithoutZoneControl by lazy { PathingMap.createUnitPathingMap(unit, considerZoneOfControl = false) }
    @Cache private val aStarPathingWithoutEscort by lazy { PathingMap.createUnitPathingMap(unit, includeEscortUnit = false) }
    @Cache private val roadPathing by lazy { PathingMap.createRoadPathingMap(unit.civ, unit.currentTile) }

    class ParentTileAndTotalMovement(val tile: Tile, val parentTile: Tile, val totalMovement: Float)

    @Readonly fun isUnknownTileWeShouldAssumeToBePassable(tile: Tile) = !unit.civ.hasExplored(tile)

    /**
     * Gets the tiles the unit could move to at [position] with [unitMovement].
     * Does not consider if tiles can actually be entered, use canMoveTo for that.
     * If a tile can be reached within the turn, but it cannot be passed through, the total distance to it is set to unitMovement
     */
    @Readonly @Suppress("purity") // mutates passed parameter
    fun getMovementToTilesAtPosition(
        position: HexCoord,
        unitMovement: Float,
        considerZoneOfControl: Boolean = true,
        tilesToIgnoreBitset: BitSet? = null,
        canPassThroughCache: ArrayList<Boolean?> = ArrayList(),
        movementCostCache: IntFloatMap = IntFloatMap(),
        includeOtherEscortUnit: Boolean = true
    ): PathsToTilesWithinTurn = timeThis("getMovementToTilesAtPosition") {
        if (UncivGame.Current.settings.useAStarPathfinding) {
            if (!considerZoneOfControl) require(includeOtherEscortUnit)
            val pathingMap = if (!considerZoneOfControl) aStarPathingWithoutZoneControl
                else if (includeOtherEscortUnit || !unit.isEscorting()) aStarPathing
                else aStarPathingWithoutEscort
            return pathingMap.getMovementToTilesAtPosition()
        }
        @LocalState val distanceToTiles = PathsToTilesWithinTurn()

        val currentUnitTile = unit.currentTile
        // This is for performance, because this is called all the time
        val unitTile = if (position == currentUnitTile.position) currentUnitTile else currentUnitTile.tileMap[position]
        distanceToTiles[unitTile] = ParentTileAndTotalMovement(unitTile, unitTile, 0f)

        // If I can't move my only option is to stay...
        if (unitMovement == 0f || unit.cache.cannotMove) return distanceToTiles
        // If our escort can't move, ditto
        if (includeOtherEscortUnit && unit.isEscorting()
            && unit.getOtherEscortUnit()?.currentMovement == 0f) return distanceToTiles

        // Loop-invariant across the whole search: escort state and the usable movement cap never change
        // during one call, but were recomputed on every edge relaxation below.
        val usableMovement = if (includeOtherEscortUnit && unit.isEscorting())
            minOf(unitMovement, unit.getOtherEscortUnit()!!.currentMovement)
        else unitMovement

        var tilesToCheck = listOf(unitTile)

        while (tilesToCheck.isNotEmpty()) {
            val updatedTiles = ArrayList<Tile>()
            for (tileToCheck in tilesToCheck) {
                // Loop-invariant across this tile's neighbors: was looked up twice per neighbor below.
                val tileToCheckMovement = distanceToTiles[tileToCheck]!!.totalMovement
                for (neighbor in tileToCheck.neighbors) {
                    // ignore this tile
                    if (tilesToIgnoreBitset != null && tilesToIgnoreBitset.get(neighbor.zeroBasedIndex)) continue // ignore this tile
                    var totalDistanceToTile: Float = when {
                        !neighbor.isExplored(unit.civ) ->
                            tileToCheckMovement + 1f  // If we don't know then we just guess it to be 1.

                        !canPassThroughCache.getOrPut(neighbor.zeroBasedIndex){
                            canPassThrough(neighbor)
                        } -> unitMovement // Can't go here.
                        // The reason that we don't just "return" is so that when calculating how to reach an enemy,
                        // You need to assume his tile is reachable, otherwise all movement algorithms on reaching enemy
                        // cities and units goes kaput.
                        else -> {
                            val key = HexMath.tilesAndNeighborUniqueIndex(tileToCheck, neighbor)
                            var movementCost = movementCostCache.get(key, Float.NaN)
                            if (movementCost.isNaN()) {
                                movementCost = MovementCost.getMovementCostBetweenAdjacentTilesEscort(
                                    unit, tileToCheck, neighbor, considerZoneOfControl, includeOtherEscortUnit
                                )
                                movementCostCache.put(key, movementCost)
                            }
                            tileToCheckMovement + movementCost
                        }
                    }

                    val currentBestPath = distanceToTiles[neighbor]
                    if (currentBestPath == null || currentBestPath.totalMovement > totalDistanceToTile) { // this is the new best path
                        if (totalDistanceToTile < usableMovement - Constants.minimumMovementEpsilon)  // We can still keep moving from here!
                            updatedTiles += neighbor
                        else
                            totalDistanceToTile = usableMovement
                        // In Civ V, you can always travel between adjacent tiles, even if you don't technically
                        // have enough movement points - it simply depletes what you have

                        distanceToTiles[neighbor] = ParentTileAndTotalMovement(neighbor, tileToCheck, totalDistanceToTile)
                    }
                }
            }

            tilesToCheck = updatedTiles
        }

        return distanceToTiles
    }

    /**
     * Does not consider if the [destination] tile can actually be entered, use [canMoveTo] for that.
     * Returns an empty list if there's no way to get to the destination.
     */
    @Readonly @Suppress("purity") // reuses thread-local scratch arrays reset before returning
    fun getShortestPath(destination: Tile, avoidDamagingTerrain: Boolean = false): List<Tile> = timeThis<List<Tile>>("getShortestPath")  {
        if (unit.cache.cannotMove) return listOf()
        if (UncivGame.Current.settings.useAStarPathfinding)
            return aStarPathing.getShortestPath(destination) ?: listOf()

        // First try and find a path without damaging terrain
        if (!avoidDamagingTerrain && unit.civ.passThroughImpassableUnlocked && unit.baseUnit.isLandUnit) {
            val damageFreePath = getShortestPath(destination, true)
            if (damageFreePath.isNotEmpty()) return damageFreePath
        }

        if (destination.neighbors.none { isUnknownTileWeShouldAssumeToBePassable(it) || canPassThrough(it) }) {
            // edge case where this all of the tiles around the destination are
            // explored and known the unit can't pass through any of thoes tiles so we know a priori that no path exists
            pathfindingCache.setShortestPathCache(destination, listOf())
            return listOf()
        }
        val cachedPath = pathfindingCache.getShortestPathCache(destination)
        if (cachedPath.isNotEmpty())
            return cachedPath

        val currentTile = unit.getTile()
        if (currentTile.position == destination.position) {
            // edge case that's needed, so that workers will know that they can reach their own tile. *sigh*
            pathfindingCache.setShortestPathCache(destination, listOf(currentTile))
            return listOf(currentTile)
        }

        val tileList = currentTile.tileMap.tileList
        val mapSize = tileList.size
        val civilization = unit.civ
        val scratch = acquireShortestPathScratch(mapSize)
        try {
            var tilesToCheck = listOf(currentTile)
            val parentTile = scratch.parentTile
            val hasParent = scratch.hasParent
            var parentTouched = scratch.parentTouched
            var parentCount = 0
            fun setParent(idx: Int, parent: Tile?) {
                hasParent.set(idx)
                parentTile[idx] = parent
                if (parentCount >= parentTouched.size) {
                    parentTouched = parentTouched.copyOf(parentTouched.size * 2)
                    scratch.parentTouched = parentTouched
                }
                parentTouched[parentCount++] = idx
            }
            setParent(currentTile.zeroBasedIndex, null)

            var distance = 1
            val unitMaxMovement = unit.getMaxMovement().toFloat()
            val newTilesToCheck = ArrayList<Tile>()
            val visitedTilesBitset = scratch.visitedTiles
            visitedTilesBitset.set(currentTile.zeroBasedIndex)

            val passThroughCacheNew = ArrayList<Boolean?>()
            val passThroughByte = scratch.passThroughByte
            var passTouched = scratch.passTouched
            var passCount = 0
            fun setPassThrough(idx: Int, value: Boolean) {
                if (passThroughByte[idx].toInt() == 0) {
                    if (passCount >= passTouched.size) {
                        passTouched = passTouched.copyOf(passTouched.size * 2)
                        scratch.passTouched = passTouched
                    }
                    passTouched[passCount++] = idx
                }
                passThroughByte[idx] = if (value) 1 else 2
            }

            val movementCostCache = scratch.movementCostCache
            val canMoveToByte = scratch.canMoveToByte
            var moveTouched = scratch.moveTouched
            var moveCount = 0
            val avoidEnemyTerritory = unit.isCivilian() && unit.isAutomated()
            val isLandUnit = unit.type.isLandUnit()
            val destIdx = destination.zeroBasedIndex

            val distArr = scratch.stepDist
            var stepReached = scratch.stepReached
            var waveA = scratch.waveA
            var waveB = scratch.waveB
            val escortStopped = unit.isEscorting() && unit.getOtherEscortUnit()?.currentMovement == 0f
            val usableMaxMovement = if (unit.isEscorting())
                minOf(unitMaxMovement, unit.getOtherEscortUnit()!!.currentMovement)
            else unitMaxMovement

            fun canPassThroughFast(idx: Int, tile: Tile): Boolean {
                val cached = passThroughByte[idx].toInt()
                if (cached != 0) return cached == 1
                val value = canPassThrough(tile)
                setPassThrough(idx, value)
                return value
            }

            fun canMoveToFast(idx: Int, tile: Tile): Boolean {
                val cached = canMoveToByte[idx].toInt()
                if (cached != 0) return cached == 1
                val value = canMoveTo(tile)
                if (moveCount >= moveTouched.size) {
                    moveTouched = moveTouched.copyOf(moveTouched.size * 2)
                    scratch.moveTouched = moveTouched
                }
                moveTouched[moveCount++] = idx
                canMoveToByte[idx] = if (value) 1 else 2
                return value
            }

            fun buildPath(lastParent: Tile): List<Tile> {
                val path = mutableListOf(destination)
                var intermediateTile = lastParent
                while (intermediateTile != currentTile) {
                    path.add(intermediateTile)
                    intermediateTile = parentTile[intermediateTile.zeroBasedIndex]!!
                }
                path.reverse()
                pathfindingCache.setShortestPathCache(destination, path)
                return path
            }

            try {
                while (true) {
                    newTilesToCheck.clear()
                    fun isUnfriendlyCityState(tile: Tile): Boolean = tile.getOwner().let {
                        it != null && it.isCityState
                            && it.getDiplomacyManager(unit.civ)?.isRelationshipLevelLT(RelationshipLevel.Friend) == true
                    }

                    // When comparing booleans, we get false first, so we need to negate the isLand / isCityState checks
                    // By order of preference: 1. Land tiles 2. Aerial distance 3. Not city states
                    val comparison: Comparator<Tile> = if (isLandUnit)
                        compareBy({ !it.isLand }, { it.aerialDistanceTo(destination) }, ::isUnfriendlyCityState)
                    else compareBy({ it.aerialDistanceTo(destination) }, ::isUnfriendlyCityState)

                    val tilesByPreference = tilesToCheck.sortedWith(comparison)

                    for (tileToCheck in tilesByPreference) {
                        if (distance == 1) {
                            val distanceToTilesThisTurn = getDistanceToTiles(true, passThroughCacheNew, movementCostCache) // check cache
                            for (reachableTile in distanceToTilesThisTurn.keys) {
                                // Avoid damaging terrain on first pass
                                if (avoidDamagingTerrain && unit.getDamageFromTerrain(reachableTile) > 0)
                                    continue
                                // Avoid Enemy Territory if Civilian and Automated. For multi-turn pathing
                                if (avoidEnemyTerritory && reachableTile.isEnemyTerritory(civilization))
                                    continue
                                val rIdx = reachableTile.zeroBasedIndex
                                if (rIdx == destIdx) return buildPath(tileToCheck)
                                if (hasParent.get(rIdx)) continue // We cannot be faster than anything existing...
                                if (!isUnknownTileWeShouldAssumeToBePassable(reachableTile) && !canMoveToFast(rIdx, reachableTile))
                                    // This is a tile that we can't actually enter - either an intermediary tile containing our unit, or an enemy unit/city
                                    continue
                                setParent(rIdx, tileToCheck)
                                newTilesToCheck.add(reachableTile)
                            }
                            for (pi in 0..<passThroughCacheNew.size) {
                                val cached = passThroughCacheNew[pi]
                                if (cached != null) setPassThrough(pi, cached)
                            }
                        } else {
                            val startIdx = tileToCheck.zeroBasedIndex
                            distArr[startIdx] = 0f
                            stepReached[0] = startIdx
                            var reachedCount = 1
                            try {
                                if (unitMaxMovement > 0f && !unit.cache.cannotMove && !escortStopped) {
                                    waveA[0] = startIdx
                                    var waveSize = 1
                                    while (waveSize > 0) {
                                        var nextWaveSize = 0
                                        for (wi in 0..<waveSize) {
                                            val u = waveA[wi]
                                            val uDist = distArr[u]
                                            val uTile = tileList[u]
                                            for (neighbor in uTile.neighbors) {
                                                val v = neighbor.zeroBasedIndex
                                                if (visitedTilesBitset.get(v)) continue
                                                var totalDistanceToTile: Float = when {
                                                    !neighbor.isExplored(civilization) -> uDist + 1f
                                                    !canPassThroughFast(v, neighbor) -> unitMaxMovement
                                                    else -> {
                                                        val key = HexMath.tilesAndNeighborUniqueIndex(uTile, neighbor)
                                                        var movementCost = movementCostCache.get(key, Float.NaN)
                                                        if (movementCost.isNaN()) {
                                                            movementCost = MovementCost.getMovementCostBetweenAdjacentTilesEscort(
                                                                unit, uTile, neighbor, false, true
                                                            )
                                                            movementCostCache.put(key, movementCost)
                                                        }
                                                        uDist + movementCost
                                                    }
                                                }
                                                val cur = distArr[v]
                                                if (cur == Float.MAX_VALUE || cur > totalDistanceToTile) {
                                                    if (cur == Float.MAX_VALUE) {
                                                        if (reachedCount >= stepReached.size) {
                                                            stepReached = stepReached.copyOf(stepReached.size * 2)
                                                            scratch.stepReached = stepReached
                                                        }
                                                        stepReached[reachedCount++] = v
                                                    }
                                                    if (totalDistanceToTile < usableMaxMovement - Constants.minimumMovementEpsilon) {
                                                        if (nextWaveSize >= waveB.size) {
                                                            waveB = waveB.copyOf(waveB.size * 2)
                                                            scratch.waveB = waveB
                                                        }
                                                        waveB[nextWaveSize++] = v
                                                    } else {
                                                        totalDistanceToTile = usableMaxMovement
                                                    }
                                                    distArr[v] = totalDistanceToTile
                                                }
                                            }
                                        }
                                        val tmp = waveA
                                        waveA = waveB
                                        waveB = tmp
                                        scratch.waveA = waveA
                                        scratch.waveB = waveB
                                        waveSize = nextWaveSize
                                    }
                                }
                                for (ri in 0..<reachedCount) {
                                    val rIdx = stepReached[ri]
                                    val reachableTile = tileList[rIdx]
                                    if (avoidDamagingTerrain && unit.getDamageFromTerrain(reachableTile) > 0)
                                        continue
                                    if (avoidEnemyTerritory && reachableTile.isEnemyTerritory(civilization))
                                        continue
                                    if (rIdx == destIdx) return buildPath(tileToCheck)
                                    if (hasParent.get(rIdx)) continue
                                    if (!isUnknownTileWeShouldAssumeToBePassable(reachableTile) && !canMoveToFast(rIdx, reachableTile))
                                        continue
                                    setParent(rIdx, tileToCheck)
                                    newTilesToCheck.add(reachableTile)
                                }
                            } finally {
                                for (ri in 0..<reachedCount) distArr[stepReached[ri]] = Float.MAX_VALUE
                            }
                        }
                    }

                    if (newTilesToCheck.isEmpty()) {
                        // there is NO PATH (eg blocked by enemy units)
                        pathfindingCache.setShortestPathCache(destination, emptyList())
                        return emptyList()
                    }

                    // add newTilesToCheck to visitedTiles so we do not path over these tiles in a later iteration
                    for (tile in newTilesToCheck) visitedTilesBitset.set(tile.zeroBasedIndex)
                    // no need to check tiles that are surrounded by reachable tiles, only need to check the edgemost tiles.
                    // Because anything we can reach from intermediate tiles, can be more easily reached by the edgemost tiles,
                    // since we'll have to pass through an edgemost tile in order to reach the destination anyway
                    tilesToCheck = newTilesToCheck.filterNot { tile -> tile.neighbors.all { visitedTilesBitset.get(it.zeroBasedIndex) } }

                    distance++
                }
            } finally {
                for (k in 0..<parentCount) parentTile[parentTouched[k]] = null
                for (k in 0..<passCount) passThroughByte[passTouched[k]] = 0
                for (k in 0..<moveCount) canMoveToByte[moveTouched[k]] = 0
                hasParent.clear()
                visitedTilesBitset.clear()
                movementCostCache.clear()
            }
        } finally {
            scratch.inUse = false
        }
        return emptyList()
    }

    class UnreachableDestinationException(msg: String) : Exception(msg)

    @Readonly
    fun getTileToMoveToThisTurn(finalDestination: Tile): Tile {
        val currentTile = unit.getTile()
        if (currentTile == finalDestination) return currentTile

        // If we can fly, head there directly
        if ((unit.baseUnit.isAirUnit() || unit.isPreparingParadrop()) && canMoveTo(finalDestination)) return finalDestination

        val distanceToTiles = getDistanceToTiles()

        // If the tile is far away, we need to build a path how to get there, and then take the first step
        if (!distanceToTiles.containsKey(finalDestination)) {
            val shortestDestination = getShortestPath(finalDestination).firstOrNull()
                ?: throw UnreachableDestinationException("$unit ${unit.currentTile} cannot reach $finalDestination")
            if (shortestDestination !in distanceToTiles)
                return distanceToTiles.keys.minBy { it.aerialDistanceTo(finalDestination) }
            return shortestDestination
        }

        // we should be able to get there this turn
        if (canMoveTo(finalDestination))
            return finalDestination

        // Someone is blocking to the path to the final tile...
        val destinationNeighbors = finalDestination.neighbors
        return when (currentTile) {
            in destinationNeighbors -> currentTile // We're right nearby anyway, no need to move
            else -> destinationNeighbors
                .filter { distanceToTiles.containsKey(it) && canMoveTo(it) }
                .minByOrNull { distanceToTiles.getValue(it).totalMovement } // we can get a little closer
                ?: currentTile // We can't get closer...
        }
    }

    /**
     * @return The tile that we reached this turn
     */
    fun headTowards(destination: Tile): Tile {
        val destinationTileThisTurn = getTileToMoveToThisTurn(destination)
        moveToTile(destinationTileThisTurn)
        return unit.currentTile
    }

    /** This is performance-heavy - use as last resort, only after checking everything else!
     *  Also note that REACHABLE tiles are not necessarily tiles that the unit CAN ENTER
     *  @see canReachInCurrentTurn
     */
    @Readonly
    fun canReach(destination: Tile) = canReachCommon(destination) {
        getShortestPath(it).any()
    }

    /** Cached and thus not as performance-heavy as [canReach] */
    @Readonly
    fun canReachInCurrentTurn(destination: Tile) = canReachCommon(destination) {
        getDistanceToTiles().containsKey(it)
    }

    @Readonly
    private inline fun canReachCommon(destination: Tile, @Readonly specificFunction: (Tile) -> Boolean) = when {
        unit.cache.cannotMove ->
            destination == unit.getTile()
        unit.baseUnit.isAirUnit() ->
            unit.currentTile.aerialDistanceTo(destination) <= unit.getAirUnitMovementRange()
        unit.isPreparingParadrop() ->
            canParadropOn(destination, unit.currentTile.aerialDistanceTo(destination))
        else ->
            specificFunction(destination)  // Note: Could pass destination as implicit closure from outer fun to lambda, but explicit is clearer
    }

    /**
     * @param includeOtherEscortUnit determines whether or not this method will also check its the other escort unit if it has one
     * Leave it as default unless you know what [getReachableTilesInCurrentTurn] does.
     */
    @Readonly
    fun getReachableTilesInCurrentTurn(includeOtherEscortUnit: Boolean = true): Sequence<Tile> {
        return when {
            unit.cache.cannotMove -> sequenceOf(unit.getTile())
            unit.baseUnit.isAirUnit() ->
                unit.getTile().getTilesInDistanceRange(IntRange(1, unit.getAirUnitMovementRange()))
            unit.isPreparingParadrop() -> {
                unit.getTile().getTilesInDistance(unit.cache.paradropDestinationTileFilters.maxOf { it.value } )
                    .filter { unit.movement.canParadropOn(it, it.aerialDistanceTo(unit.getTile())) }
            }
            includeOtherEscortUnit && unit.isEscorting() -> {
                    val otherUnitTiles = unit.getOtherEscortUnit()!!.movement.getReachableTilesInCurrentTurn(false).toSet()
                    unit.movement.getDistanceToTiles().filter { otherUnitTiles.contains(it.key) }.keys.asSequence()
                }
            else -> unit.movement.getDistanceToTiles().keys.asSequence()
        }
    }

    /** Returns whether we can perform a swap move to the specified tile */
    @Readonly
    fun canUnitSwapTo(destination: Tile): Boolean {
        return canReachInCurrentTurn(destination) && canUnitSwapToReachableTile(destination)
    }

    /** Returns the tiles to which we can perform a swap move */
    @Readonly
    fun getUnitSwappableTiles(): Sequence<Tile> {
        return getReachableTilesInCurrentTurn().filter { canUnitSwapToReachableTile(it) }
    }

    /**
     * Returns whether we can perform a unit swap move to the specified tile, given that it is
     * reachable in the current turn
     */
    @Readonly
    private fun canUnitSwapToReachableTile(reachableTile: Tile, checkEscorted: Boolean = true): Boolean {
        // Air units cannot swap
        if (unit.baseUnit.isAirUnit()) return false
        // We can't swap with ourself
        if (reachableTile == unit.getTile()) return false
        if (unit.cache.cannotMove) return false
        if (!unit.hasMovement()) return false  // A* incorrectly reports occupied tiles as reachable when movement==0

        // Check whether the tile contains a unit of the same type as us that we own and that can also reach our tile in its current turn.
        // When looking for escort formation swaps, however, the 'other' unit should be taken disregarding this unit's type.
        // (So when we have a escorting Warrior+Worker pair, and want to move that pair to a tile with just a Worker or juse a Warrior,
        // we can get the Swap button no matter which of the pair we selected first)
        val escortedUnit = if (checkEscorted && unit.isEscorting()) unit.getOtherEscortUnit() else null // Only isEscorting has the actual flag check
        fun MapUnit.getMatchInReachableTile() =
            if (isCivilian()) reachableTile.civilianUnit
            else reachableTile.militaryUnit
        val otherUnit =
            unit.getMatchInReachableTile()
            ?: escortedUnit?.getMatchInReachableTile()
            ?: return false
        val ourPosition = unit.getTile()
        if (otherUnit.owner != unit.owner
            || otherUnit.cache.cannotMove  // redundant but faster, line below would cover it too
            || !otherUnit.hasMovement()  // A* incorrectly reports occupied tiles as reachable when movement==0
            || !otherUnit.movement.canReachInCurrentTurn(ourPosition)) return false

        if (!canMoveTo(reachableTile, allowSwap = true)) return false
        if (!otherUnit.movement.canMoveTo(ourPosition, allowSwap = true)) return false

        if (escortedUnit == null) return true // All clear!

        // Check whether the escorted unit can move OR swap too
        if (escortedUnit.movement.canMoveTo(reachableTile, allowSwap = false, includeOtherEscortUnit = false)) return true
        return escortedUnit.movement.canUnitSwapToReachableTile(reachableTile, false)
    }

    /**
     * Displace a unit - choose a viable tile close by if possible and 'teleport' the unit there.
     * This will not use movement points or check for a possible route.
     * It is used e.g. if an enemy city expands its borders, or trades or diplomacy change a unit's
     * allowed position. Does not teleport transported units on their own, these are teleported when
     * the transporting unit is moved.
     * Does not capture enemy civilians; this is not an attack.
     * CAN DESTROY THE UNIT.
     */
    fun teleportToClosestMoveableTile() {
        unit.stopEscorting()
        if (unit.isTransported) return // handled when carrying unit is teleported
        var allowedTile: Tile? = null
        var distance = 0
        // When we didn't limit the allowed distance the game would sometimes spend a whole minute looking for a suitable tile.

        if (canPassThrough(unit.getTile())
            && !isCityCenterCannotEnter(unit.getTile()))
            return // This unit can stay here - e.g. it has "May enter foreign tiles without open borders"

        // Forced displacement is not an attack. [canMoveTo] treats an enemy civilian as enterable so
        // ordinary movement can capture them, but accepting that tile here would capture them as a
        // side effect of borders, trades, or diplomacy, and can leave the victim's old owner
        // automating an instance that now belongs to Barbarians. Another civ's unit can only be
        // passed through, so a destination must be empty or already hold a unit of ours.
        fun isDisplacementDestination(tile: Tile): Boolean {
            if (!canMoveTo(tile)) return false
            val currentCivInTile = tile.getFirstUnit()?.civ
            return currentCivInTile == null || currentCivInTile == unit.civ
        }

        while (allowedTile == null && distance < 5) {
            distance++
            allowedTile = unit.getTile().getTilesAtDistance(distance)
                // can the unit be placed safely there? Is tile either unowned or friendly?
                .filter { isDisplacementDestination(it) && it.getOwner()?.isAtWarWith(unit.civ) != true }
                // out of those where it can be placed, can it reach them in any meaningful way?
                .firstOrNull { getPathBetweenTiles(unit.currentTile, it).contains(it) }
        }

        // No tile within 4 spaces? move him to a city.
        val origin = unit.getTile()
        if (allowedTile == null)
            allowedTile = unit.civ.cities.flatMap { it.getTiles() }
                .sortedBy { it.aerialDistanceTo(origin) }.firstOrNull { isDisplacementDestination(it) }

        if (allowedTile != null) {
            unit.removeFromTile() // we "teleport" them away
            unit.putInTile(allowedTile)
            // Cancel sleep or fortification if forcibly displaced - for now, leave movement / auto / explore orders
            if (unit.isSleeping() || unit.isFortified() || unit.isGuarding())
                unit.action = null
            unit.mostRecentMoveType = UnitMovementMemoryType.UnitTeleported

            teleportTransportedUnitsTo(origin, allowedTile)
        }
        // it's possible that there is no close tile, and all the guy's cities are full.
        // Nothing we can do.
        else unit.destroy()
    }

    /**
     * Moves the units [unit] is carrying from [origin] to [destination], keeping them transported.
     *
     * Deliberately not [MapUnit.canTransport]: that rejects a unit once the carrier is at capacity,
     * which is true of every payload already aboard a full carrier. These are not new passengers.
     */
    fun teleportTransportedUnitsTo(origin: Tile, destination: Tile) {
        val payloadUnits = origin.getUnits()
            .filter { it.isTransported && it.owner == unit.owner && unit.isTransportTypeOf(it) }
            .toList()
        for (payload in payloadUnits) {
            payload.removeFromTile()
            payload.putInTile(destination)
            payload.isTransported = true // restore the flag to not leave the payload in the city
            payload.mostRecentMoveType = UnitMovementMemoryType.UnitTeleported
        }
    }

    fun moveToTile(destination: Tile, considerZoneOfControl: Boolean = true): Unit = timeThis<Unit>("moveToTile") {
        if (destination == unit.getTile() || unit.isDestroyed) return // already here (or dead)!
        // Reset closestEnemy chache
        val escortUnit = if (unit.isEscorting()) unit.getOtherEscortUnit()!! else null

        if (unit.baseUnit.isAirUnit()) { // air units move differently from all other units
            if (unit.action != UnitActionType.Automate.value) unit.action = null
            unit.removeFromTile()
            unit.isTransported = false // it has left the carrier by own means
            unit.putInTile(destination)
            unit.currentMovement = 0f
            unit.mostRecentMoveType = UnitMovementMemoryType.UnitTeleported
            clearPathfindingCache()
            return
        }

        if (unit.isPreparingParadrop()) { // paradropping units move differently
            // Reject an over-capacity landing before removeFromTile, or a failed putInTile strands the carrier.
            if (!canMoveTo(destination)) return
            val origin = unit.getTile()
            unit.action = null
            unit.removeFromTile()
            unit.putInTile(destination)
            unit.mostRecentMoveType = UnitMovementMemoryType.UnitTeleported

            teleportTransportedUnitsTo(origin, destination)

            unit.useMovementPoints(1f)
            unit.attacksThisTurn += 1
            // Check if unit maintenance changed
            // Is also done for other units, but because we skip everything else, we have to manually check it
            // The reason we skip everything, is that otherwise `getPathToTile()` throws an exception
            // As we can not reach our destination in a single turn
            if (unit.canGarrison()
                && (unit.getTile().isCityCenter() || destination.isCityCenter())
                && unit.civ.hasUnique(UniqueType.UnitsInCitiesNoMaintenance)
            ) unit.civ.updateStatsForNextTurn()
            clearPathfindingCache()
            return
        }

        // Snapshot before leaving the origin. [MapUnit.canTransport] is destination-dependent and
        // rejects a full carrier's existing passengers, so it must not decide who travels.
        val payloadUnits = snapshotTransportedPassengers()
        val distanceToTiles = getDistanceToTiles(considerZoneOfControl)
        val pathToDestination = distanceToTiles.getPathToTile(destination)
        val movableTiles = pathToDestination.takeWhile { canPassThrough(it) }
        val lastReachableTile = movableTiles.lastOrNull { canMoveTo(it, carriedPayload = payloadUnits) }
            ?: return  // no tiles can pass though/can move to
        unit.mostRecentMoveType = UnitMovementMemoryType.UnitMoved
        val pathToLastReachableTile = distanceToTiles.getPathToTile(lastReachableTile)

        if (unit.isFortified() || unit.isGuarding() || unit.isSetUpForSiege() || unit.isSleeping())
            unit.action = null // un-fortify/un-setup/un-sleep after moving

        // If this unit is a carrier, keep record of its air payload whereabouts.
        val origin = unit.getTile()
        var needToFindNewRoute = false
        // Cache this in case something goes wrong

        var lastReachedEnterableTile = unit.getTile()
        var previousTile = unit.getTile()
        var passingMovementSpent = 0f // Movement points spent since last tile we could end our turn on


        for (tile in pathToLastReachableTile) {
            if (!unit.movement.canPassThrough(tile)) {
                // AAAH something happened making our previous path invalid
                // Maybe we spawned a unit using ancient ruins, or our old route went through
                // fog of war, and we found an obstacle halfway?
                // Anyway: PANIC!! We stop this route, and after leaving the game in a valid state,
                // we try again.
                needToFindNewRoute = true
                break // If you ever remove this break, remove the `assumeCanPassThrough` param below
            }

            // This fixes a bug where tiles in the fog of war would always only cost 1 mp
            if (!unit.civ.gameInfo.gameParameters.godMode)
                passingMovementSpent += MovementCost.getMovementCostBetweenAdjacentTiles(unit, previousTile, tile)

            // In case something goes wrong, cache the last tile we were able to end on
            // We can assume we can pass through this tile, as we would have broken earlier
            if (unit.movement.canMoveTo(tile, assumeCanPassThrough = true, carriedPayload = payloadUnits)) {
                lastReachedEnterableTile = tile
                unit.useMovementPoints(passingMovementSpent)
                unit.removeFromTile()
                unit.putInTile(tile) // Required for ruins,

                if (escortUnit != null) {
                    escortUnit.movement.moveToTile(tile)
                    unit.startEscorting() // Need to re-apply this
                }

                passingMovementSpent = 0f
            }

            previousTile = tile

            // We can't continue, stop here.
            if (unit.isDestroyed || unit.currentMovement - passingMovementSpent < Constants.minimumMovementEpsilon) {
                break
            }
        }

        val finalTileReached = lastReachedEnterableTile

        // Silly floats which are almost zero
        if (unit.currentMovement < Constants.minimumMovementEpsilon)
            unit.currentMovement = 0f


        // bring along the payloads snapshotted at the origin. Not re-selected with [MapUnit.canTransport]:
        // that looks at the destination and drops passengers once the carrier is full.
        for (payload in payloadUnits) {
            payload.removeFromTile()
            for (tile in pathToLastReachableTile) {
                payload.moveThroughTile(tile)
                if (tile == finalTileReached) break // this is the final tile the transport reached
            }
            payload.putInTile(finalTileReached)
            payload.isTransported = true // restore the flag to not leave the payload in the city
            payload.mostRecentMoveType = UnitMovementMemoryType.UnitMoved
        }

        // Unit maintenance changed
        if (unit.canGarrison()
            && (origin.isCityCenter() || finalTileReached.isCityCenter())
            && unit.civ.hasUnique(UniqueType.UnitsInCitiesNoMaintenance)
        ) unit.civ.updateStatsForNextTurn()

        // Under rare cases (see #8044), we can be headed to a tile and *the entire path* is blocked by other units, so we can't "enter" that tile.
        // If, in such conditions, the *destination tile* is unenterable, needToFindNewRoute will trigger, so we need to catch this situation to avoid infinite loop
        if (needToFindNewRoute && unit.currentTile != origin) {
            moveToTile(destination, considerZoneOfControl)
        }

        if (unit.currentTile != origin) {
            clearPathfindingCache()
            unit.getOtherEscortUnit()?.movement?.clearPathfindingCache()
        }
        unit.updateUniques()
    }

    /**
     * Swaps this unit with the unit on the given tile
     * Precondition: this unit can swap-move to the given tile, as determined by canUnitSwapTo
     */
    fun swapMoveToTile(destination: Tile, keepEscorting: Boolean = false) {
        if (keepEscorting && unit.isEscorting()) return swapMoveEscortPair(destination)

        unit.stopEscorting()
        val otherUnit = (
            if (unit.isCivilian())
                destination.civilianUnit
            else
                destination.militaryUnit
            )?: return // The precondition guarantees that there is an eligible same-type unit at the destination
        otherUnit.stopEscorting()
        val ourOldPosition = unit.getTile()
        val theirOldPosition = otherUnit.getTile()

        val ourPayload = ourOldPosition.getUnits().filter { it.isTransported && unit.isTransportTypeOf(it) }.toList()
        val theirPayload = theirOldPosition.getUnits().filter { it.isTransported && otherUnit.isTransportTypeOf(it) }.toList()

        // Swap the units
        // Step 1: Release the destination tile
        otherUnit.removeFromTile()
        for (payload in theirPayload)
            payload.removeFromTile()
        // Step 2: Perform the movement
        unit.movement.moveToTile(destination)
        // Step 3: Release the newly taken tile
        unit.removeFromTile()
        for (payload in ourPayload)
            payload.removeFromTile()
        // Step 4: Restore the initial position after step 1
        otherUnit.putInTile(theirOldPosition)
        for (payload in theirPayload) {
            payload.putInTile(theirOldPosition)
            payload.isTransported = true // restore the flag to not leave the payload in the city
        }
        // Step 5: Perform the another movement
        otherUnit.movement.moveToTile(ourOldPosition)
        // Step 6: Restore the position in the new tile after step 3
        unit.putInTile(theirOldPosition)
        for (payload in ourPayload) {
            payload.putInTile(theirOldPosition)
            payload.isTransported = true // restore the flag to not leave the payload in the city
        }
        // Step 6: Update states
        otherUnit.mostRecentMoveType = UnitMovementMemoryType.UnitMoved
        unit.mostRecentMoveType = UnitMovementMemoryType.UnitMoved
        clearPathfindingCache()
        unit.getOtherEscortUnit()?.movement?.clearPathfindingCache()
    }

    private fun swapMoveEscortPair(destination: Tile) {
        val escortedUnit = unit.getOtherEscortUnit() ?: return
        val destinationWasEscortingUnit = destination.militaryUnit?.takeIf { it.isEscorting() }
        unit.stopEscorting() // If a moveToTile comes first - it would try to keep the escort and fail
        fun MapUnit.needsSwapTo() = (if (isCivilian()) destination.civilianUnit else destination.militaryUnit) != null
        fun MapUnit.swapOrMoveToDestination() =
            if (needsSwapTo()) movement.swapMoveToTile(destination)
            else movement.moveToTile(destination)
        unit.swapOrMoveToDestination()
        escortedUnit.swapOrMoveToDestination()
        unit.startEscorting()
        destinationWasEscortingUnit?.startEscorting()
    }

    @Readonly
    private fun isCityCenterCannotEnter(tile: Tile) = tile.isCityCenter()
        && tile.getOwner() != unit.civ
        && !tile.getCity()!!.hasJustBeenConquered

    /**
     * Designates whether we can enter the tile - without attacking
     * DOES NOT designate whether we can reach that tile in the current turn
     * @param includeOtherEscortUnit determines whether or not this method will also check if the other escort unit [canMoveTo] if it has one.
     * Leave it as default unless you know what [canMoveTo] does.
     * @param carriedPayload passengers to count for a carrier, for [moveToTile] to pass the ones it
     * snapshotted at the origin. By default these are the passengers on the carrier's current tile.
     */
    @Readonly
    fun canMoveTo(tile: Tile, assumeCanPassThrough: Boolean = false, allowSwap: Boolean = false, includeOtherEscortUnit: Boolean = true, carriedPayload: List<MapUnit>? = null) =
        getCannotMoveToReason(tile, assumeCanPassThrough, allowSwap, includeOtherEscortUnit, carriedPayload) == null

    enum class CannotMoveToReason{
        TerrainImpassable,
        BoatCannotGoOnLand,
        CannotEmbark,
        CannotEnterOcean,
        CannotEnterForeignLand,
        CannotEnterCityCenter,
        EscortCannotMove,
        TileIsNotEmpty,
        NoAirUnitTransport,
    }

    @Readonly
    fun getCannotMoveToReason(tile: Tile, assumeCanPassThrough: Boolean = false, allowSwap: Boolean = false, includeOtherEscortUnit: Boolean = true, carriedPayload: List<MapUnit>? = null): CannotMoveToReason? {
        if (unit.baseUnit.isAirUnit())
            return getAirUnitCannotMoveToReason(tile, unit)

        val canPassThroughReason = if (assumeCanPassThrough) null else cannotPassThroughReason(tile)
        if (canPassThroughReason != null) return canPassThroughReason

        // even if they'll let us pass through, we can't enter their city - unless we just captured it
        if (isCityCenterCannotEnter(tile))
            return CannotMoveToReason.CannotEnterCityCenter

        if (includeOtherEscortUnit && unit.isEscorting()
            && !unit.getOtherEscortUnit()!!.movement.canMoveTo(tile, assumeCanPassThrough, allowSwap, includeOtherEscortUnit = false))
            return CannotMoveToReason.EscortCannotMove

        val tileIsEmpty = if (unit.isCivilian())
            (tile.civilianUnit == null || (allowSwap && tile.civilianUnit!!.owner == unit.owner))
                && (tile.militaryUnit == null || tile.militaryUnit!!.owner == unit.owner)
        else
        // can skip checking for airUnit since not a city
            (tile.militaryUnit == null || (allowSwap && tile.militaryUnit!!.owner == unit.owner))
                && (tile.civilianUnit == null || tile.civilianUnit!!.owner == unit.owner || unit.civ.isAtWarWith(tile.civilianUnit!!.civ))

        if (!tileIsEmpty) return CannotMoveToReason.TileIsNotEmpty

        if (carrierPayloadCannotEnter(tile, allowSwap, carriedPayload)) return CannotMoveToReason.NoAirUnitTransport

        return null
    }

    /**
     * Owned passengers already aboard. Not new boarding requests: [MapUnit.canTransport] would reject
     * them once the carrier is full, and it also depends on whichever tile the carrier currently occupies.
     */
    @Readonly
    private fun snapshotTransportedPassengers(): List<MapUnit> {
        if (!unit.hasTile()) return emptyList()
        return unit.getTile().getUnits()
            .filter { it.isTransported && it.owner == unit.owner && unit.isTransportTypeOf(it) }
            .toList()
    }

    /**
     * A loaded carrier may only end its turn where the whole payload still fits in carrier slots.
     * City air slots are a separate pool: untransported aircraft are not counted.
     * Same-tile placement stays allowed so an already over-capacity carrier can be put back on its tile.
     */
    @Readonly
    private fun carrierPayloadCannotEnter(tile: Tile, allowSwap: Boolean, payload: List<MapUnit>?): Boolean {
        if (unit.hasTile() && tile == unit.getTile()) return false

        if (payload == null) {
            // Non-carriers never carry a payload. Checked before scanning the tile: canMoveTo is hot.
            if (!unit.hasUnique(UniqueType.CarryAirUnits) && !unit.hasUnique(UniqueType.CarryExtraAirUnits))
                return false
            val livePayload = snapshotTransportedPassengers()
            if (livePayload.isEmpty()) return false
            return !carriedPayloadFits(tile, livePayload, allowSwap)
        }
        if (payload.isEmpty()) return false
        return !carriedPayloadFits(tile, payload, allowSwap)
    }

    /** Military or civilian unit standing on [tile] that a swap would move away. */
    @Readonly
    private fun unitLeavingOnSwap(tile: Tile): MapUnit? {
        val departing = if (unit.isCivilian()) tile.civilianUnit else tile.militaryUnit
        if (departing == null || departing == unit) return null
        if (departing.owner != unit.owner) return null
        return departing
    }

    /**
     * Prospective transported occupancy is destination transported aircraft plus [payload].
     * Passengers already on the destination, and aircraft a swap will take away, are not counted twice.
     * Each incoming aircraft is checked against that group and added only after it fits.
     */
    @Readonly
    private fun carriedPayloadFits(tile: Tile, payload: List<MapUnit>, allowSwap: Boolean): Boolean {
        @LocalState
        val projected = ArrayList<MapUnit>(payload.size + tile.airUnits.size)
        val departing = if (allowSwap) unitLeavingOnSwap(tile) else null
        for (occupant in tile.airUnits) {
            if (!occupant.isTransported) continue
            if (occupant in payload) continue
            if (departing != null && occupant.owner == departing.owner && departing.isTransportTypeOf(occupant))
                continue
            projected.add(occupant)
        }
        for (passenger in payload) {
            if (unit.checkCarryCapacity(passenger, projected.asSequence()) <= 0) return false
            projected.add(passenger)
        }
        return true
    }

    @Readonly
    private fun getAirUnitCannotMoveToReason(tile: Tile, unit: MapUnit): CannotMoveToReason? {
        // landing in the city
        if (tile.isCityCenter()) {
            if (tile.airUnits.filter { !it.isTransported }.size < tile.getCity()!!.getMaxAirUnits() && tile.getCity()?.civ == unit.civ)
                return null // if city is free - no problem, get in
        } // let's check whether it enters city on carrier now...

        if (tile.militaryUnit != null) {
            val unitAtDestination = tile.militaryUnit!!
            if (unitAtDestination.canTransport(unit)) return null
        }
        return CannotMoveToReason.NoAirUnitTransport
    }

    // Can a paratrooper land at this tile?
    @Readonly
    private fun canParadropOn(destination: Tile, distance: Int): Boolean {
        if (unit.cache.cannotMove) return false

        // Can only move to tiles within range that are visible and not impassible
        // Based on some testing done in the base game
        if (destination.isImpassible() || !unit.civ.viewableTiles.contains(destination)) return false

        // The destination is valid if any of the `tileFilters` match, and is within range
        for ((tileFilter, distanceAllowed) in unit.cache.paradropDestinationTileFilters) {
            if (distance <= distanceAllowed && destination.matchesFilter(tileFilter, unit.civ)) return true
        }

        return false
    }

    /**
     * @returns whether this unit can pass through [tile].
     * Note that sometimes, a tile can be passed through but not entered. Use [canMoveTo] to
     * determine whether a unit can enter a tile.
     *
     * This is the most called function in the entire game,
     * so multiple callees of this function have been optimized,
     * because optimization on this function results in massive benefits!
     * @param includeOtherEscortUnit determines whether or not this method will also check if the other escort unit [canPassThrough] if it has one.
     * Leave it as default unless you know what [canPassThrough] does.
     */
    @Readonly
    fun canPassThrough(tile: Tile, includeOtherEscortUnit: Boolean = true): Boolean
        = cannotPassThroughReason(tile, includeOtherEscortUnit) == null

    @Readonly
    fun cannotPassThroughReason(tile: Tile, includeOtherEscortUnit: Boolean = true): CannotMoveToReason? {
        if (tile.isImpassible()) {
            // special exception - ice tiles are technically impassible, but some units can move through them anyway
            // helicopters can pass through impassable tiles like mountains
            if (!unit.cache.canPassThroughImpassableTiles && !(unit.cache.canEnterIceTiles && tile.terrainFeatureObjects.any { it.isIce })
                // carthage-like uniques sometimes allow passage through impassible tiles
                && !(unit.civ.passThroughImpassableUnlocked && unit.civ.passableImpassables.contains(tile.lastTerrain.name)))
                return CannotMoveToReason.TerrainImpassable
        }
        if (tile.isLand
            && unit.baseUnit.isWaterUnit
            && !tile.isCityCenter())
            return CannotMoveToReason.BoatCannotGoOnLand

        val unitSpecificAllowOcean: Boolean by lazy {
            unit.civ.tech.specificUnitsCanEnterOcean &&
                unit.civ.getMatchingUniques(UniqueType.UnitsMayEnterOcean)
                    .any { unit.matchesFilter(it.params[0]) }
        }
        if (tile.isWater && unit.baseUnit.isLandUnit && !unit.cache.canMoveOnWater) {
            if (!unit.civ.tech.unitsCanEmbark) return CannotMoveToReason.CannotEmbark
            if (unit.cache.cannotEmbark) return CannotMoveToReason.CannotEmbark
            if (tile.isOcean && !unit.civ.tech.embarkedUnitsCanEnterOcean && !unitSpecificAllowOcean)
                return CannotMoveToReason.CannotEnterOcean
        }
        if (tile.isOcean && !unit.civ.tech.allUnitsCanEnterOcean) { // Apparently all Polynesian naval units can enter oceans
            if (!unitSpecificAllowOcean && unit.cache.cannotEnterOceanTiles) return CannotMoveToReason.CannotEnterOcean
        }

        if (unit.cache.canEnterCityStates && tile.getOwner()?.isCityState == true)
            return null
        if (!unit.cache.canEnterForeignTerrain && !tile.canCivPassThrough(unit.civ)) return CannotMoveToReason.CannotEnterForeignLand

        // The first unit is:
        //   1. Either military unit
        //   2. or unprotected civilian
        //   3. or unprotected air unit while no civilians on tile
        val firstUnit = tile.getFirstUnit()
        // Moving to non-empty tile
        if (firstUnit != null && unit.civ != firstUnit.civ) {
            // Allow movement through unguarded, at-war Civilian Unit. Capture on the way
            // But not for Embarked Units capturing on Water
            if (!(unit.baseUnit.isLandUnit && tile.isWater && !unit.cache.canMoveOnWater)
                && firstUnit.isCivilian() && unit.civ.isAtWarWith(firstUnit.civ))
                return null
            // Cannot enter hostile tile with any unit in there
            if (unit.civ.isAtWarWith(firstUnit.civ))
                return CannotMoveToReason.TileIsNotEmpty
        }
        if (includeOtherEscortUnit && unit.isEscorting()) {
            val escortReason = unit.getOtherEscortUnit()!!.movement.cannotPassThroughReason(tile,false)
            if (escortReason != null) return escortReason
        }
        return null
    }


    /**
     * @param includeOtherEscortUnit determines whether or not this method will also check if the other escort units [getDistanceToTiles] if it has one.
     * Leave it as default unless you know what [getDistanceToTiles] does.
     */
    @Readonly @Suppress("purity") // fills the per-unit cache
    fun getDistanceToTiles(
        considerZoneOfControl: Boolean = true,
        passThroughCacheNew: ArrayList<Boolean?>? = null,
        movementCostCache: IntFloatMap? = null,
        includeOtherEscortUnit: Boolean = true
    ): PathsToTilesWithinTurn {
        if (UncivGame.Current.settings.useAStarPathfinding) {
            if (!considerZoneOfControl) require(includeOtherEscortUnit)
            val pathingMap = if (!considerZoneOfControl) aStarPathingWithoutZoneControl
                else if (includeOtherEscortUnit || !unit.isEscorting()) aStarPathing
                else aStarPathingWithoutEscort
            return pathingMap.getMovementToTilesAtPosition()
        }
        // Only the default call is cacheable - callers passing their own caches expect them to be filled
        val isDefaultCall = considerZoneOfControl && includeOtherEscortUnit
            && passThroughCacheNew == null && movementCostCache == null
        if (isDefaultCall) {
            pathfindingCache.getDistanceToTilesCache()?.let { return it }
        }

        val distanceToTiles = getMovementToTilesAtPosition(
            unit.currentTile.position,
            unit.currentMovement,
            considerZoneOfControl,
            null,
            passThroughCacheNew ?: ArrayList(unit.getTile().tileMap.tileList.size),
            movementCostCache ?: IntFloatMap(),
            includeOtherEscortUnit
        )

        if (isDefaultCall) pathfindingCache.setDistanceToTilesCache(distanceToTiles)
        return distanceToTiles
    }

    /**
     *  Get a road path for the "Connect road" unit action. A valid path must include the current tile.
     */
    @Readonly
    fun getRoadPath(destinationTile: Tile): List<Tile>? =
        if (UncivGame.Current.settings.useAStarPathfinding)
            roadPathing.getShortestPath(destinationTile)?.let { listOf(unit.currentTile) + it }
        else MapPathing.getRoadPath(unit.civ, unit.getTile(), destinationTile)

    /**
     * @returns the set of [Tile] between [from] and [to] tiles.
     * It takes into account the terrain and units possibilities of entering the terrain,
     * however ignores the diplomatic aspects of such movement like crossing closed borders.
     */
    private fun getPathBetweenTiles(from: Tile, to: Tile): MutableSet<Tile> {
        val tmp = unit.cache.canEnterForeignTerrain
        unit.cache.canEnterForeignTerrain = true // the trick to ignore tiles owners
        val bfs = BFS(from) { canPassThrough(it) }
        bfs.stepUntilDestination(to)
        unit.cache.canEnterForeignTerrain = tmp
        return bfs.getReachedTiles()
    }

    fun clearPathfindingCache() {
        pathfindingCache.clear()
        aStarPathing.clear()
        aStarPathingWithoutZoneControl.clear()
        aStarPathingWithoutEscort.clear()
        roadPathing.clear()
    }

}

/**
 * Cache for the results of [UnitMovement.getDistanceToTiles] accounting for zone of control.
 * [UnitMovement.getDistanceToTiles] is called in numerous places for AI pathfinding so
 * being able to skip redundant calculations helps out over a long game (especially with high level
 * AI or a big map). Same thing with [UnitMovement.getShortestPath] which is called in
 * [UnitMovement.canReach] and in [UnitMovement.headTowards]. Often, the AI will
 * see if it can reach a tile using canReach then if it can, it will headTowards it. We can cache
 * the result since otherwise this is a redundant calculation that will find the same path.
 */
class PathfindingCache(private val unit: MapUnit) {
    private var shortestPathCache = listOf<Tile>()
    private var destination: Tile? = null
    private var movement = -1f
    private var currentTile: Tile? = null
    private var distanceToTilesCache: PathsToTilesWithinTurn? = null

    /** Check if the caches are valid (only checking if the unit has moved or consumed movement points;
     * the isPlayerCivilization check is performed in the functions because we want isValid() == false
     * to have a specific behavior) */
    @Readonly private fun isValid(): Boolean = (movement == unit.currentMovement) && (unit.getTile() == currentTile)

    fun getShortestPathCache(destination: Tile): List<Tile> {
        if (unit.civ.isHuman()) return listOf()
        if (isValid() && this.destination == destination) {
            return shortestPathCache
        }
        return listOf()
    }

    fun setShortestPathCache(destination: Tile, newShortestPath: List<Tile>) {
        if (unit.civ.isHuman()) return
        if (isValid()) {
            shortestPathCache = newShortestPath
            this.destination = destination
        }
    }

    /** Cached result of the default [UnitMovement.getDistanceToTiles]. AI only, same validity as the shortest path cache */
    fun getDistanceToTilesCache(): PathsToTilesWithinTurn? =
        if (unit.civ.isHuman() || !isValid()) null else distanceToTilesCache

    fun setDistanceToTilesCache(paths: PathsToTilesWithinTurn) {
        if (unit.civ.isHuman() || !isValid()) return
        distanceToTilesCache = paths
    }

    fun clear() {
        distanceToTilesCache = null
        movement = unit.currentMovement
        currentTile = unit.getTile()
        destination = null
        shortestPathCache = listOf()
    }
}

/** Should contain current unit location even when it has no movement */
class PathsToTilesWithinTurn : LinkedHashMap<Tile, UnitMovement.ParentTileAndTotalMovement>() {
    @Readonly fun getPathToTile(tile: Tile): List<Tile> {
        if (!containsKey(tile)) {
            Log.debug("PathsToTilesWithinTurn#getPathToTile does not contain $tile: $this")
            throw Exception("Can't reach $tile")
        }
        val reversePathList = ArrayList<Tile>()
        var currentTile = tile
        while (get(currentTile)!!.parentTile != currentTile) {
            reversePathList.add(currentTile)
            currentTile = get(currentTile)!!.parentTile
        }
        return reversePathList.reversed()
    }
}

private class ShortestPathScratch(val size: Int) {
    var inUse = false
    val visitedTiles = BitSet(size)
    val hasParent = BitSet(size)
    val parentTile = arrayOfNulls<Tile>(size)
    var parentTouched = IntArray(256)
    val passThroughByte = ByteArray(size)
    var passTouched = IntArray(256)
    val canMoveToByte = ByteArray(size)
    var moveTouched = IntArray(256)
    val stepDist = FloatArray(size) { Float.MAX_VALUE }
    var stepReached = IntArray(128)
    var waveA = IntArray(128)
    var waveB = IntArray(128)
    val movementCostCache = IntFloatMap()
}

private val shortestPathScratchPool = ThreadLocal<ShortestPathScratch?>()

private fun acquireShortestPathScratch(mapSize: Int): ShortestPathScratch {
    val existing = shortestPathScratchPool.get()
    if (existing != null && !existing.inUse && existing.size >= mapSize) {
        existing.inUse = true
        return existing
    }
    val created = ShortestPathScratch(mapSize).also { it.inUse = true }
    if (existing == null || existing.size < mapSize) shortestPathScratchPool.set(created)
    return created
}
