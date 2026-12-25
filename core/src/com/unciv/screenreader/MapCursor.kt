package com.unciv.screenreader

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.unciv.models.translations.tr
import com.unciv.ui.objectdescriptions.TileDescription
import com.unciv.ui.screens.worldscreen.WorldScreen
import com.unciv.view.MapUnitView
import com.unciv.view.TileView
import com.unciv.view.getCapital
import com.unciv.view.hasMovement

/**
 *  A keyboard cursor on the world map, moving one tile at a time and reading each.
 *
 *  Tiles have neighbors at 12, 2, 4, 6, 8 and 10 o'clock. Up and down go to 12 and 6. Left and right alternate between
 *  the upper and the lower neighbor, so pressing the same key repeatedly follows a row as it looks on screen.
 */
internal class MapCursor(val worldScreen: WorldScreen) {
    private var tile: TileView? = null
    private var isNextStepUpwards = true

    private var lastSelectedUnit: MapUnitView? = null
    private var lastUnitTableText = ""

    /** What can be done on the clicked tile, as it was last read to the player. Empty if nothing was. */
    private var announcedAction = ""
    private var isWaitingForActions = false
    private var isCityJustClicked = false
    /** So the unit's new state doesn't cut off what the action just said, like combat damage */
    private var isActionJustDone = false

    /** @param arrowKey One of the four arrow [Keys] */
    fun move(arrowKey: Int) {
        val oldTile = tile
        if (oldTile == null) {
            goTo(getStartingTile())
            return
        }
        val clockPosition = when (arrowKey) {
            Keys.UP -> 12
            Keys.DOWN -> 6
            Keys.LEFT -> if (isNextStepUpwards) 10 else 8
            else -> if (isNextStepUpwards) 2 else 4
        }
        val newTile = worldScreen.selectedGameView.tileMapView.getClockPositionNeighbor(oldTile, clockPosition)
        if (newTile == null) {
            ScreenReader.say("Edge of the map".tr())
            return
        }

        if (arrowKey == Keys.LEFT || arrowKey == Keys.RIGHT) isNextStepUpwards = !isNextStepUpwards
        goTo(newTile)
    }

    private fun goTo(newTile: TileView) {
        tile = newTile
        announcedAction = "" // what was read belongs to the tile we are leaving
        isWaitingForActions = false
        isActionJustDone = false
        worldScreen.mapHolder.setCenterPosition(newTile.position(), immediately = true, selectUnit = false)
        val description = describe(newTile)
        ScreenReader.focus(ScreenReaderNode(description, ScreenReaderRole.MapTile, spokenOverride = description))
    }

    private fun getStartingTile(): TileView {
        val capital = worldScreen.selectedGameView.civView.getCapital()
        if (capital != null) return capital.getCenterTile()
        return worldScreen.mapHolder.tileGroups.keys.first()
    }

    private fun describe(tile: TileView): String {
        if (!tile.isExplored()) return "Unexplored".tr()
        val parts = arrayListOf(TileDescription.getPlainText(tile))
        if (!tile.isVisible()) parts += "Not visible".tr()
        val yields = tile.getTileStats(worldScreen.selectedGameView.civView).toStringWithoutIcons()
        if (yields.isNotEmpty()) parts += yields
        return parts.joinToString(", ")
    }

    /** Clicks the tile. Once the player has heard what can be done there, like moving or attacking, does that instead. */
    fun press() {
        val tile = tile
        if (tile == null) { // never click what the player hasn't heard of
            goTo(getStartingTile())
            return
        }

        val cityButton = worldScreen.mapHolder.tileGroups[tile]!!.layerCityButton.cityButton
        if (cityButton != null && !canSelectedUnitGoTo(tile)) {
            isCityJustClicked = !cityButton.isButtonMoved // The second click opens the city
            ScreenReaderUi.press(cityButton)
            return
        }

        val action = getTileAction()
        val wasAnnounced = action != null && announcedAction == ScreenReaderUi.describe(action).spokenText
        val isSameTile = tile == worldScreen.mapHolder.selectedTile
        announcedAction = ""
        if (action != null && wasAnnounced && isSameTile) {
            isActionJustDone = true
            val result = ScreenReaderUi.press(action)
            if (result != null) ScreenReader.say(result)
            return
        }

        worldScreen.mapHolder.onTileClicked(tile)
        isWaitingForActions = true
    }

    private fun canSelectedUnitGoTo(tile: TileView): Boolean {
        val unit = worldScreen.bottomUnitTable.selectedUnit ?: return false
        return unit.hasMovement() && unit.getTile() != tile
    }

    /** The button to attack, or the one floating above the clicked tile, e.g. to move there */
    private fun getTileAction(): Actor? {
        val battleTable = worldScreen.battleTable
        if (battleTable.isVisible) return battleTable.attackButton
        for (overlay in worldScreen.mapHolder.unitActionOverlays) {
            if (overlay !is Group) continue
            val button = ScreenReaderUi.focusableActors(overlay).firstOrNull()
            if (button != null) return button
        }
        return null
    }

    /** To be called every frame: says what changed, whether through the keys here or any other way. */
    fun announceChanges() {
        announceUnit()
        announceTileAction()
        announceCity()
    }

    /** The unit table shows the selected unit or city, so it changes when that moves, acts, or another one is selected. */
    private fun announceUnit() {
        val unitTable = worldScreen.bottomUnitTable
        val unit = unitTable.selectedUnit
        if (unit != null && unit != lastSelectedUnit) tile = unit.getTile()
        lastSelectedUnit = unit

        val text = ScreenReaderUi.textInside(unitTable.unitNameLabel) + ", " + ScreenReaderUi.textInside(unitTable.descriptionTable)
        if (text == lastUnitTableText) return
        // The first time is right after the name of the screen, let that finish
        val isFirstTime = lastUnitTableText.isEmpty()
        lastUnitTableText = text
        ScreenReader.say(text, interrupt = !isFirstTime && !isActionJustDone)
        isActionJustDone = false
    }

    /** What can be done on a tile takes a while to find out, so this comes some frames after the click. */
    private fun announceTileAction() {
        if (!isWaitingForActions) return
        val isReady = worldScreen.mapHolder.unitActionOverlays.isNotEmpty() && !worldScreen.shouldUpdate
        if (!isReady) return
        isWaitingForActions = false

        val action = getTileAction()
        if (action == null) {
            val unit = worldScreen.bottomUnitTable.selectedUnit
            if (unit != null && unit.getTile() != tile) ScreenReader.say("Can't move there".tr(), interrupt = false)
            return
        }

        announcedAction = ScreenReaderUi.describe(action).spokenText
        val battleTable = worldScreen.battleTable
        if (battleTable.isVisible) ScreenReader.say(ScreenReaderUi.textInside(battleTable), interrupt = false)
        ScreenReader.say(announcedAction + ". " + "Press Enter again to do it".tr(), interrupt = false)
    }

    /** Waits for the update, because that is when [announceUnit] says which city was selected. */
    private fun announceCity() {
        if (!isCityJustClicked || worldScreen.shouldUpdate) return
        isCityJustClicked = false
        ScreenReader.say("Press Enter again to open the city".tr(), interrupt = false)
    }
}
