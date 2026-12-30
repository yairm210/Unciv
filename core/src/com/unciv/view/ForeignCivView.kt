package com.unciv.view

import com.unciv.logic.civilization.Civilization
import com.unciv.models.ImmutableColor
import com.unciv.models.ruleset.nation.CityStateType
import com.unciv.ui.screens.victoryscreen.RankingType
import com.unciv.models.ruleset.nation.Nation
import com.unciv.models.ruleset.tech.Era
import com.unciv.models.ruleset.tile.ResourceSupplyList
import yairm210.purity.annotations.Readonly

/** Should contain information that should be knowable to us about foreign civilizations. Superclass of [CivView]. */
open class ForeignCivView(protected open val civ: Civilization, viewer: Civilization, spectatorMode: Boolean = false, gameView: GameView) : OwnedView<Civilization>(civ, viewer, spectatorMode, gameView) {
    @Readonly internal override fun owner(): Civilization = civ

    val civName: String get() = civ.civName
    val civID: String get() = civ.civID
    val gold: Int get() = civ.gold
    val isCityState: Boolean get() = civ.isCityState
    val ruleset get() = civ.gameInfo.ruleset

    // Navigation
    // TEMP - should be removed once migration ends
    @JvmName("getCivPublic") @Readonly fun getCiv(): Civilization = civ

    // Data retrieval
    @Readonly fun getOuterColor(): ImmutableColor = civ.nation.getOuterColor()
    @Readonly fun getInnerColor(): ImmutableColor = civ.nation.getInnerColor()

    @Readonly fun getStyle(): String = civ.nation.style
    @Readonly fun getStyleOrCivName(): String = civ.nation.getStyleOrCivName()
    @Readonly fun getEra(): Era = civ.getEra()

    @Readonly fun isAtWarWith(other: ForeignCivView): Boolean = civ.isAtWarWith(other.civ)
    @Readonly fun getDiplomacyManagerWith(other: ForeignCivView): DiplomacyManagerView? =
        civ.getDiplomacyManager(other.civ)?.let { gameView.getDiplomacyManagerView(it) }
    @Readonly fun isBarbarian(): Boolean = civ.isBarbarian
    @Readonly fun isMajorCiv(): Boolean = civ.isMajorCiv
    @Readonly fun isDefeated(): Boolean = civ.isDefeated()
    @Readonly open fun cities(): List<ForeignCityView> =
        civ.cities.filter { it.getCenterTile().isExplored(viewer) }.map { gameView.getForeignCityView(it) }
    @Readonly fun getNation(): Nation = civ.nation
    @Readonly fun knows(other: ForeignCivView): Boolean = civ.knows(other.civ)
    @Readonly fun getCivsAtWarWith(): List<ForeignCivView> = civ.getCivsAtWarWith().map { gameView.getForeignCivView(it) }
    @Readonly fun getStatForRanking(category: RankingType): Int = civ.getStatForRanking(category)

    @Readonly fun getGoldPerTurn(): Int = civ.stats.statsForNextTurn.gold.toInt()
    @Readonly fun getPerTurnResourcesWithOriginsForTrade(): ResourceSupplyList = civ.getPerTurnResourcesWithOriginsForTrade()
    @Readonly fun getResearchAgreementCost(other: ForeignCivView): Int = civ.diplomacyFunctions.getResearchAgreementCost(other.civ)

    @Readonly fun getCityStateType(): CityStateType = civ.cityStateType
    @Readonly fun getAllyCiv(): ForeignCivView? = civ.allyCiv?.let { gameView.getForeignCivView(it) }
    /** Returns the influence multiplier from an Investment quest this city-state has assigned to [civView].
     *  TODO: Replace with proper Quest API calls once a QuestView exists. */
    @Readonly fun getInvestmentMultiplier(civView: CivView): Float = civ.questManager.getInvestmentMultiplier(civView.getCiv())
}
