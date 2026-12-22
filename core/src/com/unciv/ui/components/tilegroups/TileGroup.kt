package com.unciv.ui.components.tilegroups

import com.badlogic.gdx.scenes.scene2d.Group
import com.unciv.view.CivView
import com.unciv.view.TileView
import com.unciv.ui.components.tilegroups.layers.*
import kotlin.math.pow
import kotlin.math.sqrt

/**
 *  The actors that draw one tile on a map: terrain, roads, borders, improvements, resources, yields,
 *  overlays, units and the city button, each in its own [TileLayer].
 *
 *  The layers are not children of this [Group]. [TileGroupMap] collects each kind of layer from all tile groups
 *  into one shared container, so for example all terrain is drawn before any unit. This group only holds the
 *  tile's position and size; its own [draw] and [act] do nothing for the layers.
 *
 *  Subclasses: [WorldTileGroup] for the main map, [CityTileGroup] for the city screen.
 *  Used directly for the map editor and single-tile pictures, where there is no viewing civ.
 *
 *  @param tileView The tile to show, as seen by the viewing civ (or without one, see [update]).
 *  @param tileSetStrings Image names of the tileset in use.
 *  @param groupSize Width and height of this group. Slightly larger than [TileGroupMap.groupSize] so neighbouring
 *         hexagons overlap and leave no gaps.
 */
@Suppress("LeakingThis") // The layers are built with `this` before subclasses are initialized; they only keep the reference
open class TileGroup(
    tileView: TileView,
    val tileSetStrings: TileSetStrings,
    groupSize: Float = TileGroupMap.groupSize + 4
) : Group() {

    /** A var because if we're spectator, the viewing civ can change as we select different civs to view as */
    var tileView: TileView = tileView
        private set

    /** Explored neighbors of [tileView]. Computed once per [update] and shared by all layers, which read it only from within their own update */
    var neighbors: List<TileView> = tileView.getNeighbors().toList()
        private set

    /** Cache simple but frequent calculations.
     * Honestly, I got these numbers empirically by printing `.x` and `.y` after `.center()`, and I'm not totally
     * clear on the stack of transformations that makes them work. But they are still exact ratios, AFAICT. */
    val hexagonImageWidth = groupSize * 1.5f
    val hexagonImageOriginX = hexagonImageWidth / 2f
    val hexagonImageOriginY = sqrt((hexagonImageWidth / 2f).pow(2) - (hexagonImageWidth / 4f).pow(2))
    val hexagonImagePosition = Pair(-hexagonImageOriginX / 3f, -hexagonImageOriginY / 4f)

    /** Set for small single-tile pictures (map editor, Civilopedia), which leave out roads */
    var isForMapEditorIcon = false

    val layerTerrain = TileLayerTerrain(this, groupSize)
    val layerFeatures = TileLayerFeatures(this, groupSize)
    val layerBorders = TileLayerBorders(this, groupSize)
    val layerMisc = TileLayerMisc(this, groupSize)
    val layerResource = TileLayerResource(this, groupSize)
    val layerImprovement = TileLayerImprovement(this, groupSize)
    val layerYield = TileLayerYield(this, groupSize)
    val layerOverlay = TileLayerOverlay(this, groupSize)
    val layerUnitArt = TileLayerUnitSprite(this, groupSize)
    val layerUnitFlag = TileLayerUnitFlag(this, groupSize)
    val layerCityButton = TileLayerCityButton(this, groupSize)

    /** All layers, in the order they are updated. [TileGroupMap] decides the order they are drawn in. */
    private val allLayers = listOf(
        layerTerrain,
        layerFeatures, // includes roads
        layerBorders,
        layerResource,
        layerImprovement,
        layerMisc, // yields, citizens, arrows, starting locations (editor)
        layerYield,
        layerOverlay, // highlight, fog, crosshair
        layerUnitArt,
        layerUnitFlag,
        layerCityButton
    )

    init {
        this.setSize(groupSize, groupSize)
        this.isTransform = false // Cannot be a NonTransformGroup as this causes font-rendered terrain to be upside-down
        // Layers are registered into TileMapLayer containers in TileGroupMap; they are not
        // scene-graph children of this Group (only this Group itself lives in tileGroupLayer).
        layerTerrain.update(null)
    }

    /** Whether [viewingCiv] currently sees this tile (not just explored it) */
    fun isViewable(viewingCiv: CivView) = tileView.isForceVisible()
            || viewingCiv.canSeeTile(tileView)
            || viewingCiv.isSpectator()

    /** Clears what the layers show, for a tile that is unexplored but next to explored ones */
    private fun reset() {
        layerTerrain.reset()
        layerBorders.reset()
        layerMisc.reset()
        layerResource.reset()
        layerImprovement.reset()
        layerYield.reset()
        layerOverlay.reset()
        layerUnitArt.reset()
        layerUnitFlag.reset()
    }

    private fun setAllLayersVisible(isVisible: Boolean) {
        for (layer in allLayers) layer.isVisible = isVisible
    }

    /**
     *  Refreshes all layers for [viewingCiv].
     *
     *  A `null` viewing civ means no game (map editor, single-tile pictures): everything is shown.
     *  For a spectator the viewing civ can change between calls, in which case [tileView] is swapped for the same
     *  tile as the new civ sees it. Unexplored tiles are hidden, or shown as fog when an explored tile is next to them.
     */
    open fun update(viewingCiv: CivView? = null) {
        if (viewingCiv == null) {
            if (tileView.getCivView() != null)
                throw Exception("Shouldn't be able to get from civ-view to null-view -" +
                        " civ-view is for games, null-view is for map editor and single-tile visualization!")
        } else {
            val newTileMapView = viewingCiv.gameView.tileMapView
            if (tileView.tileMapView !== newTileMapView) 
                // We switched viewers - e.g. spectator changing who it's spectating as
                tileView = viewingCiv.gameView.getTile(tileView)
        }
        neighbors = tileView.getNeighbors().toList()
        layerMisc.removeHexOutline()
        layerMisc.hideTerrainOverlay()
        layerOverlay.hideHighlight()
        layerOverlay.hideCrosshair()
        layerOverlay.hideGoodCityLocationIndicator()

        // Do not update layers if tile is not explored by viewing player
        if (viewingCiv != null && !(tileView.isForceVisible() || viewingCiv.hasExplored(tileView))) {
            // Layers are about to be hidden/reset, so their cached update keys no longer describe their state
            for (layer in allLayers) layer.invalidate()
            if (neighbors.isEmpty()) {
                // No explored neighbors - hide all layers
                setAllLayersVisible(false)
            } else {
                // Has explored neighbors - reveal layers partially
                setAllLayersVisible(true) // visible, but...
                reset() // ...may not contain much
                layerOverlay.setUnexplored(viewingCiv)
            }
            return
        }

        setAllLayersVisible(true)

        for (layer in allLayers) layer.update(viewingCiv)
    }

    /** Does nothing: the layers are acted on by their own containers in [TileGroupMap] */
    override fun act(delta: Float) {}
}
