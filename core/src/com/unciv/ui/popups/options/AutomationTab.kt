package com.unciv.ui.popups.options

import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.CheckBox
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.unciv.GUI
import com.unciv.models.metadata.GameSettings

internal class AutomationTab(
    optionsPopup: OptionsPopup
): OptionsPopupTab(optionsPopup) {
    lateinit var autoPlayMaxTurnsSliderTable: Table
    lateinit var autoPlayMaxTurnsSliderCell: Cell<Table>
    private lateinit var hintCityProductionCheckbox: CheckBox
//     val fullAutoPlayTable: Table
//     val fullAutoPlayCell: Cell<Table>

    override fun lateInitialize() {
        top() // So the dynamically displayed parts won't make the page jump up and down
        add().row() // Empty Cell for the "ensure layout won't jump" line below

        addHeader("Automation")

        addCheckbox("Auto-assign city production", settings::autoAssignCityProduction, updateWorld = true) {
            allCitiesChooseNextConstruction(it)
            hintCityProductionCheckbox.isDisabled = settings.autoAssignCityProduction
        }
        hintCityProductionCheckbox = addCheckbox("Suggest city production", settings::hintCityProduction)
        hintCityProductionCheckbox.isDisabled = settings.autoAssignCityProduction
        getCell(hintCityProductionCheckbox).padLeft(42f)

        addCheckbox("Auto-build roads", settings::autoBuildingRoads)
        addCheckbox("Automated workers replace improvements", settings::automatedWorkersReplaceImprovements)
        addCheckbox("Stop automated workers from removing vegetation terrain", settings::stopAutomatedWorkersRemoveVegetation)
        addCheckbox("Automated units move on turn start", settings::automatedUnitsMoveOnTurnStart, updateWorld = true)
        addCheckbox("Automated units can upgrade", settings::automatedUnitsCanUpgrade)
        addSelectBox("Automatically choose promotions", settings::automaticPromotions, GameSettings.AutomaticPromotions.entries)
        addCheckbox("Cities auto-bombard at end of turn", settings::citiesAutoBombardAtEndOfTurn)
        addCheckbox("Auto-assign specialists in new cities", settings::autoAssignSpecialistsInNewCities)

        addHeader("AutoPlay")

        addCheckbox("Show AutoPlay button", settings.autoPlay::showAutoPlayButton, updateWorld = true) {
            GUI.getWorldScreenIfActive()?.autoPlay?.stopAutoPlay()
        }

        addCheckbox("AutoPlay until victory", settings.autoPlay::autoPlayUntilEnd) {
            autoPlayMaxTurnsSliderCell.setActor(if (it) null else autoPlayMaxTurnsSliderTable)
            pack()
        }

        autoPlayMaxTurnsSliderCell = addWrapped {
            addSlider("Multi-turn AutoPlay amount", settings.autoPlay.autoPlayMaxTurns, 1, 200, 1) { value, _ ->
                settings.autoPlay.autoPlayMaxTurns = value.toInt()
            }
        }
        autoPlayMaxTurnsSliderTable = autoPlayMaxTurnsSliderCell.actor
        this.cells[0].minWidth(autoPlayMaxTurnsSliderTable.minWidth) // ensure layout won't jump when slider is hidden/shown

        if (settings.autoPlay.autoPlayUntilEnd)
            autoPlayMaxTurnsSliderCell.setActor(null)

//         addCheckbox("Full AutoPlay AI", settings.autoPlay::fullAutoPlayAI) {
//             fullAutoPlayCell.setActor(if (it) fullAutoPlayTable else null)
//             pack()
//         }
//         fullAutoPlayCell = addWrapped {
//             addAutoPlaySections()
//         }
//         fullAutoPlayTable = fullAutoPlayCell.actor
//         if (!settings.autoPlay.fullAutoPlayAI)
//            fullAutoPlayCell.setActor(null)

        super.lateInitialize()
    }

//     private fun Table.addAutoPlaySections() {
//         defaults().space(5f)
//         addCheckbox("AutoPlay Military", settings.autoPlay::autoPlayMilitary)
//         addCheckbox("AutoPlay Civilian", settings.autoPlay::autoPlayCivilian)
//         addCheckbox("AutoPlay Economy", settings.autoPlay::autoPlayEconomy)
//         addCheckbox("AutoPlay Diplomacy", settings.autoPlay::autoPlayDiplomacy)
//         addCheckbox("AutoPlay Technology", settings.autoPlay::autoPlayTechnology)
//         addCheckbox("AutoPlay Policies", settings.autoPlay::autoPlayPolicies)
//         addCheckbox("AutoPlay Religion", settings.autoPlay::autoPlayReligion)
//     }

    private fun allCitiesChooseNextConstruction(shouldAutoAssignCityProduction: Boolean) {
        if (!shouldAutoAssignCityProduction) return
        val worldScreen = GUI.getWorldScreenIfActive() ?: return
        if (!worldScreen.selectedGameView.civView.isCurrentPlayer() || !worldScreen.selectedGameView.civView.isHuman()) return
        for (city in worldScreen.gameInfo.getCurrentPlayerCivilization().cities) {
            city.cityConstructions.chooseNextConstruction()
        }
    }
}
