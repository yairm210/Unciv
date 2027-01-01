package com.unciv.ui.screens.worldscreen

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.civilization.AlertType
import com.unciv.logic.civilization.diplomacy.*
import com.unciv.view.CivView
import com.unciv.view.DiplomacyManagerView
import com.unciv.view.ForeignCivView
import com.unciv.view.ForeignCityView
import com.unciv.view.GameView
import com.unciv.view.PopupAlertView
import com.unciv.logic.map.HexCoord
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.translations.fillPlaceholders
import com.unciv.models.translations.tr
import com.unciv.ui.audio.MusicMood
import com.unciv.ui.audio.MusicTrackChooserFlags
import com.unciv.ui.components.extensions.disable
import com.unciv.ui.components.extensions.pad
import com.unciv.ui.components.extensions.toLabel
import com.unciv.ui.components.extensions.toTextButton
import com.unciv.ui.components.input.KeyCharAndCode
import com.unciv.ui.components.input.KeyboardBinding
import com.unciv.ui.components.input.keyShortcuts
import com.unciv.ui.components.input.onActivation
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.popups.Popup
import com.unciv.ui.screens.diplomacyscreen.LeaderIntroTable
import com.unciv.ui.screens.victoryscreen.VictoryScreen
import yairm210.purity.annotations.Readonly
import java.util.EnumSet
import kotlin.text.ifEmpty

/**
 * [Popup] communicating events other than trade offers to the player.
 * (e.g. First Contact, Wonder built, Tech researched,...)
 *
 * **Opens itself at the end of instantiation!**
 *
 * (In rare cases, it chooses not to: Mods making a RecapturedCivilian not find the unit as it was illegal and removed after the actual capture)
 *
 * Called in [WorldScreen].update, which pulls them from [CivView.getPopupAlerts].
 *
 * @param worldScreen The parent screen
 * @param popupAlertView The [PopupAlertView] entry to present
 *
 * @see AlertType
 *
 * Attention developers: This is a Popup with `Scrollability.WithoutButtons`, and that means the
 * content area has two parts - one scrolls and the bottom not. Use Popup's normal `add` for stuff that
 * should go to the upper scrolling part and all typical closing buttons should *only* use Popup's
 * add*Button methods - for a good exception see `addCityConquered`.
 * That also means colspan is independent for top and bottom, and you need no row() between them.
 */
class AlertPopup(
    private val worldScreen: WorldScreen,
    private val popupAlertView: PopupAlertView
): Popup(worldScreen) {

    companion object {
        private const val SEPARATOR_LINE_TO_TEXT_PADDING = 25f
        private val LIGHTER_RED_COLOR = Color(1f, 1/3f, 1/3f, 1f)
        private val LIGHTER_GREEN_COLOR = Color(1/3f, 1f, 1/3f, 1f)
        private val LIGHTER_ORANGE_COLOR = Color(1f, 2/5f, 0f, 1f)
    }

    //region convenience getters
    private val music get() = UncivGame.Current.musicController
    private val gameView get() = worldScreen.selectedGameView
    private val civView get() = worldScreen.selectedGameView.civView
    private val stageWidth get() = worldScreen.stage.width
    private val stageHeight get() = worldScreen.stage.height
    @Readonly private fun getCiv(civName: String): ForeignCivView = gameView.getForeignCivView(civName)!!
    // CityConquered fires BEFORE the city is transferred — it only moves to the player on the
    // player's choice (Annex/Puppet/Raze/Liberate in PopupAlert.getActions). civView.cities() only
    // lists the viewer's own cities, so it would miss the just-conquered city and throw.
    @Readonly private fun getCity(cityId: String): ForeignCityView =
        gameView.getCityViewById(cityId)
            ?: throw NoSuchElementException("No city with id '$cityId' visible to ${civView.civName}")
    //endregion

    /** Set by [addEventContent]: actions the rendered event already shows as buttons in its content */
    private var eventChoiceTexts = emptySet<String>()

    init {
        var shouldOpen = true

        // This makes the buttons fill up available width. See comments in #9559.
        bottomTable.defaults().growX()

        // Add content (text, images, music) based on alert type
        when (popupAlertView.type) {
            // Cities
            AlertType.CityConquered -> addCityConqueredContent()
            AlertType.CityTraded -> addCityTradedContent()
            AlertType.DiplomaticMarriage -> addDiplomaticMarriageContent()
            // Demands and diplomacy
            AlertType.FirstContact -> addFirstContactContent()
            AlertType.WarDeclaration -> shouldOpen = addWarDeclarationContent()
            AlertType.BorderConflict -> shouldOpen = addBorderConflictContent()
            AlertType.TilesStolen -> shouldOpen = addTilesStolenContent()
            AlertType.Denounced -> shouldOpen = addDenouncementContent()

            // demands
            AlertType.DemandToStopSettlingCitiesNear -> shouldOpen = addDemandContent(Demand.DoNotSettleNearUs)
            AlertType.CitySettledNearOtherCivDespiteOurPromise -> shouldOpen = addDemandViolationNoticedContent(Demand.DoNotSettleNearUs)
            AlertType.DemandToStopSpreadingReligion -> shouldOpen = addDemandContent(Demand.DoNotSpreadReligion)
            AlertType.ReligionSpreadDespiteOurPromise -> shouldOpen = addDemandViolationNoticedContent(Demand.DoNotSpreadReligion)
            AlertType.DemandToStopSpyingOnUs -> shouldOpen = addDemandContent(Demand.DontSpyOnUs)
            AlertType.SpyingOnUsDespiteOurPromise -> shouldOpen = addDemandViolationNoticedContent(Demand.DontSpyOnUs)
            AlertType.DemandToNotAttackUs -> shouldOpen = addDemandContent(Demand.DoNotAttackUs)
            AlertType.AttackedUsDespitePromise -> shouldOpen = addDemandViolationNoticedContent(Demand.DoNotAttackUs)
            AlertType.AcceptingDemand -> shouldOpen = addAcceptingDemandContent()
            AlertType.RejectingDemand -> shouldOpen = addRejectingDemandContent()

            AlertType.DeclarationOfFriendship -> shouldOpen = addDeclarationOfFriendshipContent()
            AlertType.BulliedProtectedMinor, AlertType.AttackedProtectedMinor, AlertType.AttackedAllyMinor ->
                shouldOpen = addBulliedOrAttackedProtectedOrAlliedMinorContent()
            AlertType.Defeated -> addDefeatedContent()
            // We did stuff
            AlertType.WonderBuilt -> addWonderBuiltContent()
            AlertType.TechResearched -> addTechResearchedContent()
            AlertType.GoldenAge -> addGoldenAgeContent()
            AlertType.StartIntro -> addStartIntroContent()
            AlertType.RecapturedCivilian -> shouldOpen = addRecapturedCivilianContent()
            AlertType.GameHasBeenWon -> addGameHasBeenWonContent()
            AlertType.Event -> shouldOpen = addEventContent()
        }

        if (shouldOpen) {
            if (popupAlertView.noActionRequired) {
                clickBehindToClose = true
                keyShortcuts.add(KeyCharAndCode.BACK) { close() }
            }
            // Add buttons from getButtonActions() — defaults to getActions, with UI-specific overrides
            val buttonActions = getButtonActions()
            for ((text, action) in buttonActions) {
                addActionButton(text, action)
            }
                
            if (buttonActions.size == 2)
                equalizeLastTwoButtonWidths()
            open()
        } else {
            removeAlert()
        }
    }

    /** Returns the button actions for this alert. Defaults to [CivView.activateAlertAction], with UI-specific overrides. */
    private fun getButtonActions(): Map<String, () -> Unit> {
        val actions = mutableMapOf<String, () -> Unit>()
        // Event choices are rendered as part of the content, not as bottom buttons
        for (actionName in popupAlertView.actionNames - eventChoiceTexts)
            actions[actionName] = { civView.activateAlertAction(popupAlertView.name, actionName) }
        if (popupAlertView.type == AlertType.GameHasBeenWon) {
            // Insert "Victory status" before "Close" so it reads naturally
            actions.remove("Victory status")
            val closeAction = actions.remove(Constants.close)
            actions["Victory status"] = { worldScreen.game.pushScreen { VictoryScreen(worldScreen) } }
            if (closeAction != null) actions[Constants.close] = closeAction
        }
        return actions
    }

    private fun addActionButton(text: String, action: () -> Unit) {
        val button = text.toTextButton()
        button.onActivation {
            action()
            close()
        }
        bottomTable.add(button).row()
    }

    //region AlertType content handlers

    private fun addBorderConflictContent(): Boolean {
        val civInfo = getCiv(popupAlertView.value)
        if (civInfo.isDefeated()) return false
        addLeaderName(civInfo)
        addGoodSizedLabel("Remove your troops in our border immediately!")
        return true
    }

    private fun addTilesStolenContent(): Boolean {
        val civInfo = getCiv(popupAlertView.value)
        if (civInfo.isDefeated()) return false
        addLeaderName(civInfo)
        addGoodSizedLabel("Those lands were not yours to take. This has not gone unnoticed.")
        return true
    }

    private fun addBulliedOrAttackedProtectedOrAlliedMinorContent(): Boolean {
        val involvedCivs = popupAlertView.value.split('@')
        val bullyOrAttacker = getCiv(involvedCivs[0])
        if (bullyOrAttacker.isDefeated()) return false
        val cityState = getCiv(involvedCivs[1])
        addLeaderName(bullyOrAttacker)

        val isAtLeastNeutral = bullyOrAttacker.getDiplomacyManagerWith(civView)!!.isRelationshipLevelGE(RelationshipLevel.Neutral)
        val text = when {
            popupAlertView.type == AlertType.BulliedProtectedMinor && isAtLeastNeutral ->  // Nice message
                "I've been informed that my armies have taken tribute from [${cityState.civName}], a city-state under your protection.\nI assure you, this was quite unintentional, and I hope that this does not serve to drive us apart."
            popupAlertView.type == AlertType.BulliedProtectedMinor ->  // Nasty message
                "We asked [${cityState.civName}] for a tribute recently and they gave in.\nYou promised to protect them from such things, but we both know you cannot back that up."
            isAtLeastNeutral ->  // Nice message
                "It's come to my attention that I may have attacked [${cityState.civName}].\nWhile it was not my goal to be at odds with your empire, this was deemed a necessary course of action."
            else ->  // Nasty message
                "I thought you might like to know that I've launched an invasion of one of your little pet states.\nThe lands of [${cityState.civName}] will make a fine addition to my own."
        }
        addGoodSizedLabel(text).row()
        return true
    }

    private fun addCityConqueredContent() {
        val city = getCity(popupAlertView.value)
        addQuestionAboutTheCity(city.name)

        if (city.getFoundingCiv() != null
                && city.owningCiv() != city.getFoundingCiv() // can't liberate if the city actually belongs to those guys
                && civView != city.getFoundingCiv()) { // or belongs originally to us
            addGoodSizedLabel("Liberating a city returns it to its original owner, giving you a massive relationship boost with them!").row()
            addSeparator()
        }

        if (civView.isOneCityChallenger()) {
            addGoodSizedLabel("Destroying the city instantly razes the city to the ground.").row()
        } else {
            val mayAnnex = !civView.hasUnique(UniqueType.MayNotAnnexCities)
            if (mayAnnex) {
                addGoodSizedLabel("Annexed cities become part of your regular empire.").row()
                addGoodSizedLabel("Their citizens generate 2x the unhappiness, unless you build a courthouse.").row()
            }
            addSeparator()
            addGoodSizedLabel("Puppeted cities do not increase your tech or policy cost.").row()
            addGoodSizedLabel("You have no control over the the production of puppeted cities.").row()
            addGoodSizedLabel("Puppeted cities also generate 25% less Science and Culture.").row()
            if (mayAnnex) addGoodSizedLabel("A puppeted city can be annexed at any time.").row()
            addSeparator()
            if (city.canBeDestroyed(justCaptured = true)) {
                if (mayAnnex) {
                    addGoodSizedLabel("Razing the city annexes it, and starts burning the city to the ground.").row()
                } else {
                    addGoodSizedLabel("Razing the city puppets it, and starts burning the city to the ground.").row()
                }
                addGoodSizedLabel("The population will gradually dwindle until the city is destroyed.").row()
            } else {
                addGoodSizedLabel("Original capitals and holy cities cannot be razed.").row()
            }
        }
    }

    private fun addDemandViolationNoticedContent(demand: Demand): Boolean {
        val otherciv = getCiv(popupAlertView.value)
        if (otherciv.isDefeated()) return false
        addLeaderName(otherciv)
        addGoodSizedLabel(demand.violationNoticedText).row()
        return true
    }

    private fun addCityTradedContent() {
        val city = getCity(popupAlertView.value)
        addQuestionAboutTheCity(city.name)

        if (!civView.isAtWarWith(city.getFoundingCiv()!!)) {
            addGoodSizedLabel("Liberating a city returns it to its original owner, giving you a massive relationship boost with them!").row()
            addSeparator()
        }
    }

    private fun addDeclarationOfFriendshipContent(): Boolean {
        val otherciv = getCiv(popupAlertView.value)
        if (otherciv.isDefeated() || otherciv.getDiplomacyManagerWith(civView)!!.diplomaticStatus == DiplomaticStatus.War) return false
        addLeaderName(otherciv)
        addTopicHeader("DECLARATION OF FRIENDSHIP", LIGHTER_GREEN_COLOR)
        addGoodSizedLabel(
                if (otherciv.getNation().declaringFriendship.isNotEmpty()) otherciv.getNation().declaringFriendship else "My friend, shall we declare our friendship to the world?"
        ).row()
        music.playVoice("${otherciv.getNation().name}.declaringFriendship")
        return true
    }

    private fun addDenouncementContent(): Boolean {
        val denouncer = getCiv(popupAlertView.value)
        if (denouncer.isDefeated())
            return false
        addLeaderName(denouncer)
        addTopicHeader("DENOUNCEMENT", LIGHTER_ORANGE_COLOR)
        // normal message unless we are enemies
        val leaderMessage = if (denouncer.getDiplomacyManagerWith(civView)!!.isRelationshipLevelGE(RelationshipLevel.Competitor)) {
            music.playVoice("${denouncer.getNation().name}.neutralDenouncing")
            denouncer.getNation().neutralDenouncing.ifEmpty { "You have violated our bond of trust. This is intolerable!" }
        } else {
            music.playVoice("${denouncer.getNation().name}.hateDenouncing")
            denouncer.getNation().hateDenouncing.ifEmpty { "You are a scourge upon this earth. I denounce you!" }
        }
        addGoodSizedLabel(leaderMessage).row()
        return true
    }

    private fun addDefeatedContent() {
        val civInfo = getCiv(popupAlertView.value)
        addLeaderName(civInfo)
        addGoodSizedLabel(civInfo.getNation().defeated).row()
        music.chooseTrack(civInfo.civName, MusicMood.Defeat, EnumSet.of(MusicTrackChooserFlags.SuffixMustMatch))
        music.playVoice("${civInfo.civName}.defeated")
    }

    private fun addDemandContent(demand: Demand): Boolean {
        val otherciv = getCiv(popupAlertView.value)
        if (otherciv.isDefeated()) return false
        addLeaderName(otherciv)
        addGoodSizedLabel(demand.demandText).row()
        return true
    }

    private fun addAcceptingDemandContent(): Boolean {
        val otherCiv = getCiv(popupAlertView.value)
        if (otherCiv.isDefeated())
            return false
        addLeaderName(otherCiv)
        addTopicHeader("ACCEPTING DEMAND", Color.YELLOW)
        val leaderMessage = otherCiv.getNation().acceptingDemand.ifEmpty {
            "We will comply, but our consent is given grudgingly."
        }
        addGoodSizedLabel(leaderMessage).row()
        music.playVoice("${otherCiv.civName}.acceptingDemand")
        return true
    }

    private fun addRejectingDemandContent(): Boolean {
        val otherCiv = getCiv(popupAlertView.value)
        if (otherCiv.isDefeated())
            return false
        addLeaderName(otherCiv)
        addTopicHeader("REJECTING DEMAND", LIGHTER_ORANGE_COLOR)
        val theirDiplomacy = otherCiv.getDiplomacyManagerWith(civView)!!
        val leaderMessage = if (theirDiplomacy.isRelationshipLevelGE(RelationshipLevel.Competitor)) {
            music.playVoice("${otherCiv.getNation().name}.neutralRejectingDemand")
            otherCiv.getNation().neutralRejectingDemand.ifEmpty {
                "Your demands are in poor taste. We shall decide this matter on our own."
            }
        } else {
            music.playVoice("${otherCiv.getNation().name}.hateRejectingDemand")
            otherCiv.getNation().hateRejectingDemand.ifEmpty {
                "Did you really expect us to bend to such brazen demands?"
            }
        }
        addGoodSizedLabel(leaderMessage).row()
        return true
    }

    private fun addDiplomaticMarriageContent() {
        val city = getCity(popupAlertView.value)
        addGoodSizedLabel(city.name.tr() + ": " + "What would you like to do with the city?".tr(), Constants.headingFontSize)
            .padBottom(20f).row()

        if (civView.isOneCityChallenger()) {
            addGoodSizedLabel("Destroying the city instantly razes the city to the ground.").row()
        } else {
            val mayAnnex = !civView.hasUnique(UniqueType.MayNotAnnexCities)
            if (mayAnnex) {
                addGoodSizedLabel("Annexed cities become part of your regular empire.").row()
                addGoodSizedLabel("Their citizens generate 2x the unhappiness, unless you build a courthouse.").row()
            } else {
                addGoodSizedLabel("Your civilization may not annex this city.").row()
            }
            addSeparator()
            addGoodSizedLabel("Puppeted cities do not increase your tech or policy cost.").row()
            addGoodSizedLabel("You have no control over the the production of puppeted cities.").row()
            addGoodSizedLabel("Puppeted cities also generate 25% less Science and Culture.").row()
            if (mayAnnex) addGoodSizedLabel("A puppeted city can be annexed at any time.").row()
        }
    }

    private fun addFirstContactContent() {
        val civInfo = getCiv(popupAlertView.value)
        val nation = civInfo.getNation()
        addLeaderName(civInfo)
        music.chooseTrack(civInfo.civName, MusicMood.themeOrPeace, MusicTrackChooserFlags.setSpecific)
        music.playVoice("${civInfo.civName}.introduction")
        if (civInfo.isCityState) {
            addGoodSizedLabel("We have encountered the City-State of [${nation.name}]!").row()
        } else {
            addGoodSizedLabel(nation.introduction).row()
        }
    }

    private fun addGameHasBeenWonContent() {
        val victoryData = gameView.getVictoryData()!!
        addGoodSizedLabel("[${victoryData.winningCivObject.civName}] has won a [${victoryData.victoryType}] Victory!").row()
    }

    private fun addGoldenAgeContent() {
        addGoodSizedLabel("GOLDEN AGE")
        addSeparator().padBottom(SEPARATOR_LINE_TO_TEXT_PADDING)
        addGoodSizedLabel("Your citizens have been happy with your rule for so long that the empire enters a Golden Age!").row()
        music.chooseTrack(civView.civName, MusicMood.Golden, MusicTrackChooserFlags.setSpecific)
    }

    /** @return false to skip opening this Popup, as we're running in the initialization phase before the Popup is open */
    private fun addRecapturedCivilianContent(): Boolean {
        val position = HexCoord.fromString(popupAlertView.value)
        val tileView = gameView.tileMapView.getTile(position) ?: return false
        val capturedUnit = tileView.civilianUnit  // This has got to be it
            ?: return false // the unit disappeared somehow? maybe a modded action?
        val originalOwner = capturedUnit.getOriginalOwningCiv() ?: return false
        if (originalOwner.isDefeated()) return false

        addGoodSizedLabel("Return [${capturedUnit.name}] to [${originalOwner.civName}]?")
        addSeparator().padBottom(SEPARATOR_LINE_TO_TEXT_PADDING)
        addGoodSizedLabel("The [${capturedUnit.name}] we liberated originally belonged to [${originalOwner.civName}]. They will be grateful if we return it to them.").row()

        bottomTable.defaults().pad(0f, 30f) // Small buttons, plenty of pad so we don't fat-finger it

        return true
    }

    private fun addStartIntroContent() {
        addLeaderName(civView)
        addGoodSizedLabel(civView.getNation().startIntroPart1).row()
        addGoodSizedLabel(civView.getNation().startIntroPart2).row()

        // Since there's introduction text, play the startIntroPart1 voice hook with the nation's theme.
        val music = UncivGame.Current.musicController
        music.chooseTrack(civView.getNation().name, MusicMood.themeOrPeace, MusicTrackChooserFlags.setSpecific)
        music.playVoice("${civView.getNation().name}.startIntroPart1")
    }

    private fun addTechResearchedContent() {
        val tech = civView.ruleset.technologies[popupAlertView.value]!!
        addGoodSizedLabel(tech.name)
        addSeparator().padBottom(SEPARATOR_LINE_TO_TEXT_PADDING)
        val centerTable = Table()
        centerTable.add(tech.quote.toLabel().apply { wrap = true }).width(stageWidth / 3)
        centerTable.add(ImageGetter.getTechIconPortrait(tech.name, 100f)).pad(20f)
        val descriptionScroll = ScrollPane(tech.getDescription(civView.getCiv()).toLabel().apply { wrap = true })
        centerTable.add(descriptionScroll).width(stageWidth / 3).maxHeight(stageHeight / 2)
        add(centerTable).row()
        music.chooseTrack(tech.name, MusicMood.Researched, MusicTrackChooserFlags.setSpecific)
    }

    private fun addWarDeclarationContent(): Boolean {
        val civInfo = getCiv(popupAlertView.value)
        // technically they already declared war, but if they're dead it'll be strange that they talk to us
        if (civInfo.isDefeated()) return false
        addLeaderName(civInfo)
        addTopicHeader("DECLARATION OF WAR", LIGHTER_RED_COLOR)
        val leaderMessage = civInfo.getNation().declaringWar
        if (leaderMessage.isNotEmpty())
            addGoodSizedLabel(leaderMessage).row()
        music.chooseTrack(civInfo.civName, MusicMood.War, MusicTrackChooserFlags.setSpecific)
        music.playVoice("${civInfo.civName}.declaringWar")
        return true
    }

    private fun addWonderBuiltContent() {
        val wonder = civView.ruleset.buildings[popupAlertView.value]!!
        addGoodSizedLabel(wonder.name)
        addSeparator().padBottom(10f)
        if(ImageGetter.wonderImageExists(wonder.name)) {    // Wonder Graphic exists
            if(stageHeight * 3 > stageWidth * 4) {    // Portrait
                add(ImageGetter.getWonderImage(wonder.name))
                    .width(stageWidth / 1.5f)
                    .height(stageWidth / 3)
                    .row()
            }
            else {  // Landscape (or squareish)
                add(ImageGetter.getWonderImage(wonder.name))
                    .width(stageWidth / 2.5f)
                    .height(stageWidth / 5)
                    .row()
            }
        } else {    // Fallback
            add(ImageGetter.getConstructionPortrait(wonder.name, 100f)).pad(20f).row()
        }

        val centerTable = Table()
        val centerTableColumnWidth = stageWidth / if (wonder.quote.isEmpty()) 2 else 3
        if (wonder.quote.isNotEmpty()) {
            centerTable.add(wonder.quote.toLabel().apply { wrap = true })
                .width(centerTableColumnWidth)
                .pad(10f)
        }
        centerTable.add(wonder.getShortDescription().toLabel().apply { wrap = true })
            .width(centerTableColumnWidth)
            .pad(10f)
        add(centerTable).row()
        music.chooseTrack(wonder.name, MusicMood.Wonder, MusicTrackChooserFlags.setSpecific)
    }

    /** Returns if event was triggered correctly */
    private fun addEventContent(): Boolean {
        // The event string is in the format "eventName" + (Constants.stringSplitCharacter + "unitId=1234")?
        // We explicitly specify that this is a unitId, to enable us to add other context info in the future - for example city id
        val eventName = AlertType.parseEventValue(popupAlertView.value).first
        val event = civView.ruleset.events[eventName] ?: return false
        // The choice buttons are part of the rendered content; activating one resolves the alert through the view API
        val render = RenderEvent(event, popupAlertView.actionNames, civView, stageWidth * 0.5f, worldScreen::openCivilopedia, popupAlertView.name) { close() }
        eventChoiceTexts = render.renderedChoiceTexts
        add(render).pad(0f).row()
        getScrollPane()?.fadeScrollBars = false
        return true
    }

    //endregion
    //region Helpers

    private fun addLeaderName(civInfo: ForeignCivView) {
        add(LeaderIntroTable(civInfo.getCiv()))
        addSeparator().padBottom(SEPARATOR_LINE_TO_TEXT_PADDING)
    }

    private fun addQuestionAboutTheCity(cityName: String) {
        addGoodSizedLabel("What would you like to do with the city of [$cityName]?",
            Constants.headingFontSize, hideIcons = true).padBottom(20f).row()
    }

    private fun addTopicHeader(text: String, color: Color) {
        addGoodSizedLabel(text, color=color, size=Constants.smallerHeadingFontSize)
            .padBottom(20f).row()
    }

    //endregion

    /** Removes the underlying raw alert matching this view's type name from the civ's alert list. */
    private fun removeAlert() {
        // Event alerts are not dismissable; their fallback action (Close) clears them
        // This is only or events that have NO action, otherwise the action itself clears
        if (popupAlertView.type == AlertType.Event) civView.activateAlertAction(popupAlertView.name, Constants.close)
        else civView.dismissAlert(popupAlertView.name)
    }

    override fun close() {
        removeAlert()
        worldScreen.shouldUpdate = true
        super.close()
    }
}
