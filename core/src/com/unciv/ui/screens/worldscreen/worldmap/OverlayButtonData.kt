package com.unciv.ui.screens.worldscreen.worldmap

import com.unciv.Constants
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.components.input.semantics
import com.unciv.view.hasMovement
import com.unciv.view.isPreparingParadrop
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.utils.Align
import com.unciv.logic.automation.unit.UnitAutomation
import com.unciv.models.UncivSound
import com.unciv.models.translations.tr
import com.unciv.ui.audio.SoundPlayer
import com.unciv.ui.components.extensions.*
import com.unciv.ui.components.input.KeyCharAndCode
import com.unciv.ui.components.input.KeyboardBinding
import com.unciv.ui.components.input.keyShortcuts
import com.unciv.ui.components.input.onActivation
import com.unciv.ui.components.widgets.UnitIconGroup
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.ui.screens.espionage.EspionageScreen
import com.unciv.view.ForeignCityView
import com.unciv.view.MapUnitView
import com.unciv.view.SpyView
import com.unciv.view.TileView

/** Interface for creating floating "action" buttons on tiles */
interface OverlayButtonData {
    fun createButton(worldMapHolder: WorldMapHolder): Actor
}

const val buttonSize = 60f
const val smallerCircleSizes = 25f

class MoveHereOverlayButtonData(
    val unitToTurnsToDestination: HashMap<MapUnitView, Int>,
    val tileView: TileView
) : OverlayButtonData {
    override fun createButton(worldMapHolder: WorldMapHolder): Actor {
        return getMoveHereButton(worldMapHolder)
    }

    private fun getMoveHereButton(worldMapHolder: WorldMapHolder): Group {
        val isParadrop = unitToTurnsToDestination.keys.all { it.isPreparingParadrop() }
        val image = if (isParadrop)
            ImageGetter.getUnitActionPortrait("Paradrop", buttonSize / 2)
        else ImageGetter.getStatIcon("Movement")
            .apply { color = ImageGetter.CHARCOAL; width = buttonSize / 2; height = buttonSize / 2 }
        val moveHereButton = image
            .surroundWithCircle(buttonSize - 2, false)
            .surroundWithCircle(buttonSize, false, ImageGetter.CHARCOAL)

        if (!isParadrop) {
            val numberCircle = unitToTurnsToDestination.values.maxOrNull()!!.tr().toLabel(fontSize = 14)
                .apply { setAlignment(Align.center) }
                .surroundWithCircle(smallerCircleSizes - 2, color = BaseScreen.skinStrings.skinConfig.baseColor.darken(0.3f))
                .surroundWithCircle(smallerCircleSizes, false)
            moveHereButton.addActor(numberCircle)
        }

        moveHereButton.semantics("Move here", value = {
            val unitNames = unitToTurnsToDestination.keys.joinToString { it.displayName().tr(hideIcons = true) }
            "$unitNames, ${unitToTurnsToDestination.values.max()}${Fonts.turn}"
        })

        val firstUnit = unitToTurnsToDestination.keys.first()
        val unitIcon = if (unitToTurnsToDestination.size == 1) UnitIconGroup(firstUnit, smallerCircleSizes)
        else unitToTurnsToDestination.size.tr().toLabel(fontColor = firstUnit.civ().getInnerColor()).apply { setAlignment(
            Align.center) }
            .surroundWithCircle(smallerCircleSizes).apply { circle.color = firstUnit.civ().getOuterColor() }
        unitIcon.y = buttonSize - unitIcon.height
        moveHereButton.addActor(unitIcon)

        val unitsThatCanMove = unitToTurnsToDestination.keys.filter { it.hasMovement() }
        if (unitsThatCanMove.isEmpty()) moveHereButton.color.a = 0.5f
        else {
            moveHereButton.onActivation(UncivSound.Silent) {
                worldMapHolder.moveUnitToTargetTile(unitsThatCanMove, tileView)
            }
            moveHereButton.keyShortcuts.add(KeyCharAndCode.TAB)
        }
        return moveHereButton
    }
}

// Contains the data required to draw a "swap with" button
class SwapWithOverlayButtonData(val unitView: MapUnitView, val tileView: TileView) : OverlayButtonData {
    override fun createButton(worldMapHolder: WorldMapHolder): Actor {
        return getSwapWithButton(worldMapHolder)
    }

    fun getSwapWithButton(worldMapHolder: WorldMapHolder): Group {
        val swapWithButton = Group()
        swapWithButton.setSize(buttonSize, buttonSize)
        swapWithButton.addActor(ImageGetter.getCircle(size = buttonSize))
        swapWithButton.addActor(
            ImageGetter.getImage("OtherIcons/Swap").apply {
                color = ImageGetter.CHARCOAL
                setSize(buttonSize / 2)
                center(swapWithButton)
            }
        )

        val unitIcon = UnitIconGroup(unitView, smallerCircleSizes)
        unitIcon.y = buttonSize - unitIcon.height
        swapWithButton.addActor(unitIcon)

        swapWithButton.onActivation(UncivSound.Silent) {
            worldMapHolder.swapMoveUnitToTargetTile(unitView, tileView)
        }
        swapWithButton.keyShortcuts.add(KeyCharAndCode.TAB)
        swapWithButton.semantics("Swap units")

        return swapWithButton
    }
}

// Contains the data required to draw a "connect road" button
class ConnectRoadOverlayButtonData(val unitView: MapUnitView, val tileView: TileView) : OverlayButtonData {
    override fun createButton(worldMapHolder: WorldMapHolder): Actor {
        return getConnectRoadButton(worldMapHolder)
    }

    private fun getConnectRoadButton(worldMapHolder: WorldMapHolder): Group {
        val connectRoadButton = Group()
        connectRoadButton.setSize(buttonSize, buttonSize)
        connectRoadButton.addActor(ImageGetter.getUnitActionPortrait("RoadConnection", buttonSize * 0.8f).apply {
            center(connectRoadButton)
        }
        )

        val unitIcon = UnitIconGroup(unitView, smallerCircleSizes)
        unitIcon.y = buttonSize - unitIcon.height
        connectRoadButton.addActor(unitIcon)

        connectRoadButton.onActivation(UncivSound.Silent) {
            connectRoadToTargetTile(worldMapHolder, unitView, tileView)
        }
        connectRoadButton.keyShortcuts.add(KeyboardBinding.ConnectRoad)
        connectRoadButton.semantics("Connect road")

        return connectRoadButton
    }

    private fun connectRoadToTargetTile(worldMapHolder: WorldMapHolder, unitView: MapUnitView, tileView: TileView) {
        unitView.tryStartRoadConnection(tileView)
        UnitAutomation.automateUnitMoves(unitView)

        SoundPlayer.play(UncivSound("wagon"))

        worldMapHolder.worldScreen.shouldUpdate = true
        worldMapHolder.removeUnitActionOverlay()

        // Make highlighting go away
        worldMapHolder.worldScreen.bottomUnitTable.selectedUnitIsConnectingRoad = false
    }
}

// Contains the data required to draw a "move spy" button
class MoveSpyOverlayButtonData(val spyView: SpyView, val cityView: ForeignCityView?) : OverlayButtonData {
    override fun createButton(worldMapHolder: WorldMapHolder): Actor {
        return getMoveSpyButton(worldMapHolder)
    }

    private fun getMoveSpyButton(worldMapHolder: WorldMapHolder): Group {
        val spyActionButton = Group()
        spyActionButton.setSize(buttonSize, buttonSize)
        spyActionButton.addActor(ImageGetter.getCircle(size = buttonSize))
        if (cityView != null) {
            spyActionButton.addActor(
                ImageGetter.getStatIcon("Movement").apply {
                    name = "Button"
                    color = ImageGetter.CHARCOAL
                    setSize(buttonSize / 2)
                    center(spyActionButton)
                }
            )
            spyActionButton.addActor(
                ImageGetter.getImage("OtherIcons/Spy_White")
                    .surroundWithCircle(smallerCircleSizes, color = ImageGetter.CHARCOAL).apply {
                        setPosition(2f, spyActionButton.height - 2f, Align.topLeft)
                    }
            )
        } else {
            spyActionButton.addActor(
                ImageGetter.getImage("OtherIcons/Close").apply {
                    name = "Button"
                    color = Color.RED
                    setSize(buttonSize / 2)
                    center(spyActionButton)
                }
            )
        }

        val worldScreen = worldMapHolder.worldScreen
        spyActionButton.onActivation(UncivSound.Silent) {
            if (cityView != null) {
                spyView.tryMoveTo(cityView)
                worldScreen.game.pushScreen { EspionageScreen(worldScreen.selectedCiv, worldScreen) }
            } else {
                worldScreen.game.pushScreen { EspionageScreen(worldScreen.selectedCiv, worldScreen) }
                worldScreen.bottomUnitTable.selectSpy(null)
            }
            worldMapHolder.removeUnitActionOverlay()
            worldMapHolder.selectedTile = null
            worldScreen.shouldUpdate = true
            worldScreen.bottomUnitTable.selectSpy(null)
        }
        spyActionButton.keyShortcuts.add(KeyCharAndCode.TAB)
        spyActionButton.keyShortcuts.add(KeyCharAndCode.RETURN)
        spyActionButton.semantics(if (cityView != null) "Move" else Constants.cancel)

        return spyActionButton
    }
}
