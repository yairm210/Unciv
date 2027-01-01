package com.unciv.view

import com.unciv.Constants
import com.unciv.logic.city.City
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.PopupAlert
import com.unciv.logic.civilization.managers.ReligionState
import com.unciv.logic.civilization.managers.VictoryManager
import com.unciv.logic.map.tile.ImprovementBuildingProblem
import com.unciv.logic.map.tile.RoadStatus
import com.unciv.models.Counter
import com.unciv.models.Religion
import com.unciv.models.ruleset.BeliefType
import com.unciv.models.ruleset.Victory
import com.unciv.models.ruleset.nation.PersonalityValue
import com.unciv.models.ruleset.tech.Technology
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.models.ruleset.tile.TileResource
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.stats.Stat
import com.unciv.models.stats.StatMap
import yairm210.purity.annotations.Readonly

/** View of a [Civilization] from the perspective of [viewer] via [gameView]. */
class CivView(civ: Civilization,
              viewer: Civilization,
              spectatorMode: Boolean = false,
              gameView: GameView) : ForeignCivView(civ, viewer, spectatorMode, gameView) {

    // Navigation
    @Readonly override fun cities(): List<CityView> = civ.cities.map { gameView.getCityView(it) }
    @Readonly fun getTradeView(otherCiv: ForeignCivView): TradeView = TradeView(civ, otherCiv.unwrap(), gameView)

    // Data retrieval
    @Readonly fun hasStatToBuy(stat: Stat, price: Int): Boolean = civ.hasStatToBuy(stat, price)

    @Readonly fun canSeeTile(tileView: TileView): Boolean = tileView.unwrap().isVisible(civ)
    @Readonly fun canSeeResource(resource: TileResource?): Boolean = civ.canSeeResource(resource)
    @Readonly fun canBuildImprovementOn(improvement: TileImprovement, tileView: TileView): Boolean =
        tileView.unwrap().improvementFunctions.canBuildImprovement(improvement, civ.state)
    @Readonly fun getImprovementBuildingProblems(improvement: TileImprovement, tileView: TileView): Sequence<ImprovementBuildingProblem> =
        tileView.unwrap().improvementFunctions.getImprovementBuildingProblems(improvement, civ.state)
    // TODO Compare with getCivResourcesByName for overlap/conflict
    @Readonly fun getResourceAmount(resourceName: String): Int = civ.getResourceAmount(resourceName)
    @Readonly fun technologyByName(name: String?): Technology? = civ.gameInfo.ruleset.technologies[name]

    @Readonly fun hasUnique(type: UniqueType): Boolean = civ.hasUnique(type)
    @Readonly fun isReligionEnabled(): Boolean = civ.gameInfo.isReligionEnabled()
    @Readonly fun getGreatPersonPoints(name: String): Int = civ.greatPeople.greatPersonPointsCounter[name]
    @Readonly fun getPointsRequiredForGreatPerson(name: String): Int = civ.greatPeople.getPointsRequiredForGreatPerson(name)
    @Readonly fun getGreatPersonPointsCounter(): Counter<String> = civ.greatPeople.greatPersonPointsCounter
    @Readonly fun getGreatPersonPointsForNextTurn(): Counter<String> = civ.greatPeople.getGreatPersonPointsForNextTurn()
    @Readonly fun getGreatGeneralPointsCounter(): Counter<String> = civ.greatPeople.greatGeneralPointsCounter
    @Readonly fun getPointsForNextGreatGeneralCounter(): Counter<String> = civ.greatPeople.pointsForNextGreatGeneralCounter
    @Readonly fun isCivConstructionDisabled(name: String): Boolean = name in civ.disabledCityConstructions

    @Readonly fun getCivResourcesByName(): HashMap<String, Int> = civ.getCivResourcesByName()
    @Readonly fun isSpectator(): Boolean = civ.isSpectator
    @Readonly fun isOneCityChallenger(): Boolean = civ.isOneCityChallenger()
    /** `true` when this civ is a human player defeated in a singleplayer game - the map is fully revealed for them to watch the game play out. */
    @Readonly fun isMapRevealed(): Boolean = !civ.gameInfo.gameParameters.isOnlineMultiplayer && civ.isCurrentPlayer() && civ.isDefeated()
    @Readonly fun hasExplored(tileView: TileView): Boolean = civ.hasExplored(tileView.unwrap())
    @Readonly fun isCurrentPlayer(): Boolean = civ.isCurrentPlayer()
    @Readonly fun isHuman(): Boolean = civ.isHuman()
    /** The best road type our researched techs allow us to build */
    @Readonly fun getBestRoadAvailable(): RoadStatus = civ.tech.getBestRoadAvailable()
    @Readonly fun getKnownCivs(): List<ForeignCivView> = civ.getKnownCivs().map { gameView.getForeignCivView(it) }.toList()
    @Readonly fun getPersonalityValue(value: PersonalityValue): Float = civ.getPersonality()[value]
    @Readonly fun getHappiness(): Int = civ.getHappiness()

    // Tech
    @Readonly fun isResearched(techName: String): Boolean = civ.tech.isResearched(techName)
    @Readonly fun currentTechnologyName(): String? = civ.tech.currentTechnologyName()
    @Readonly fun turnsToTech(techName: String): String = civ.tech.turnsToTech(techName)
    @Readonly fun canResearchTech(): Boolean = civ.tech.canResearchTech()
    @Readonly fun hasResearchedAnyTech(): Boolean = civ.tech.researchedTechnologies.isNotEmpty()
    @Readonly fun shouldOpenTechPicker(): Boolean = civ.shouldOpenTechPicker()

    // Policies
    @Readonly fun hasAdoptedPolicies(): Boolean = civ.policies.adoptedPolicies.isNotEmpty()
    @Readonly fun canAdoptPolicy(): Boolean = civ.policies.canAdoptPolicy()
    @Readonly fun shouldShowPolicyPicker(): Boolean = civ.policies.shouldShowPolicyPicker()

    // Espionage
    @Readonly fun shouldShowMoveSpies(): Boolean = civ.espionageManager.shouldShowMoveSpies()

    // Religion
    @Readonly fun mayFoundReligion(): Boolean = civ.religionManager.mayFoundReligionAtAll()
    @Readonly fun mayEnhanceReligion(): Boolean = civ.religionManager.mayEnhanceReligionAtAll()
    @Readonly fun canFoundPantheon(): Boolean = civ.religionManager.religionState != ReligionState.Pantheon && civ.religionManager.canFoundOrExpandPantheon()
    @Readonly fun canExpandPantheon(): Boolean = civ.religionManager.religionState == ReligionState.Pantheon && civ.religionManager.canFoundOrExpandPantheon()
    @Readonly fun isFoundingReligion(): Boolean = civ.religionManager.religionState == ReligionState.FoundingReligion
    @Readonly fun isEnhancingReligion(): Boolean = civ.religionManager.religionState == ReligionState.EnhancingReligion
    @Readonly fun hasFreeBeliefs(): Boolean = civ.religionManager.hasFreeBeliefs()
    @Readonly fun getReligion(): Religion? = civ.religionManager.religion
    /** The holy city of our religion, which may belong to another civ */
    @Readonly fun getHolyCity(): ForeignCityView? = civ.religionManager.getHolyCity()?.let { gameView.getForeignCityView(it) }
    @Readonly fun getBeliefsToChooseAtFounding(): Counter<BeliefType> = civ.religionManager.getBeliefsToChooseAtFounding()
    @Readonly fun getBeliefsToChooseAtEnhancing(): Counter<BeliefType> = civ.religionManager.getBeliefsToChooseAtEnhancing()
    @Readonly fun freeBeliefsAsEnums(): Counter<BeliefType> = civ.religionManager.freeBeliefsAsEnums()

    // Victory
    /** The victories this civilization can achieve - see [VictoryManager.getAvailableVictories] */
    @Readonly fun getAvailableVictories(): List<Victory> = civ.victoryManager.getAvailableVictories()
    /** [getAvailableVictories] minus the ones the ruleset hides from the victory screen */
    @Readonly fun getVictoriesShownInVictoryScreen(): List<Victory> = civ.victoryManager.getVictoriesShownInVictoryScreen()
    @Readonly fun mayVoteForDiplomaticVictory(): Boolean = civ.mayVoteForDiplomaticVictory()

    // Alerts
    /** Returns all current popup alerts as [PopupAlertView]s. */
    @Readonly fun getPopupAlerts(): List<PopupAlertView> = civ.popupAlerts.map { PopupAlertView(it, civ) }
    /** Returns a [PopupAlertView] for the first popup alert whose type name matches [alertName], or `null` if none exists. */
    @Readonly fun getPopupAlert(alertName: String): PopupAlertView? =
        civ.popupAlerts.firstOrNull { it.type.name == alertName }?.let { PopupAlertView(it, civ) }
    /** Activates the action named [actionName] on the first popup alert whose type name matches [alertName], then removes the alert.
     * @return `true` if the alert was found and the action activated, `false` otherwise. */
    fun activateAlertAction(alertName: String, actionName: String): Boolean {
        val alert = civ.popupAlerts.firstOrNull { it.type.name == alertName } ?: return false
        val action = alert.type.getActions(alert, civ)[actionName] ?: return false
        action()
        civ.popupAlerts.remove(alert)
        return true
    }
    /** Removes the first popup alert whose type name matches [alertName] without activating any action.
     * Only allowed for alerts where [AlertType.noActionRequired] is `true`, or that offer no action at all (e.g. an [AlertType.Event]
     * whose choices are no longer available) - there is nothing else to resolve them with.
     * @return `true` if the alert was found and removed, `false` otherwise. */
    fun dismissAlert(alertName: String): Boolean {
        val alert = civ.popupAlerts.firstOrNull { it.type.name == alertName } ?: return false
        if (!alert.type.noActionRequired && alert.type.getActions(alert, civ).isNotEmpty()) return false
        civ.popupAlerts.remove(alert)
        return true
    }

    // Units
    @Readonly fun hasMovedAutomatedUnitsThisTurn(): Boolean = civ.hasMovedAutomatedUnits
    /** [civ]'s own units, wrapped for the viewer's own use (e.g. movement-plan arrows). */
    @Readonly fun getUnits(): List<MapUnitView> = civ.units.getCivUnits().map { gameView.getMapUnitView(it) }.toList()

    @Readonly fun getStatMapForNextTurn(): StatMap = civ.stats.getStatMapForNextTurn()
    @Readonly fun getHappinessBreakdown(): HashMap<String, Float> = civ.stats.getHappinessBreakdown()
    @Readonly fun getMatchingUniques(uniqueType: UniqueType): Sequence<Unique> = civ.getMatchingUniques(uniqueType)
    @Readonly fun getGoldPercentConvertedToScience(): Float = civ.tech.goldPercentConvertedToScience
    @Readonly fun calculateScoreBreakdown(): HashMap<String, Double> = civ.calculateScoreBreakdown()

    // Actions
    fun tryDisableCivConstruction(name: String): Boolean {
        civ.cities.forEach { it.disabledConstructions.add(name) }
        civ.disabledCityConstructions.add(name)
        return true
    }
    fun tryEnableCivConstruction(name: String): Boolean {
        civ.cities.forEach { it.disabledConstructions.remove(name) }
        civ.disabledCityConstructions.remove(name)
        return true
    }
    fun trySetGoldPercentConvertedToScience(value: Float): Boolean {
        civ.tech.goldPercentConvertedToScience = value
        return true
    }
    fun tryUpdateAllCityStats(): Boolean {
        civ.cities.forEach { it.cityStats.update() }
        return true
    }
    fun tryDismissPolicyPicker(): Boolean { civ.policies.shouldOpenPolicyPicker = false; return true }
    fun tryDismissMoveSpies(): Boolean { civ.espionageManager.dismissedShouldMoveSpies = true; return true }
    fun tryMarkMovedAutomatedUnits(): Boolean { civ.hasMovedAutomatedUnits = true; return true }
    fun tryAutomateAllUnits(): Boolean { civ.units.getCivUnits().forEach { it.doAction() }; return true }
}

// Helpers built on top of the view API, rather than being part of it
// This is so we can separate the minimal API, from the helpful API.

@Readonly fun CivView.hasResource(resource: TileResource): Boolean = getResourceAmount(resource.name) > 0
@Readonly fun CivView.idleUnitsCount(due: Boolean): Int = getUnits().count { it.isIdle() && it.due == due }
@Readonly fun CivView.dueUnitsCount(): Int = getUnits().count { it.due && it.isIdle() }

/** `true` if we are at war with any known, non-defeated civ */
@Readonly fun CivView.isAtWar(): Boolean = getKnownCivs().any { !it.isDefeated() && isAtWarWith(it) }

/** Our capital city, or `null` if we have none */
@Readonly fun CivView.getCapital(): CityView? = cities().firstOrNull { it.isCapital() }

/** `true` if the holy city of our religion has been blocked by another religion's inquisitor, see [ForeignCityView.isBlockedHolyCity] */
@Readonly fun CivView.isHolyCityBlocked(): Boolean {
    val religionName = getReligion()?.name ?: return false
    return cities().any { it.isBlockedHolyCity() && it.getReligionThisIsTheHolyCityOf() == religionName }
}
