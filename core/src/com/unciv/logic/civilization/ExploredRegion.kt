package com.unciv.logic.civilization

import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.math.Vector2
import com.unciv.logic.IsPartOfGameInfoSerialization
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.HexMath
import com.unciv.logic.map.HexMath.getLatitude
import com.unciv.logic.map.HexMath.getLongitude
import com.unciv.logic.map.HexMath.worldFromLatLong
import com.unciv.logic.map.MapParameters
import com.unciv.logic.map.MapShape
import com.unciv.logic.map.TileMap
import com.unciv.logic.map.tile.Tile
import com.unciv.ui.components.tilegroups.TileGroupMap
import yairm210.purity.annotations.Readonly
import kotlin.math.abs
import kotlin.math.sqrt

class ExploredRegion : IsPartOfGameInfoSerialization {

    @Transient
    private var worldWrap = false

    @Transient
    private var evenMapWidth = false

    @Transient
    private var rectangularMap = false

    @Transient
    private var mapRadius = 0f

    @Transient
    private val tileRadius = TileGroupMap.groupSize * 0.8f

    @Transient
    private var shouldRecalculateCoords = true

    @Transient
    private var shouldUpdateMinimap = true

    // Rectangle for positioning the camera viewport on the minimap
    @Transient
    private val exploredRectangle = Rectangle()

    @Transient
    private var shouldRestrictX = false

    // Top left point of the explored region in stage (x;y) starting from the top left corner
    @Transient
    private val topLeftStage = Vector2()

    // Bottom right point of the explored region in stage (x;y) starting from the top left corner
    @Transient
    private val bottomRightStage = Vector2()

    // Top left point of the explored region in hex (long;lat) from the center of the map
    private val topLeft = Vector2()

    // Bottom right point of the explored region in hex (long;lat) from the center of the map
    private val bottomRight = Vector2()

    /** Off-map coordinates that this civ has legitimately observed do not exist (via unobstructed vision). */
    private val observedOffMapCoords = HashSet<HexCoord>()

    // Getters
    @Readonly fun shouldRecalculateCoords(): Boolean = shouldRecalculateCoords
    @Readonly fun shouldUpdateMinimap(): Boolean = shouldUpdateMinimap
    @Readonly fun getRectangle(): Rectangle = exploredRectangle
    @Readonly fun shouldRestrictX(): Boolean = shouldRestrictX
    @Readonly fun getLeftX(): Float = topLeftStage.x
    @Readonly fun getRightX(): Float = bottomRightStage.x
    @Readonly fun getTopY(): Float = topLeftStage.y
    @Readonly fun getBottomY(): Float = bottomRightStage.y

    fun clone(): ExploredRegion {
        val toReturn = ExploredRegion()
        toReturn.topLeft.set(topLeft)
        toReturn.bottomRight.set(bottomRight)
        toReturn.observedOffMapCoords.addAll(observedOffMapCoords)
        return toReturn
    }

    fun setMapParameters(mapParameters: MapParameters) {
        this.worldWrap = mapParameters.worldWrap
        evenMapWidth = worldWrap

        if (mapParameters.shape == MapShape.rectangular) {
            mapRadius = (mapParameters.mapSize.width / 2).toFloat()
            evenMapWidth = mapParameters.mapSize.width % 2 == 0 || evenMapWidth
            rectangularMap = true
        }
        else
            mapRadius = mapParameters.mapSize.radius.toFloat()
    }

    @Readonly
    fun isEmpty() = topLeft == Vector2.Zero && bottomRight == Vector2.Zero

    /** Check if tilePosition is beyond explored region and expand region if not */ 
    fun expandToInclude(tilePosition: HexCoord, explorerPosition: HexCoord?) {
        var mapExplored = false
        var longitude = getLongitude(tilePosition).toFloat()
        val latitude = getLatitude(tilePosition).toFloat()

        // First time call
        if (isEmpty()) {
            topLeft.set(longitude, latitude)
            bottomRight.set(longitude, latitude)
            shouldRecalculateCoords = true
            shouldUpdateMinimap = true
            return
        }

        // Check X coord
        if (topLeft.x >= bottomRight.x) {
            if (longitude > topLeft.x) {
                // For world wrap maps when the maximumX is reached, we move to a minimumX - 1f
                if (worldWrap && longitude == mapRadius) longitude = mapRadius * -1f
                topLeft.x = longitude
                mapExplored = true
            } else if (longitude < bottomRight.x) {
                // For world wrap maps when the minimumX is reached, we move to a maximumX + 1f
                if (worldWrap && longitude == (mapRadius * -1f + 1f)) longitude = mapRadius + 1f
                bottomRight.x = longitude
                mapExplored = true
            }
        } else {
            // When we cross the map edge with world wrap, the vectors are swapped along the x-axis
            if (longitude < bottomRight.x && longitude > topLeft.x) {
                val rightSideDistance: Float
                val leftSideDistance: Float

                // If we have explorerPosition, get distance to explorer
                // This solves situations when a newly explored cell is in the middle of an unexplored area
                if(explorerPosition != null) {
                    val explorerLongitude = getLongitude(explorerPosition)

                    rightSideDistance = if(explorerLongitude < 0 && bottomRight.x > 0)
                            // The explorer is still on the right edge of the map, but has explored over the edge
                            mapRadius * 2f + explorerLongitude - bottomRight.x
                        else
                            abs(explorerLongitude - bottomRight.x)

                    leftSideDistance = if(explorerLongitude > 0 && topLeft.x < 0)
                            // The explorer is still on the left edge of the map, but has explored over the edge
                            mapRadius * 2f - explorerLongitude + topLeft.x
                        else
                            abs(topLeft.x - explorerLongitude)
                } else {
                    // If we don't have explorerPosition, we calculate the distance to the edges of the explored region
                    // e.g. when capitals are revealed
                    rightSideDistance = bottomRight.x - longitude
                    leftSideDistance = longitude - topLeft.x
                }

                // Expand region from the nearest edge
                if (rightSideDistance > leftSideDistance)
                    topLeft.x = longitude
                else
                    bottomRight.x = longitude

                mapExplored = true
            }
        }

        // Check Y coord
        if (latitude > topLeft.y) {
            topLeft.y = latitude
            mapExplored = true
        } else if (latitude < bottomRight.y) {
            bottomRight.y = latitude
            mapExplored = true
        }

        if (mapExplored) {
            shouldRecalculateCoords = true
            shouldUpdateMinimap = true
        }
    }

    fun calculateStageCoords(mapMaxX: Float, mapMaxY: Float) {
        shouldRecalculateCoords = false

        // Check if we explored the whole world wrap map horizontally
        shouldRestrictX = bottomRight.x - topLeft.x != 1f

        // Get world (x;y)
        val topLeftWorld = worldFromLatLong(topLeft, tileRadius)
        val bottomRightWorld = worldFromLatLong(bottomRight, tileRadius)

        // Convert X to the stage coords
        val mapCenterX = if (evenMapWidth) (mapMaxX + TileGroupMap.groupSize + 4f) * 0.5f else mapMaxX * 0.5f
        var left = mapCenterX + topLeftWorld.x
        var right = mapCenterX + bottomRightWorld.x

        // World wrap over edge check
        if (left > mapMaxX) left = 10f
        if (right < 0f) right = mapMaxX - 10f

        // Convert Y to the stage coords
        val mapCenterY = if (rectangularMap) mapMaxY * 0.5f + TileGroupMap.groupSize * 0.25f else mapMaxY * 0.5f
        val top = mapCenterY-topLeftWorld.y
        val bottom = mapCenterY-bottomRightWorld.y

        topLeftStage.set(left, top)
        bottomRightStage.set(right, bottom)

        // Calculate rectangle for positioning the camera viewport on the minimap
        val yOffset = tileRadius * sqrt(3f) * 0.5f
        exploredRectangle.x = left - tileRadius
        exploredRectangle.y = mapMaxY - bottom - yOffset * 0.5f
        exploredRectangle.width = getWidth() * tileRadius * 1.5f
        exploredRectangle.height = getHeight() * yOffset
    }

    @Readonly
    fun isPositionInRegion(position: HexCoord): Boolean {
        if (isEmpty()) return false
        val long = getLongitude(position)
        val lat = getLatitude(position)
        if (lat > topLeft.y || lat < bottomRight.y) return false
        return if (topLeft.x >= bottomRight.x)
            long <= topLeft.x && long >= bottomRight.x   // plain range
        else
            long <= topLeft.x || long >= bottomRight.x   // wrapped: outside the gap
    }

    @Readonly
    fun getWidth(): Int {
        val result =
            if (topLeft.x >= bottomRight.x) topLeft.x - bottomRight.x
            else mapRadius * 2f - (bottomRight.x - topLeft.x)
        return result.toInt() + 1
    }

    @Readonly fun getHeight(): Int = (topLeft.y - bottomRight.y).toInt() + 1

    @Readonly fun getMinimapLeft(tileSize: Float) = (topLeft.x + 1f) * tileSize * -0.75f

    /** Helper to determine `MiniMap` staleness, together with [shouldUpdateMinimap].
     *  As [ExploredRegion] exists per Civilization, this requires there to be no more than one
     *  active `MiniMap` at a time. Call this when the MiniMap is done.
     */
    fun markMinimapUpdated() {
        shouldUpdateMinimap = false
    }

    /** Reset and rebuild for every tile [civ] has explored in [tileMap] */
    fun rebuildFor(tileMap: TileMap, civ: Civilization) {
        val exploredPositions = tileMap.values.asSequence()
            .filter { civ.hasExplored(it) }.map { it.position }
        rebuildFrom(tileMap.mapParameters, exploredPositions)
    }

    /** Reset and rebuild with [mapParameters] for all [exploredPositions] */
    fun rebuildFrom(mapParameters: MapParameters, exploredPositions: Sequence<HexCoord>) {
        setMapParameters(mapParameters)
        topLeft.set(0f, 0f)
        bottomRight.set(0f, 0f)   // back to the "empty" sentinel
        observedOffMapCoords.clear()
        for (position in exploredPositions)
            expandToInclude(position, null)
        shouldRecalculateCoords = true
        shouldUpdateMinimap = true
    }

    @Readonly
    private fun normalizeOffMapCoord(x: Int, y: Int): HexCoord {
        if (!worldWrap) return HexCoord.of(x, y)
        val wrapRadius = mapRadius.toInt()
        if (wrapRadius <= 0) return HexCoord.of(x, y)
        var nx = x
        var ny = y
        // Match TileMap.getIfTileExistsOrNull's (+/- wrapRadius, -/+ wrapRadius) wrap period
        while (nx - ny > wrapRadius) {
            nx -= wrapRadius
            ny += wrapRadius
        }
        while (nx - ny <= -wrapRadius) {
            nx += wrapRadius
            ny -= wrapRadius
        }
        return HexCoord.of(nx, ny)
    }

    @Readonly
    private inline fun forEachCoordAtDistance(originX: Int, originY: Int, distance: Int, op: (Int, Int) -> Unit) {
        var currentX = originX - distance
        var currentY = originY - distance
        repeat(distance) {
            op(currentX, currentY)
            op(2 * originX - currentX, 2 * originY - currentY)
            currentX += 1
        }
        repeat(distance) {
            op(currentX, currentY)
            op(2 * originX - currentX, 2 * originY - currentY)
            currentX += 1
            currentY += 1
        }
        repeat(distance) {
            op(currentX, currentY)
            op(2 * originX - currentX, 2 * originY - currentY)
            currentY += 1
        }
    }

    /** Record missing distance-1 neighbors around an observed [origin] (distance-1 vision is never blocked). */
    fun recordObservedOffMapNeighbors(tileMap: TileMap, origin: HexCoord) {
        val ox = origin.x
        val oy = origin.y
        for (i in neighborDeltaX.indices) {
            val nx = ox + neighborDeltaX[i]
            val ny = oy + neighborDeltaY[i]
            if (tileMap.getIfTileExistsOrNull(nx, ny) == null) {
                observedOffMapCoords.add(normalizeOffMapCoord(nx, ny))
            }
        }
    }

    /**
     * Record any off-map coordinates legitimately observed within [sightDistance] of [origin].
     * Respects terrain line-of-sight blocking so off-map tiles hidden behind hills/mountains are not recorded.
     */
    fun recordObservedOffMapCoords(
        tileMap: TileMap,
        origin: Tile,
        sightDistance: Int,
        canSeeOverObstacles: Boolean,
        visibleTiles: Set<Tile>
    ) {
        if (sightDistance <= 0) return
        val ox = origin.position.x
        val oy = origin.position.y
        val unitHeight = origin.unitHeight

        // Ring 1 is always unobstructed
        var clearOffMapThisCall: HashSet<HexCoord>? = null
        for (i in neighborDeltaX.indices) {
            val nx = ox + neighborDeltaX[i]
            val ny = oy + neighborDeltaY[i]
            if (tileMap.getIfTileExistsOrNull(nx, ny) == null) {
                val coord = normalizeOffMapCoord(nx, ny)
                observedOffMapCoords.add(coord)
                (clearOffMapThisCall ?: HashSet<HexCoord>().also { clearOffMapThisCall = it }).add(coord)
            }
        }

        // Rings 2..sightDistance: an off-map coord is observed only if an adjacent ring-(d-1) tile/coord has clear sight
        for (d in 2..sightDistance) {
            var nextRingOffMap: ArrayList<HexCoord>? = null
            forEachCoordAtDistance(ox, oy, d) { cx, cy ->
                if (tileMap.getIfTileExistsOrNull(cx, cy) != null) return@forEachCoordAtDistance
                var observed = canSeeOverObstacles
                if (!observed) {
                    for (i in neighborDeltaX.indices) {
                        val ix = cx + neighborDeltaX[i]
                        val iy = cy + neighborDeltaY[i]
                        if (HexMath.getDistance(ox, oy, ix, iy) != d - 1) continue
                        val innerTile = tileMap.getIfTileExistsOrNull(ix, iy)
                        if (innerTile != null) {
                            if (innerTile in visibleTiles && innerTile.tileHeight <= unitHeight) {
                                observed = true
                                break
                            }
                        } else if (clearOffMapThisCall != null && normalizeOffMapCoord(ix, iy) in clearOffMapThisCall) {
                            observed = true
                            break
                        }
                    }
                }
                if (observed) {
                    val coord = normalizeOffMapCoord(cx, cy)
                    observedOffMapCoords.add(coord)
                    (nextRingOffMap ?: ArrayList<HexCoord>().also { nextRingOffMap = it }).add(coord)
                }
            }
            if (nextRingOffMap != null) {
                (clearOffMapThisCall ?: HashSet<HexCoord>().also { clearOffMapThisCall = it }).addAll(nextRingOffMap)
            }
        }
    }

    @Readonly
    fun countObservedOffMapAtDistance(origin: HexCoord, distance: Int): Int {
        if (observedOffMapCoords.isEmpty() || distance <= 0) return 0
        var count = 0
        forEachCoordAtDistance(origin.x, origin.y, distance) { cx, cy ->
            if (normalizeOffMapCoord(cx, cy) in observedOffMapCoords) count++
        }
        return count
    }

    @Readonly
    fun countObservedOffMapInDistance(origin: HexCoord, distance: Int): Int {
        if (observedOffMapCoords.isEmpty() || distance <= 0) return 0
        var count = 0
        for (d in 1..distance) {
            forEachCoordAtDistance(origin.x, origin.y, d) { cx, cy ->
                if (normalizeOffMapCoord(cx, cy) in observedOffMapCoords) count++
            }
        }
        return count
    }

    companion object {
        private val neighborDeltaX = intArrayOf(1, 0, -1, -1, 0, 1)
        private val neighborDeltaY = intArrayOf(1, 1, 0, -1, -1, 0)
    }
}
