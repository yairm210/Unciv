package com.unciv.view

import com.unciv.logic.battle.CityCombatant
import com.unciv.logic.battle.TargetHelper
import com.unciv.logic.city.City
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomacyManager
import com.unciv.logic.map.HexCoord
import com.unciv.models.ImmutableColor
import com.unciv.models.Religion
import com.unciv.ui.screens.civilopediascreen.FormattedLine
import com.unciv.utils.DebugUtils
import yairm210.purity.annotations.Readonly

/** Should contain information that should be knowable to us about foreign cities. Superclass of [CityView]. */
open class ForeignCityView(protected open val city: City,
                           viewer: Civilization,
                           spectatorMode: Boolean = false,
                           gameView: GameView) : OwnedView<City>(city, viewer, spectatorMode, gameView) {
    @Readonly internal override fun owner(): Civilization = city.civ

    val name: String get() = city.name
    val id: String get() = city.id

    // TEMP - should be removed once migration ends
    @JvmName("getCityDeprecated") @Readonly fun getCity(): City = city

    /** The owning civ's [CivView], as visible from [viewer]'s perspective. For the viewing player's full CivView, use [CityView.viewingCiv]. */
    val owningCivView: CivView get() = gameView.getCivView(city.civ)

    // Navigation
    @Deprecated("Scheduled for removal")
    @Readonly fun getViewingCiv(): Civilization = viewer
    /** The owning civ of this city, as visible from [viewer]'s perspective. For the viewing player's full CivView, use [CityView.viewingCiv]. */
    @Readonly open fun owningCiv(): ForeignCivView = gameView.getForeignCivView(city.civ)
    /** The civ that originally founded this city, or `null` if it has none (e.g. diplomatic-marriage cities), as visible from [viewer]'s perspective. */
    @Readonly fun getFoundingCiv(): ForeignCivView? = city.foundingCivObject?.let { gameView.getForeignCivView(it) }
    /** Get from a foreign view to an inner view */
    @Readonly fun tryGetCityView(): CityView? {
        val canSeeCityData = viewer.isSpectator // not posing, actual spectator
                || city.civ == viewer
                || spyIsSetUpAtCity(viewer)
                || DebugUtils.VISIBLE_MAP
        if (!canSeeCityData) return null
        return gameView.getCityView(city)
    }

    // Data retrieval
    @Readonly fun getHealth(): Int = city.health
    @Readonly fun getMaxHealth(): Int = city.getMaxHealth()
    @Readonly fun getDefendingStrength(): Int = CityCombatant(city).getDefendingStrength()
    @Readonly fun getAttackingStrength(): Int = CityCombatant(city).getAttackingStrength()
    @Readonly fun getBombardableTiles(): List<TileView> =
        TargetHelper.getBombardableTiles(city).map { gameView.tileMapView.getTile(it) }.toList()
    @Readonly fun getCenterTile(): TileView {
        val tile = city.getCenterTile()
        return gameView.tileMapView.getTile(tile)
    }
    @Readonly fun getTiles(): Sequence<TileView> = city.getTiles().map { gameView.tileMapView.getTile(it) }
    @Readonly fun canBombard(): Boolean = city.canBombard()
    @Readonly fun getBombardRange(): Int = city.getBombardRange()
    /** Cities (of any civ) within [maxDistance] of this city */
    @Readonly fun getNeighboringCities(maxDistance: Int = 12): List<ForeignCityView> =
        city.getNeighboringCities(maxDistance).map { gameView.getForeignCityView(it) }
    @Readonly fun getPopulationCount(): Int = city.population.population
    @Readonly fun isCapital(): Boolean = city.isCapital()
    @Readonly fun canBeDestroyed(justCaptured: Boolean = false): Boolean = city.canBeDestroyed(justCaptured)
    @Readonly fun isPuppet(): Boolean = city.isPuppet
    @Readonly fun isBeingRazed(): Boolean = city.isBeingRazed
    @Readonly fun isInResistance(): Boolean = city.isInResistance()
    @Readonly fun isWeLoveTheKingDayActive(): Boolean = city.isWeLoveTheKingDayActive()
    @Readonly fun isBlockaded(): Boolean = city.isBlockaded()
    @Readonly fun isConnectedToCapital(): Boolean = city.isConnectedToCapital()
    @Readonly fun getProductionMarkup(): FormattedLine = city.cityConstructions.getProductionMarkup(city.getRuleset())

    @Readonly fun getCityStateTypeName(): String = city.civ.cityStateType.name
    @Readonly fun isAtWarWith(civ: Civilization): Boolean = city.civ.isAtWarWith(civ)
    @Readonly fun civKnows(civ: Civilization): Boolean = city.civ.knows(civ)
    @Readonly fun isKnownTo(civ: Civilization): Boolean = civ.knows(city.civ)
    @Readonly fun getDiplomacyManagerWith(civ: Civilization): DiplomacyManager? = city.civ.getDiplomacyManager(civ)
    @Readonly fun isEspionageEnabled(): Boolean = city.civ.gameInfo.isEspionageEnabled()
    @Readonly fun isReligionEnabled(): Boolean = city.civ.gameInfo.isReligionEnabled()
    @Readonly fun spyIsSetUpAtCity(viewer: Civilization): Boolean =
        viewer.espionageManager.getSpyAssignedToCity(city)?.isSetUp() == true

    // Religion
    @Readonly fun getMajorityReligion(): Religion? = city.religion.getMajorityReligion()
    @Readonly fun getNumberOfFollowers(): Map<String, Int> = city.religion.getNumberOfFollowers()
    @Readonly fun getPressuresFromSurroundingCities(): Map<String, Int> = city.religion.getPressuresFromSurroundingCities()
    @Readonly fun getReligionThisIsTheHolyCityOf(): String? = city.religion.religionThisIsTheHolyCityOf
    @Readonly fun isBlockedHolyCity(): Boolean = city.religion.isBlockedHolyCity
    @Readonly fun isHolyCity(): Boolean = city.isHolyCity()
    /** `true` if a unit with [UniqueType.PreventSpreadingReligion] of a religion other than [fromReligion] (any, if `null`) stands next to this city, see [com.unciv.logic.city.managers.CityReligionManager.isProtectedByInquisitor] */
    @Readonly fun isProtectedByInquisitor(fromReligion: String? = null): Boolean = city.religion.isProtectedByInquisitor(fromReligion)
    /** Pressure of the majority religion minus pressure of [otherReligion] */
    @Readonly fun getPressureDeficit(otherReligion: String?): Int = city.religion.getPressureDeficit(otherReligion)
    @Readonly fun getReligion(religionName: String?): Religion? = if (religionName == null) null else city.civ.gameInfo.religions[religionName]

    /** Wraps [city] as a [CityCombatantView] for battle purposes. */
    @Readonly fun asCombatant(): CityCombatantView = CityCombatantView(this, city, viewer, spectatorMode, gameView)
}

// Helpers built on top of the view API, rather than being part of it
val ForeignCityView.location: HexCoord get() = getCenterTile().position()
@Readonly fun ForeignCityView.isCityState(): Boolean = owningCiv().isCityState
@Readonly fun ForeignCityView.getNationOuterColor(): ImmutableColor = owningCiv().getOuterColor()
@Readonly fun ForeignCityView.getCivInnerColor(): ImmutableColor = owningCiv().getInnerColor()
