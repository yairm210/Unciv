package com.unciv.view

import com.unciv.logic.GameInfo
import com.unciv.logic.VictoryData
import com.unciv.logic.city.City
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomacyManager
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.MapVisualization
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.logic.map.tile.Tile
import com.unciv.models.Spy
import yairm210.purity.annotations.Cache
import yairm210.purity.annotations.Readonly
import java.util.concurrent.ConcurrentHashMap

/** View of a [GameInfo] from the perspective of [viewer]. */
class GameView(gameInfo: GameInfo, override val viewer: Civilization, spectatorMode: Boolean = false) : View<GameInfo>(gameInfo, viewer, spectatorMode) {
    val civView: CivView = CivView(viewer, viewer, spectatorMode, this)
    val tileMapView: TileMapView = TileMapView(gameInfo.tileMap, viewer, spectatorMode, this)
    private val mapVisualization = MapVisualization(gameInfo, viewer)
    @Cache private val foreignCivViews = ConcurrentHashMap<Civilization, ForeignCivView>()

    // Navigation
    @Readonly fun getCivView(civ: Civilization): CivView = CivView(civ, viewer, spectatorMode, this)
    @Readonly fun getCityView(city: City): CityView = CityView(city, viewer, spectatorMode, this)
    @Readonly fun getForeignCityView(city: City): ForeignCityView = ForeignCityView(city, viewer, spectatorMode, this)
    @Readonly fun getForeignMapUnitView(unit: MapUnit): ForeignMapUnitView = ForeignMapUnitView(unit, viewer, spectatorMode, this)
    @Readonly fun getMapUnitView(unit: MapUnit): MapUnitView = MapUnitView(unit, viewer, spectatorMode, this)
    @Readonly fun getForeignCivView(civ: Civilization): ForeignCivView =
        foreignCivViews.getOrPut(civ) { ForeignCivView(civ, viewer, spectatorMode, this) }
    @Readonly fun getForeignCivView(civID: String): ForeignCivView? =
        wrapped.getCivilizationOrNull(civID)?.let { getForeignCivView(it) }
    /** Look up a city by id across all civs. Used by [AlertPopup] where the city may not belong to
     *  [viewer] yet (e.g. [AlertType.CityConquered] only transfers the city on the player's choice). */
    @Readonly fun getCityViewById(cityId: String): ForeignCityView? =
        wrapped.civilizations.asSequence().flatMap { it.cities.asSequence() }
            .firstOrNull { it.id == cityId }?.let { getForeignCityView(it) }
    @Readonly fun getDiplomacyManagerView(diplomacyManager: DiplomacyManager): DiplomacyManagerView = DiplomacyManagerView(diplomacyManager, viewer, spectatorMode, this)
    @Readonly fun getSpyView(spy: Spy): SpyView = SpyView(spy, viewer, spectatorMode, this)

    // Data retrieval
    @Readonly fun getTurn(): Int = wrapped.turns
    @Readonly fun getVictoryData(): VictoryData? = wrapped.victoryData
    @Readonly fun getTile(tile: Tile): TileView = tileMapView.getTile(tile)
    /** Resolves the same tile from this game's viewing perspective, e.g. after a spectator toggles fog of war. */
    @Readonly fun getTile(tileView: TileView): TileView = tileMapView.getTile(tileView.unwrap())

    /** Units whose past movements may be displayed from this view's perspective. */
    @Readonly fun getUnitsWithVisibleMovementHistory(): Sequence<ForeignMapUnitView> =
        wrapped.civilizations.asSequence()
            .flatMap { it.units.getCivUnits() }
            .filter(mapVisualization::isUnitPastVisible)
            .map { getForeignMapUnitView(it) }

    /** Visible attacks, including records retained after the attacking unit has disappeared. */
    @Readonly fun getVisibleAttacks(): Sequence<Pair<HexCoord, HexCoord>> {
        val unitAttacks = wrapped.civilizations.asSequence().flatMap { civ ->
            civ.units.getCivUnits().flatMap { unit ->
                unit.attacksSinceTurnStart.asSequence()
                    .filter { mapVisualization.isAttackVisible(civ, unit.getTile().position, it) }
                    .map { unit.getTile().position to it }
            }
        }
        val civilizationAttacks = wrapped.civilizations.asSequence().flatMap { civ ->
            civ.attacksSinceTurnStart.asSequence()
                .filter { mapVisualization.isAttackVisible(civ, it.source, it.target) }
                .map { it.source to it.target }
        }
        return unitAttacks + civilizationAttacks
    }
}
