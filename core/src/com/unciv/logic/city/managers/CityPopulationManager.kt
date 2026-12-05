package com.unciv.logic.city.managers

import com.unciv.logic.IsPartOfGameInfoSerialization
import com.unciv.logic.automation.Automation
import com.unciv.logic.automation.Timers.Companion.timeThis
import com.unciv.logic.city.City
import com.unciv.logic.civilization.NotificationCategory
import com.unciv.logic.civilization.NotificationIcon
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.tile.Tile
import com.unciv.models.Counter
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.stats.Stats
import com.unciv.ui.components.extensions.toPercent
import com.unciv.utils.withItem
import com.unciv.utils.withoutItem
import yairm210.purity.annotations.Readonly
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

class CityPopulationManager : IsPartOfGameInfoSerialization {
    @Transient
    lateinit var city: City

    var population = 1
        private set
    var foodStored = 0

    val specialistAllocations = Counter<String>()

    @Readonly fun getNewSpecialists() = specialistAllocations 


    //region pure functions
    fun clone(): CityPopulationManager {
        val toReturn = CityPopulationManager()
        toReturn.specialistAllocations.add(specialistAllocations)
        toReturn.population = population
        toReturn.foodStored = foodStored
        return toReturn
    }

    @Readonly fun getNumberOfSpecialists() = getNewSpecialists().values.sum()

    @Readonly
    fun getFreePopulation(): Int {
        val workingPopulation = city.getWorkedTiles().count()
        return population - workingPopulation - getNumberOfSpecialists()
    }
    
    @Readonly
    fun getFoodToNextPopulation(): Int {
        // civ v math, civilization.wikia
        var foodRequired = 15 + 8 * (population - 1) + floor((population - 1).toDouble().pow(1.5))

        foodRequired *= city.civ.gameInfo.speed.modifier

        if (city.civ.isCityState)
            foodRequired *= 1.5f
        if (!city.civ.isHuman())
            foodRequired *= city.civ.gameInfo.getDifficulty().aiCityGrowthModifier
        return foodRequired.toInt()
    }

    /** Take null to mean infinity. */
    @Readonly
    fun getNumTurnsToStarvation(): Int? {
        if (!city.isStarving()) return null
        return foodStored / -city.foodForNextTurn() + 1
    }


    /** Take null to mean infinity. */
    @Readonly
    fun getNumTurnsToNewPopulation(): Int? {
        if (!city.isGrowing()) return null
        val roundedFoodPerTurn = city.foodForNextTurn().toFloat()
        val remainingFood = getFoodToNextPopulation() - foodStored
        var turnsToGrowth = ceil(remainingFood / roundedFoodPerTurn).toInt()
        if (turnsToGrowth < 1) turnsToGrowth = 1
        return turnsToGrowth
    }


    //endregion

    /** Implements [UniqueParameterType.PopulationFilter][com.unciv.models.ruleset.unique.UniqueParameterType.PopulationFilter] */
    @Readonly
    fun getPopulationFilterAmount(filter: String): Int {
        return when (filter) {
            "Specialists" -> getNumberOfSpecialists()
            "Population" -> population
            "Followers of the Majority Religion", "Followers of this Religion" -> city.religion.getFollowersOfMajorityReligion()
            "Unemployed" -> getFreePopulation()
            else -> specialistAllocations[filter]
        }
    }


    fun nextTurn(food: Int) {
        foodStored += food
        if (food < 0)
            city.civ.addNotification("[${city.name}] is starving!",
                city.location, NotificationCategory.Cities, NotificationIcon.Growth, NotificationIcon.Death)
        if (foodStored < 0) {        // starvation!
            if (population > 1) addPopulation(-1)
            foodStored = 0
        }
        val foodNeededToGrow = getFoodToNextPopulation()
        if (foodStored < foodNeededToGrow) return

        // What if the stores are already over foodNeededToGrow but NullifiesGrowth is in effect?
        // We could simply test food==0 - but this way NullifiesStat(food) will still allow growth:
        if (city.getMatchingUniques(UniqueType.NullifiesGrowth).any())
            return

        // Hard block growth when using Avoid Growth, cap stored food
        if (city.avoidGrowth) {
            foodStored = foodNeededToGrow
            return
        }

        // growth!
        foodStored -= foodNeededToGrow
        var percentOfFoodCarriedOver = 0
        city.forEachMatchingUnique(UniqueType.CarryOverFood) {
            if (city.matchesFilter(it.params[1]))
                percentOfFoodCarriedOver += it.params[0].toInt()
        }
        percentOfFoodCarriedOver = percentOfFoodCarriedOver.coerceAtMost(95)  // Try to avoid runaway food gain in mods, just in case
        foodStored += (foodNeededToGrow * percentOfFoodCarriedOver / 100f).toInt()
        addPopulation(1)
        city.shouldReassignPopulation = true
        city.civ.addNotification("[${city.name}] has grown!", city.location,
            NotificationCategory.Cities, NotificationIcon.Growth)
    }

    fun addPopulation(count: Int) {
        val changedAmount = count.coerceAtLeast(1 - population)
        population += changedAmount
        val freePopulation = getFreePopulation()
        if (freePopulation < 0) {
            unassignExtraPopulation()
            city.cityStats.update()
        } else {
            autoAssignPopulation()
        }

        if (city.civ.gameInfo.isReligionEnabled())
            city.religion.updatePressureOnPopulationChange(changedAmount)
    }

    fun setPopulation(count: Int) {
        addPopulation(-population + count)
    }

    /** Only assigns free population */
    internal fun autoAssignPopulation(): Unit = timeThis("CityPopulationManager.autoAssignPopulation") {
        val freePopulation = getFreePopulation()
        if (freePopulation <= 0) {
            city.cityStats.update()
            return
        }
        city.cityStats.update(updateCivStats = false)  // calculate current stats with current assignments; civ stats updated at end

        val cityStats = city.cityStats.currentCityStats
        city.currentGPPBonus = city.getGreatPersonPercentageBonus()  // pre-calculate for use in specialist ranking
        var specialistFoodBonus = 2f  // See CityStats.calcFoodEaten()
        specialistFoodBonus = 2f - specialistFoodBonus

        // Calculate stats once - but the *ranking of those stats* is dynamic and depends on what the city needs
        val remainingTiles = ArrayList<Tile>()
        val remainingTileStats = ArrayList<Stats>()
        for (tile in city.getWorkableTiles()) {
            if (tile.isBlockaded() || tile.providesYield()) continue
            remainingTiles.add(tile)
            remainingTileStats.add(tile.stats.getTileStats(city, city.civ))
        }

        val rankingContext = Automation.CityWorkRankingContext(city)

        val specialistNames = ArrayList<String>()
        val specialistMaxCounts = ArrayList<Int>()
        val specialistStatsList = ArrayList<Stats>()
        val specialistGppScores = ArrayList<Float>()
        if (!city.manualSpecialists) {
            val rulesetSpecialists = city.getRuleset().specialists
            for ((job, maxCount) in getMaxSpecialists()) {
                if (specialistAllocations[job] >= maxCount) continue
                specialistNames.add(job)
                specialistMaxCounts.add(maxCount)
                specialistStatsList.add(city.cityStats.getStatsOfSpecialist(job))
                val baseGpp = rulesetSpecialists[job]?.greatPersonPoints?.sumValues()?.toFloat() ?: 0f
                specialistGppScores.add(baseGpp * (100 + city.currentGPPBonus) / 100)
            }
        }

        var newWorkedTiles: HashSet<HexCoord>? = null

        repeat(freePopulation) {
            // evaluate tiles
            var bestTile: Tile? = null
            var bestTileIdx = -1
            var bestTileRank = Float.NEGATIVE_INFINITY
            for (i in remainingTiles.indices) {
                val tile = remainingTiles[i]
                val rank = Automation.rankStatsForCityWork(remainingTileStats[i], rankingContext, false)
                // We need to make sure that we work the same tiles as last turn on a tie
                // so that our workers know to prioritize this tile and don't move to the other tile
                if (bestTile == null || rank > bestTileRank ||
                    (rank == bestTileRank && (tile.longitude > bestTile.longitude ||
                        (tile.longitude == bestTile.longitude && tile.latitude > bestTile.latitude)))
                ) {
                    bestTile = tile
                    bestTileIdx = i
                    bestTileRank = rank
                }
            }
            val valueBestTile = if (bestTile != null) bestTileRank else 0f

            var bestJob: String? = null
            var bestJobRank = Float.NEGATIVE_INFINITY
            if (!city.manualSpecialists) {
                for (i in specialistNames.indices) {
                    val job = specialistNames[i]
                    if (specialistAllocations[job] >= specialistMaxCounts[i]) continue
                    val rank = Automation.rankStatsForCityWork(specialistStatsList[i], rankingContext, true) + specialistGppScores[i]
                    if (bestJob == null || rank > bestJobRank) {
                        bestJob = job
                        bestJobRank = rank
                    }
                }
            }
            val valueBestSpecialist = if (bestJob != null) bestJobRank else 0f

            // assign population
            if (valueBestTile > valueBestSpecialist) {
                if (bestTile != null) {
                    val worked = newWorkedTiles ?: HashSet(city.workedTiles).also { newWorkedTiles = it }
                    worked.add(bestTile.position)
                    cityStats.food += remainingTileStats[bestTileIdx].food
                    remainingTiles.removeAt(bestTileIdx)
                    remainingTileStats.removeAt(bestTileIdx)
                }
            } else if (bestJob != null) {
                specialistAllocations.add(bestJob, 1)
                cityStats.food += specialistFoodBonus
            }
        }
        newWorkedTiles?.let { city.workedTiles = it }
        city.cityStats.update()
    }

    fun unassignExtraPopulation() {
        for (tile in city.getWorkedTiles().toList()) {
            if (tile.getOwner() != city.civ || tile.getWorkingCity() != city
                    || tile.aerialDistanceTo(city.getCenterTile()) > city.getWorkRange())
                city.stopWorkingTile(tile)
        }

        // unassign specialists that cannot be (e.g. the city was captured and one of the specialist buildings was destroyed)
        for ((specialistName, maxAmount) in getMaxSpecialists())
            if (specialistAllocations[specialistName] > maxAmount)
                specialistAllocations[specialistName] = maxAmount

        

        while (getFreePopulation() < 0) {
            //evaluate tiles
            val worstWorkedTile: Tile? = city.getWorkedTiles()
                    .minByOrNull {
                        Automation.rankTileForCityWork(it, city) +
                            (if (it.isLocked()) 10 else 0)
                    }
            val valueWorstTile = if (worstWorkedTile == null) 0f
            else Automation.rankTileForCityWork(worstWorkedTile, city)

            //evaluate specialists
            val worstAutoJob: String? = if (city.manualSpecialists) null else specialistAllocations.keys
                    .minByOrNull { Automation.rankSpecialist(it, city) }
            var valueWorstSpecialist = 0f
            if (worstAutoJob != null)
                valueWorstSpecialist = Automation.rankSpecialist(worstAutoJob, city)


            // un-assign population
            when {
                worstAutoJob != null && worstWorkedTile != null -> {
                    // choose between removing a specialist and removing a tile
                    if (valueWorstTile < valueWorstSpecialist) {
                        city.stopWorkingTile(worstWorkedTile)
                    }
                    else
                        specialistAllocations.add(worstAutoJob, -1)
                }
                worstAutoJob != null -> specialistAllocations.add(worstAutoJob, -1)
                worstWorkedTile != null -> city.stopWorkingTile(worstWorkedTile)
                else -> {
                    // It happens when "city.manualSpecialists == true"
                    //  and population goes below the number of specialists, e.g. city is razing.
                    // Let's give a chance to do the work automatically at least.
                    val worstJob = specialistAllocations.keys.minByOrNull {
                        Automation.rankSpecialist(it, city) }
                        ?: break // sorry, we can do nothing about that
                    specialistAllocations.add(worstJob, -1)
                }
            }
        }
    }

    @Readonly
    fun getMaxSpecialists(): Counter<String> {
        val counter = Counter<String>()
        for (building in city.cityConstructions.getBuiltBuildings())
            counter.add(building.newSpecialists())
        return counter
    }
}
