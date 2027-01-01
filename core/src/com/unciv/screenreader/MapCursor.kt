package com.unciv.screenreader

import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.unciv.models.translations.tr
import com.unciv.ui.components.tilegroups.citybutton.CityButton
import com.unciv.ui.objectdescriptions.TileDescription
import com.unciv.ui.screens.worldscreen.WorldScreen
import com.unciv.view.MapUnitView
import com.unciv.view.TileView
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
    private var isWaitingForCity = false
    private var isCityAnnounced = false
    /** So the unit's new state doesn't cut off what the action just said, like combat damage */
    var isActionJustDone = false

    /** @param arrowKey One of the four arrow [Keys] */
    fun move(arrowKey: Int) {
        val oldTile = tile
        if (oldTile == null) {
            goTo(getStartingTile())
            return
        }
        val clockPositions = when (arrowKey) {
            Keys.UP -> listOf(12)
            Keys.DOWN -> listOf(6)
            Keys.LEFT -> if (isNextStepUpwards) listOf(10, 8) else listOf(8, 10)
            else -> if (isNextStepUpwards) listOf(2, 4) else listOf(4, 2)
        }
        val tileMapView = worldScreen.selectedGameView.tileMapView
        // On the top and bottom row, one of the two can be missing
        val clockPosition = clockPositions.firstOrNull { tileMapView.getClockPositionNeighbor(oldTile, it) != null }
        if (clockPosition == null) {
            // Where the map ends is not known before exploring it
            ScreenReader.say(if (oldTile.isExplored()) "Edge of the map".tr() else "Unexplored".tr())
            return
        }

        if (arrowKey == Keys.LEFT || arrowKey == Keys.RIGHT) isNextStepUpwards = clockPosition == 8 || clockPosition == 4
        goTo(tileMapView.getClockPositionNeighbor(oldTile, clockPosition)!!)
    }

    private fun goTo(newTile: TileView) {
        tile = newTile
        forgetAnnouncements() // what was read belongs to the tile we are leaving
        isWaitingForActions = false
        isWaitingForCity = false
        isActionJustDone = false
        worldScreen.mapHolder.setCenterPosition(newTile.position(), immediately = true, selectUnit = false)
        val description = describe(newTile)
        ScreenReader.focus(ScreenReaderNode(description, ScreenReaderRole.MapTile, spokenOverride = description))
    }

    private fun forgetAnnouncements() {
        announcedAction = ""
        isCityAnnounced = false
    }

    /** The tile in the middle of the view, because the view stays in place between turns */
    private fun getStartingTile(): TileView {
        val mapHolder = worldScreen.mapHolder
        val viewport = Rectangle()
        mapHolder.getViewport(viewport)
        val viewCenter = viewport.getCenter(Vector2())
        val closest = mapHolder.tileGroups.entries.minBy { (_, tileGroup) ->
            viewCenter.dst2(tileGroup.x + tileGroup.width / 2, tileGroup.y + tileGroup.height / 2)
        }
        return closest.key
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

        val action = getTileAction()
        if (action != null && isAnnounced(action) && tile == worldScreen.mapHolder.selectedTile) {
            forgetAnnouncements()
            isActionJustDone = true
            ScreenReaderUi.press(action)
            return
        }

        val cityButton = worldScreen.mapHolder.tileGroups[tile]!!.layerCityButton.cityButton
        if (cityButton != null && !canSelectedUnitGoTo(tile)) {
            pressCity(cityButton)
            return
        }

        forgetAnnouncements()
        worldScreen.mapHolder.onTileClicked(tile)
        isWaitingForActions = true
    }

    private fun isAnnounced(action: Actor) = announcedAction == ScreenReaderUi.describe(action).spokenText

    /** The first click on a city selects it, the second one opens it. It can also be selected already. */
    private fun pressCity(cityButton: CityButton) {
        val isOpening = cityButton.isButtonMoved && isCityAnnounced
        if (isOpening || !cityButton.isButtonMoved) ScreenReaderUi.press(cityButton)
        isWaitingForCity = !isOpening
        forgetAnnouncements()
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
        if (worldScreen.shouldUpdate) return // the unit table still shows the previous unit
        announceUnit()
        announceTileAction()
        announceCity()
    }

    /** The unit table shows the selected unit or city, so it changes when that moves, acts, or another one is selected. */
    private fun announceUnit() {
        val unitTable = worldScreen.bottomUnitTable
        val unit = unitTable.selectedUnit
        val isOtherUnit = unit != lastSelectedUnit
        if (isOtherUnit) {
            forgetAnnouncements() // the button to move the previous unit can still be there
            if (unit != null) tile = unit.getTile()
        }
        lastSelectedUnit = unit

        val text = ScreenReaderUi.textInside(unitTable.unitNameLabel) + ", " + ScreenReaderUi.textInside(unitTable.descriptionTable)
        if (text == lastUnitTableText && !isOtherUnit) return
        // The first time is right after the name of the screen, let that finish
        val isFirstTime = lastUnitTableText.isEmpty()
        lastUnitTableText = text
        val interrupt = isOtherUnit && !isFirstTime && !isActionJustDone
        ScreenReader.say(text, interrupt, mayRepeat = isOtherUnit)
        isActionJustDone = false
    }

    /** What can be done on a tile takes a while to find out, so this comes some frames after the click. */
    private fun announceTileAction() {
        if (!isWaitingForActions) return
        if (worldScreen.mapHolder.unitActionOverlays.isEmpty()) return
        isWaitingForActions = false

        val action = getTileAction()
        if (action == null) {
            val unit = worldScreen.bottomUnitTable.selectedUnit
            if (unit != null && unit.getTile() != tile) ScreenReader.say("Can't move there".tr(), interrupt = false)
            return
        }

        val battleTable = worldScreen.battleTable
        if (battleTable.isVisible) ScreenReader.say(ScreenReaderUi.textInside(battleTable), interrupt = false)
        val description = ScreenReaderUi.describe(action)
        if (!description.enabled) {
            ScreenReader.say(description.spokenText, interrupt = false)
            return
        }
        announcedAction = description.spokenText
        ScreenReader.say(announcedAction + ". " + "Press Enter again to do it".tr(), interrupt = false)
    }

    private fun announceCity() {
        if (!isWaitingForCity) return
        isWaitingForCity = false
        isCityAnnounced = true
        ScreenReader.say("Press Enter again to open it".tr(), interrupt = false)
    }
}
