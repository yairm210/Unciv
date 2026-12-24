package com.unciv.models.ruleset

import com.unciv.logic.city.City
import com.unciv.logic.city.CityConstructions
import com.unciv.logic.civilization.Civilization
import com.unciv.models.Counter
import com.unciv.models.ruleset.unique.IHasUniques
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.stats.INamed
import com.unciv.models.stats.Stat
import com.unciv.models.stats.Stat.Companion.statsUsableToBuy
import com.unciv.ui.components.extensions.toPercent
import yairm210.purity.annotations.Pure
import yairm210.purity.annotations.Readonly
import kotlin.math.pow

interface IConstruction : INamed {
    @Readonly fun isBuildable(cityConstructions: CityConstructions): Boolean
    /** @param queue A snapshot of [cityConstructions]' queue taken once by a caller that checks many constructions in a row
     *  (the city screen builds its list on another thread), see [INonPerpetualConstruction.getRejectionReasons] */
    @Readonly fun shouldBeDisplayed(cityConstructions: CityConstructions, queue: List<String> = cityConstructions.constructionQueue): Boolean
    
    /** Gets *per turn* resource requirements - does not include immediate costs for stockpiled resources.
     * Uses [state] to determine which civ or city this is built for*/
    @Readonly fun getResourceRequirementsPerTurn(state: GameContext? = null): Counter<String>
    @Readonly fun requiredResources(state: GameContext = GameContext.EmptyState): Set<String>
    @Readonly fun getStockpiledResourceRequirements(state: GameContext): Counter<String>
}

interface INonPerpetualConstruction : IConstruction, INamed, IHasUniques {
    var cost: Int
    val hurryCostModifier: Int
    // Future development should not increase the role of requiredTech, and should reduce it when possible.
    // https://yairm210.github.io/Unciv/Developers/Translations%2C-mods%2C-and-modding-freedom-in-Open-Source#filters
    var requiredTech: String?

    override fun legacyRequiredTechs(): Sequence<String> = if (requiredTech == null) emptySequence() else sequenceOf(requiredTech!!)

    @Readonly fun getProductionCost(civInfo: Civilization, city: City?): Int
    @Readonly fun getStatBuyCost(city: City, stat: Stat): Int?
    /** @param ownQueue The part of [cityConstructions]' own queue that counts as already existing when checking [UniqueType.MaxNumberBuildable].
     *  The default is all of it: "may another copy be added?". To re-check an entry that is queued already, pass the entries
     *  before it, and to check one about to be bought, pass the queue without it ([CityConstructions.queueWithoutOneOf]) -
     *  otherwise the entry counts against itself.
     *  Take the queue once per task: it can be replaced by another thread at any time. */
    @Readonly fun getRejectionReasons(cityConstructions: CityConstructions, ownQueue: List<String> = cityConstructions.constructionQueue): Sequence<RejectionReason>

    /** [isBuildable] with an explicit [ownQueue], see [getRejectionReasons] */
    @Readonly fun isBuildable(cityConstructions: CityConstructions, ownQueue: List<String>): Boolean =
        getRejectionReasons(cityConstructions, ownQueue).none()

    /** Only checks if it has the unique to be bought with this stat, not whether it is purchasable at all */
    @Readonly fun canBePurchasedWithStat(city: City?, stat: Stat): Boolean {
        return canBePurchasedWithStatReasons(city, stat).purchasable
    }

    /** Only checks if it has the unique to be bought with this stat, not whether it is purchasable at all */
    @Readonly
    fun canBePurchasedWithStatReasons(city: City?, stat: Stat): PurchaseReason {
        val gameContext = city?.state ?: GameContext.EmptyState
        if (stat == Stat.Production || stat == Stat.Happiness) return PurchaseReason.Invalid
        if (hasUnique(UniqueType.CannotBePurchased, gameContext)) return PurchaseReason.Unpurchasable
        // Can be purchased with [Stat] [inCityFilter]
        if (getMatchingUniques(UniqueType.CanBePurchasedWithStat, GameContext.IgnoreConditionals)
            .any {
                it.params[0] == stat.name &&
                    (city == null || (it.conditionalsApply(gameContext) && city.matchesInFilter(it.params[1])))
            }
        ) return PurchaseReason.UniqueAllowed
        // Can be purchased for [amount] [Stat] [inCityFilter]
        if (getMatchingUniques(UniqueType.CanBePurchasedForAmountStat, GameContext.IgnoreConditionals)
            .any {
                it.params[1] == stat.name &&
                    (city == null || (it.conditionalsApply(gameContext) && city.matchesInFilter(it.params[2])))
            }
        ) return PurchaseReason.UniqueAllowed
        if (stat == Stat.Gold && !hasUnique(UniqueType.Unbuildable, gameContext)) return PurchaseReason.Allowed
        return PurchaseReason.NotAllowed
    }

    /** Checks if the construction should be purchasable, not whether it can be bought with a stat at all */
    @Readonly
    fun isPurchasable(cityConstructions: CityConstructions): Boolean {
        // Buying a queued entry takes it out of the queue, so it must not count against itself
        val rejectionReasons = getRejectionReasons(cityConstructions, cityConstructions.queueWithoutOneOf(name))
        return rejectionReasons.all { it.type == RejectionReasonType.Unbuildable }
    }

    @Readonly
    fun canBePurchasedWithAnyStat(city: City): Boolean {
        return statsUsableToBuy.any { canBePurchasedWithStat(city, it) }
    }

    @Readonly
    fun getCivilopediaGoldCost(): Int {
        // Same as getBaseGoldCost, but without game-specific modifiers
        return ((30.0 * cost.toFloat()).pow(0.75) * hurryCostModifier.toPercent() / 10).toInt() * 10
    }

    @Readonly
    fun getBaseGoldCost(civInfo: Civilization, city: City?): Double {
        // https://forums.civfanatics.com/threads/rush-buying-formula.393892/
        return (30.0 * getProductionCost(civInfo, city)).pow(0.75) * hurryCostModifier.toPercent()
    }

    @Readonly
    fun getBaseBuyCost(city: City, stat: Stat): Float? {
        val conditionalState = city.state

        // Can be purchased for [amount] [Stat] [inCityFilter]
        val lowestCostUnique = getMatchingUniques(UniqueType.CanBePurchasedForAmountStat, conditionalState)
            .filter { it.params[1] == stat.name && city.matchesInFilter(it.params[2]) }
            .minByOrNull { it.params[0].toInt() }
        if (lowestCostUnique != null) return lowestCostUnique.params[0].toInt() * city.civ.gameInfo.speed.statCostModifiers[stat]!!

        if (stat == Stat.Gold) return getBaseGoldCost(city.civ, city).toFloat()

        // Can be purchased with [Stat] [inCityFilter]
        if (getMatchingUniques(UniqueType.CanBePurchasedWithStat, conditionalState)
            .any { it.params[0] == stat.name && city.matchesInFilter(it.params[1]) }
        ) return city.civ.getEra().baseUnitBuyCost * city.civ.gameInfo.speed.statCostModifiers[stat]!!
        return null
    }

    @Readonly
    fun getCostForConstructionsIncreasingInPrice(baseCost: Int, increaseCost: Int, previouslyBought: Int): Int {
        return (baseCost + increaseCost / 2f * ( previouslyBought * previouslyBought + previouslyBought )).toInt()
    }

    /** We can't call this getMatchingUniques because then it would conflict with IHasUniques */
    @Readonly
    fun getMatchingUniquesNotConflicting(uniqueType: UniqueType, gameContext: GameContext): Sequence<Unique> =
            getMatchingUniques(uniqueType, gameContext)

    @Readonly
    override fun requiredResources(state: GameContext): Set<String> {
        return getResourceRequirementsPerTurn(state).keys +
                getMatchingUniques(UniqueType.CostsResources, state).map { it.params[1] }
    }
    
    @Readonly
    override fun getStockpiledResourceRequirements(state: GameContext): Counter<String> {
        val counter = Counter<String>()
        for (unique in getMatchingUniquesNotConflicting(UniqueType.CostsResources, state)){
            var amount = unique.params[0].toInt()
            if (unique.isModifiedByGameSpeed()) amount = (amount * state.gameInfo!!.speed.modifier).toInt()
            counter.add(unique.params[1], amount)
        }
        return counter
    }
}

enum class PurchaseReason(val purchasable: Boolean) {
    Allowed(true),
    Invalid(false),
    Unpurchasable(false),
    UniqueAllowed(true),
    Other(false),
    OtherAllowed(true),
    NotAllowed(false)
}


class RejectionReason(
    val type: RejectionReasonType,
    val errorMessage: String = type.errorMessage,
    val shouldShow: Boolean = type.shouldShow,
    val extraData: IExtraData? = null
) {
    interface IExtraData
    data class RequiresBuildingInAllCitiesExtraData(val required: String, val cities: List<City>) : IExtraData

    @Readonly fun techPolicyEraWonderRequirements(): Boolean = type in techPolicyEraWonderRequirements

    @Readonly fun hasAReasonToBeRemovedFromQueue(): Boolean = type in reasonsToDefinitivelyRemoveFromQueue

    @Readonly fun isImportantRejection(): Boolean = type in orderedImportantRejectionTypes

    @Readonly fun isConstructionRejection(): Boolean = type in constructionRejectionReasonType

    @Readonly fun isNeverVisible(): Boolean = type in neverVisible

    /** Returns the index of [orderedImportantRejectionTypes] with the smallest index having the
     * highest precedence */
    fun getRejectionPrecedence(): Int {
        return orderedImportantRejectionTypes.indexOf(type)
    }

    companion object {
        // Used for constant variables in the functions above
        private val techPolicyEraWonderRequirements = hashSetOf(
            RejectionReasonType.Obsoleted,
            RejectionReasonType.RequiresTech,
            RejectionReasonType.RequiresPolicy,
            RejectionReasonType.MorePolicyBranches,
            RejectionReasonType.RequiresBuildingInSomeCity,
        )
        private val reasonsToDefinitivelyRemoveFromQueue = hashSetOf(
            RejectionReasonType.Obsoleted,
            RejectionReasonType.WonderAlreadyBuilt,
            RejectionReasonType.NationalWonderAlreadyBuilt,
            RejectionReasonType.InternationalProjectAlreadyBuilt,
            RejectionReasonType.CannotBeBuiltWith,
            RejectionReasonType.MaxNumberBuildable,
        )
        private val orderedImportantRejectionTypes = listOf(
            RejectionReasonType.ShouldNotBeDisplayed,
            RejectionReasonType.WonderBeingBuiltElsewhere,
            RejectionReasonType.RequiresBuildingInAllCities,
            RejectionReasonType.RequiresBuildingInThisCity,
            RejectionReasonType.RequiresBuildingInSomeCity,
            RejectionReasonType.RequiresBuildingInSomeCities,
            RejectionReasonType.CanOnlyBeBuiltInSpecificCities,
            RejectionReasonType.PopulationRequirement,
            RejectionReasonType.ConsumesResources,
            RejectionReasonType.CanOnlyBePurchased,
            RejectionReasonType.MaxNumberBuildable,
            RejectionReasonType.NoPlaceToPutUnit,
        )
        // Exceptions. Used for units spawned/upgrade path, not built
        private val constructionRejectionReasonType = listOf(
            RejectionReasonType.Unbuildable,
            RejectionReasonType.CannotBeBuilt,
            RejectionReasonType.CanOnlyBeBuiltInSpecificCities,
        )
        private val neverVisible = listOf(
            RejectionReasonType.AlreadyBuilt,
            RejectionReasonType.WonderAlreadyBuilt,
            RejectionReasonType.NationalWonderAlreadyBuilt,
            RejectionReasonType.InternationalProjectAlreadyBuilt,
            RejectionReasonType.DisabledBySetting,
            RejectionReasonType.UniqueToOtherNation,
            RejectionReasonType.ReplacedByOurUnique,
            RejectionReasonType.Obsoleted,
            RejectionReasonType.WonderBeingBuiltElsewhere,
            RejectionReasonType.RequiresTech,
            RejectionReasonType.NoSettlerForOneCityPlayers,
            RejectionReasonType.WaterUnitsInCoastalCities,
        )
    }
}


enum class RejectionReasonType(val shouldShow: Boolean, val errorMessage: String) {
    AlreadyBuilt(false, "Building already built in this city"),
    Unbuildable(false, "Unbuildable"),
    CanOnlyBePurchased(true, "Can only be purchased"),
    ShouldNotBeDisplayed(false, "Should not be displayed"),

    DisabledBySetting(false, "Disabled by setting"),
    HiddenWithoutVictory(false, "Hidden because a victory type has been disabled"),

    MustBeOnTile(false, "Must be on a specific tile"),
    MustNotBeOnTile(false, "Must not be on a specific tile"),
    MustBeNextToTile(false, "Must be next to a specific tile"),
    MustNotBeNextToTile(false, "Must not be next to a specific tile"),
    MustOwnTile(false, "Must own a specific tile close by"),
    WaterUnitsInCoastalCities(false, "May only built water units in coastal cities"),
    CanOnlyBeBuiltInSpecificCities(false, "Build requirements not met in this city"),
    MaxNumberBuildable(false, "Maximum number have been built or are being constructed"),

    UniqueToOtherNation(false, "Unique to another nation"),
    ReplacedByOurUnique(false, "Our unique replaces this"),
    CannotBeBuilt(false, "Cannot be built by this nation"),

    Obsoleted(false, "Obsolete"),
    RequiresTech(false, "Required tech not researched"),
    RequiresPolicy(false, "Requires a specific policy!"),
    MorePolicyBranches(false, "Hidden until more policy branches are fully adopted"),

    RequiresNearbyResource(false, "Requires a certain resource being exploited nearby"),
    CannotBeBuiltWith(false, "Cannot be built at the same time as another building already built"),

    RequiresBuildingInThisCity(true, "Requires a specific building in this city!"),
    RequiresBuildingInAllCities(true, "Requires a specific building in all cities!"),
    RequiresBuildingInSomeCities(true, "Requires a specific building in more cities!"),
    RequiresBuildingInSomeCity(true, "Requires a specific building anywhere in your empire!"),

    NoSuchImprovement(false, "No such improvement exists in the ruleset"),
    NoTileCanContainImprovement(false, "No tile can contain this improvement"),

    WonderAlreadyBuilt(false, "Wonder already built"),
    NationalWonderAlreadyBuilt(false, "National Wonder already built"),
    InternationalProjectAlreadyBuilt(false, "International Project already built"),
    WonderBeingBuiltElsewhere(true, "Wonder is being built elsewhere"),
    CityStateWonder(false, "No Wonders for city-states"),
    PuppetWonder(false, "No Wonders for Puppets"),
    WonderDisabledEra(false, "This Wonder is disabled when starting in this era"),

    ConsumesResources(true, "Consumes resources which you are lacking"),

    PopulationRequirement(true, "Requires more population"),

    NoSettlerForOneCityPlayers(false, "No settlers for city-states or one-city challengers"),
    NoPlaceToPutUnit(true, "No space to place this unit"),
    ;

    val defaultInstance by lazy { RejectionReason(this, errorMessage, shouldShow) }
    @Pure fun toInstance() = defaultInstance

    @Pure
    fun toInstance(errorMessage: String = this.errorMessage, shouldShow: Boolean = this.shouldShow, extraData: RejectionReason.IExtraData? = null) =
        RejectionReason(this, errorMessage, shouldShow, extraData)
}
