package com.unciv.logic.automation

import com.unciv.view.TileView
import com.unciv.view.GameView
import com.unciv.view.CivView
import com.unciv.view.ForeignCivView
import com.unciv.logic.automation.Timers.Companion.timeThis
import com.unciv.logic.city.City
import com.unciv.logic.city.CityFocus
import com.unciv.logic.city.CityStats
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.map.BFS
import com.unciv.logic.map.TileMap
import com.unciv.logic.map.tile.Tile
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.INonPerpetualConstruction
import com.unciv.models.ruleset.PerpetualConstruction
import com.unciv.models.ruleset.tile.ResourceType
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.stats.Stat
import com.unciv.models.stats.Stats
import com.unciv.ui.screens.victoryscreen.RankingType
import yairm210.purity.annotations.LocalState
import yairm210.purity.annotations.Readonly
import kotlin.math.min


object Automation {

    @Readonly
    fun rankTileForCityWork(tile: Tile, city: City): Float {
        val stats = tile.stats.getTileStats(city, city.civ)
        return rankStatsForCityWork(stats, city, false)
    }

    @Readonly
    fun rankSpecialist(specialist: String, city: City): Float =
        rankSpecialist(specialist, CityWorkRankingContext(city))

    @Readonly
    internal fun rankSpecialist(specialist: String, context: CityWorkRankingContext): Float {
        val city = context.city
        val stats = city.cityStats.getStatsOfSpecialist(specialist)
        var rank = rankStatsForCityWork(stats, context, true)
        // derive GPP score
        var gpp = 0f
        if (city.getRuleset().specialists.containsKey(specialist)) { // To solve problems in total remake mods
            val specialistInfo = city.getRuleset().specialists[specialist]!!
            gpp = specialistInfo.greatPersonPoints.sumValues().toFloat()
        }
        gpp = gpp * (100 + city.currentGPPBonus) / 100
        rank += gpp // GPP weight
        return rank
    }

    /**
     * Precomputed city-level constants for [rankStatsForCityWork], avoiding redundant unique queries
     * and [CityStats] allocations when ranking many tiles/specialists in a single population pass.
     */
    internal class CityWorkRankingContext(val city: City) {
        val cityAIFocus = city.getCityFocus()
        val cityStatsObj = city.cityStats
        val currentConstruction = city.cityConstructions.getCurrentConstruction()
        val isPerpetualConstruction = currentConstruction is PerpetualConstruction
        val allTechsAreResearched = city.civ.tech.allTechsAreResearched()
        val isSmallCity = city.population.population < 10
        val civGoldNegative = city.civ.stats.statsForNextTurn.gold < 0
        val civHappiness = city.civ.getHappiness()
        val isAI = city.civ.isAI()
        val foodToNextPopThreshold = city.population.getFoodToNextPopulation() / (10 * city.civ.gameInfo.speed.modifier)
        val growthNullified: Boolean
        val growthMultiplier: Float
        val specialistHappinessBonus: Float

        init {
            var nullified = false
            city.forEachMatchingUnique(UniqueType.NullifiesGrowth, city.state) { _: Unique ->
                nullified = true
            }
            growthNullified = nullified

            if (nullified) {
                growthMultiplier = 0f
            } else {
                var bonus = 1f
                for (growthBonus in cityStatsObj.getGrowthBonus(1f)) {
                    bonus += growthBonus.value.food
                }
                if (city.isWeLoveTheKingDayActive() && civHappiness >= 0) {
                    bonus += 0.25f
                }
                growthMultiplier = bonus
            }

            var specHappiness = 0f
            city.forEachMatchingUnique(UniqueType.UnhappinessFromPopulationTypePercentageChange, city.state) { unique: Unique ->
                if (unique.params[1] == "Specialists" && city.matchesInFilter(unique.params[2]))
                    specHappiness -= unique.params[0].toFloat() / 100f
            }
            specialistHappinessBonus = specHappiness
        }

        @Readonly
        fun getFoodModWeight(surplusFood: Float): Float {
            if (civHappiness < -8) return 0f
            if (isAI) return 1.5f
            if (cityAIFocus == CityFocus.NoFocus) {
                if (city.population.population < 5) return 2f
                if (surplusFood > foodToNextPopThreshold) return 0.75f
            }
            return 1f
        }
    }

    @Readonly
    fun rankStatsForCityWork(stats: Stats, city: City, areWeRankingSpecialist: Boolean): Float =
        rankStatsForCityWork(stats, CityWorkRankingContext(city), areWeRankingSpecialist)

    @Readonly
    internal fun rankStatsForCityWork(stats: Stats, context: CityWorkRankingContext, areWeRankingSpecialist: Boolean): Float
        = timeThis("Automation.rankStatsForCityWork") {
        val city = context.city
        val cityAIFocus = context.cityAIFocus
        val yieldStats = stats.clone()
        val cityStatsObj = context.cityStatsObj

        if (areWeRankingSpecialist) {
            // Specialist Happiness Percentage Change 0f-1f
            yieldStats.happiness += context.specialistHappinessBonus
            if (yieldStats.science == 3f || yieldStats.science >= 5f)
                yieldStats.science *= 1.3f
        }

        val surplusFood = cityStatsObj.currentCityStats[Stat.Food]
        val starving = surplusFood < 0
        // If current Production converts Food into Production, then calculate increased Production Yield
        if (cityStatsObj.canConvertFoodToProduction(surplusFood, context.currentConstruction)) {
            // calculate delta increase of food->prod. This isn't linear
            yieldStats.production += cityStatsObj.getProductionFromExcessiveFood(surplusFood + yieldStats.food) - cityStatsObj.getProductionFromExcessiveFood(surplusFood)
            yieldStats.food = 0f  // all food goes to 0
        }

        // Split Food Yield into feedFood, amount needed to not Starve
        // and growthFood, any amount above that
        var feedFood = 0f
        if (starving)
            feedFood = min(yieldStats.food, -surplusFood).coerceAtLeast(0f)
        var growthFood = yieldStats.food - feedFood // how much extra Food we yield
        // Avoid Growth, only count Food that gets you not-starving, but no more
        if (city.avoidGrowth) {
            growthFood = 0f
        }
        yieldStats.food = 1f

        // Apply base weights
        yieldStats.applyRankingWeights()

        val foodBaseWeight = yieldStats.food

        // If starving, need Food, so feedFood > 0
        // scale feedFood by 14(base weight)*8(super important)
        // By only scaling what we need to reach Not Starving by x8, we can pick a tile that gives
        // exactly as much Food as we need to Not Starve that also has other good yields instead of
        // always picking the Highest Food tile until Not Starving
        yieldStats.food = feedFood * (foodBaseWeight * 8)
        // growthFood is any additional food not required to meet Starvation

        // Growth is penalized when Unhappy, see GlobalUniques.json
        // No Growth if <-10, 1/4 if <0
        if (!context.growthNullified) {
            val newGrowthFood = (growthFood * context.growthMultiplier).coerceAtLeast(0f)
            yieldStats.food += newGrowthFood * foodBaseWeight * context.getFoodModWeight(surplusFood)
        }

        if (context.isSmallCity) {
            // "small city" - we care more about food and less about global problems like gold science and culture
            // Food already handled above. Gold/Culture have low weights in Stats already
            yieldStats.science /= 2
        }

        if (context.civGoldNegative) {
            // We have a global problem, we need to deal with it before it leads to science loss
            yieldStats.gold *= 2
        }

        if (context.civHappiness < 5) {
            yieldStats.happiness *= 2
        }

        if (context.allTechsAreResearched) {
            // Science is useless at this point
            yieldStats.science *= 0
        }

        if (context.isPerpetualConstruction) {
            // With 4:1 conversion of production to science, production is overvalued by a factor (12*4)/7 = 6.9
            yieldStats.production /= 6
        }

        // Apply City focus
        for (stat in cityAIFocus.statValuesForFocus) {
            val currentStat = yieldStats[stat]
            if (currentStat == 0f) continue
            val statMultiplier = cityAIFocus.getStatMultiplier(stat)
            yieldStats[stat] = currentStat * statMultiplier
        }

        return yieldStats.sum()
    }

    fun tryTrainMilitaryUnit(city: City) {
        if (city.isPuppet) return
        val cityConstructions = city.cityConstructions
        val current = cityConstructions.getCurrentConstruction()
        if ((current as? BaseUnit)?.isMilitary == true)
            return // already training a military unit
        val chosenUnit = chooseMilitaryUnit(city, city.civ.gameInfo.ruleset.units.values.asSequence())
            ?: return
        val currentName = cityConstructions.currentConstructionName()
        if (current !is PerpetualConstruction
            && currentName.isNotEmpty()
            && currentName != chosenUnit.name
            && cityConstructions.getWorkDone(currentName) > 0
            && !cityConstructions.isQueueFull()
        ) {
            cityConstructions.editQueue {
                val existingIndex = indexOf(chosenUnit.name)
                if (existingIndex >= 0) removeAt(existingIndex)
                add(0, chosenUnit.name)
            }
        } else {
            cityConstructions.setCurrentConstruction(chosenUnit.name)
        }
    }

    @Readonly
    fun chooseMilitaryUnit(city: City, availableUnits: Sequence<BaseUnit>): BaseUnit? {
        val rng = city.state.stateBasedRandom("Automation.chooseMilitaryUnit")
        val currentChoice = city.cityConstructions.getCurrentConstruction()
        if (currentChoice is BaseUnit && !currentChoice.isCivilian()) return currentChoice

        // if not coastal, removeShips == true so don't even consider ships
        var removeShips = true
        var isMissingNavalUnitsForCityDefence = false

        @Readonly fun isNavalMeleeUnit(unit: BaseUnit) = unit.isMelee() && unit.type.isWaterUnit()
        if (city.isCoastal()) {
            // in the future this could be simplified by assigning every distinct non-lake body of
            // water their own ID like a continent ID
            val findWaterConnectedCitiesAndEnemies =
                    BFS(city.getCenterTile()) { it.isWater && !it.isImpassible() || it.isCityCenter() }
            findWaterConnectedCitiesAndEnemies.stepToEnd()

            val numberOfOurConnectedCities = findWaterConnectedCitiesAndEnemies.getReachedTiles()
                .count { it.isCityCenter() && it.getOwner() == city.civ }
            val numberOfOurNavalMeleeUnits = findWaterConnectedCitiesAndEnemies.getReachedTiles()
                .sumOf { it.getUnits().count { it.civ == city.civ && isNavalMeleeUnit(it.baseUnit) } }
                
            isMissingNavalUnitsForCityDefence = numberOfOurConnectedCities > numberOfOurNavalMeleeUnits

            removeShips = findWaterConnectedCitiesAndEnemies.getReachedTiles().none {
                        (it.isCityCenter() && it.getOwner() != city.civ)
                                || (it.militaryUnit != null && it.militaryUnit!!.civ != city.civ)
                    } // there is absolutely no reason for you to make water units on this body of water.
        }

        val militaryUnits = availableUnits
            .filter { it.isMilitary }
            .filterNot { removeShips && it.isWaterUnit }
            .filter { allowSpendingResource(GameView(city.civ.gameInfo, city.civ).civView, it) }
            .filterNot {
                // units that can't attack may be very strong meatshields, but current AI
                // has trouble using them properly, and this conveniently filters out aircraft carriers
                // (they're kinda useless compared to investing in battleships or extended-range bombers,
                // and are obsoleted at Stealth. Excluding units based on their carrying slots being
                // not needed filters out nuclear submarines and missile cruisers, which is not correct)
                it.hasUnique(UniqueType.CannotAttack)
            }
            // Only now do we filter out the constructable units because that's a heavier check
            .filter { it.isBuildable(city.cityConstructions) }
            .toList().asSequence()

        val chosenUnit: BaseUnit
        if (!city.civ.isAtWar()
                && city.civ.cities.any { it.getCenterTile().militaryUnit == null }
                && militaryUnits.any { it.isRanged() } // this is for city defence so get a ranged unit if we can
        ) {
            chosenUnit = militaryUnits
                .filter { it.isRanged() }
                .maxByOrNull { it.cost }!!
        }
        else if (isMissingNavalUnitsForCityDefence && militaryUnits.any { isNavalMeleeUnit(it) }) {
            chosenUnit = militaryUnits
                .filter { isNavalMeleeUnit(it) }
                .maxBy { it.cost }
        }
        else { // randomize type of unit and take the strongest of its kind
            val bestUnitsForType = hashMapOf<String, BaseUnit>()
            for (unit in militaryUnits) {
                if (bestUnitsForType[unit.unitType] == null
                        || bestUnitsForType[unit.unitType]!!.getForceEvaluation() < unit.getForceEvaluation()) {
                    bestUnitsForType[unit.unitType] = unit
                }
            }
            // Check the maximum force evaluation for the shortlist so we can prune useless ones (ie scouts)
            val bestForce = bestUnitsForType.maxOfOrNull { it.value.getForceEvaluation() } ?: return null
            chosenUnit = bestUnitsForType.filterValues { it.uniqueTo != null || it.getForceEvaluation() > bestForce / 3 }.values.random(rng)
        }
        return chosenUnit
    }

    /** Determines whether [civInfo] should be allocating military to fending off barbarians */
    fun afraidOfBarbarians(civView: CivView): Boolean {
        val civInfo = civView.getCiv()
        if (civInfo.isCityState || civInfo.isBarbarian)
            return false

        if (civInfo.gameInfo.gameParameters.noBarbarians)
            return false // If there are no barbarians we are not afraid

        val speed = civInfo.gameInfo.speed
        if (civInfo.gameInfo.turns > 200 * speed.barbarianModifier)
            return false // Very late in the game we are not afraid

        var multiplier = if (civInfo.gameInfo.gameParameters.ragingBarbarians) 1.3f
        else 1f // We're slightly more afraid of raging barbs

        // Past the early game we are less afraid
        if (civInfo.gameInfo.turns > 120 * speed.barbarianModifier * multiplier)
            multiplier /= 2

        // If we have no cities or a lot of units we are not afraid
        if (civInfo.cities.isEmpty() || civInfo.units.getCivUnits().count() >= 4 * multiplier)
            return false

        // If we have vision of our entire starting continent (ish) we are not afraid
        civInfo.gameInfo.tileMap.assignContinents(TileMap.AssignContinentsMode.Ensure)
        val startingContinent = civInfo.getCapital()!!.getCenterTile().getContinent()
        val startingContinentSize = civInfo.gameInfo.tileMap.continentSizes[startingContinent]
        if (startingContinentSize != null && startingContinentSize < civInfo.viewableTiles.size * multiplier)
            return false

        // Otherwise we're afraid
        return true
    }

    /** Checks resource scarcity making a construction undesirable. */
    @Readonly
    fun allowAutomatedConstruction(
        civView: CivView,
        city: City,
        construction: INonPerpetualConstruction
    ): Boolean {
        return allowSpendingResource(civView, construction, city)
    }


    /** Determines whether the AI should be willing to spend strategic resources to build
     *  [construction] for [civInfo], assumes that we are actually able to do so. */
    @Readonly
    fun allowSpendingResource(civView: CivView, construction: INonPerpetualConstruction, cityInfo: City? = null): Boolean {
        val civInfo = civView.getCiv()
        // City states do whatever they want
        if (civInfo.isCityState)
            return true

        // Spaceships are always allowed
        if (construction.name in civInfo.gameInfo.spaceResources)
            return true

        val requiredResources = if (construction is BaseUnit)
            construction.getResourceRequirementsPerTurn(civInfo.state)
        else construction.getResourceRequirementsPerTurn(cityInfo?.state ?: civInfo.state)
        // Does it even require any resources?
        if (requiredResources.isEmpty())
            return true

        val civResources = civInfo.getCivResourcesByName()

        // Rule of thumb: reserve 2-3 for spaceship, then reserve half each for buildings and units
        // Assume that no buildings provide any resources
        for ((resource, amount) in requiredResources) {

            // Also count things under construction
            var futureForUnits = 0
            var futureForBuildings = 0

            for (city in civInfo.cities) {
                val otherConstruction = city.cityConstructions.getCurrentConstruction()
                if (otherConstruction is Building)
                    futureForBuildings += otherConstruction.getResourceRequirementsPerTurn(city.state)[resource]
                else
                    futureForUnits += otherConstruction.getResourceRequirementsPerTurn(civInfo.state)[resource]
            }

            // Make sure we have some for space
            if (resource in civInfo.gameInfo.spaceResources && civResources[resource]!! - amount - futureForBuildings - futureForUnits < 2) {
                return false
            }

            // Assume buildings remain useful
            val neededForBuilding = civInfo.cache.lastEraResourceUsedForBuilding[resource] != null
            // Don't care about old units
            val neededForUnits = civInfo.cache.lastEraResourceUsedForUnit[resource] != null
                    && civInfo.cache.lastEraResourceUsedForUnit[resource]!! >= civInfo.getEraNumber()

            // No need to save for both
            if (!neededForBuilding || !neededForUnits) {
                continue
            }

            val usedForUnits = civInfo.detailedCivResources.filter { it.resource.name == resource && it.origin == "Units" }.sumOf { -it.amount }
            val usedForBuildings = civInfo.detailedCivResources.filter { it.resource.name == resource && it.origin == "Buildings" }.sumOf { -it.amount }

            if (construction is Building) {
                // Will more than half the total resources be used for buildings after this construction?
                if (civResources[resource]!! + usedForUnits < usedForBuildings + amount + futureForBuildings) {
                    return false
                }
            } else {
                // Will more than half the total resources be used for units after this construction?
                if (civResources[resource]!! + usedForBuildings < usedForUnits + amount + futureForUnits) {
                    return false
                }
            }
        }
        return true
    }

    @Readonly
    fun threatAssessment(assessorView: CivView, assessedView: ForeignCivView): ThreatLevel {
        val assessor = assessorView.getCiv()
        val assessed = assessedView.getCiv()
        val powerLevelComparison =
            assessed.getStatForRanking(RankingType.Force) / assessor.getStatForRanking(RankingType.Force).toFloat()
        return when {
            powerLevelComparison > 2 -> ThreatLevel.VeryHigh
            powerLevelComparison > 1.5f -> ThreatLevel.High
            powerLevelComparison < 0.5f -> ThreatLevel.VeryLow
            powerLevelComparison < (1 / 1.5f) -> ThreatLevel.Low
            else -> ThreatLevel.Medium
        }
    }
    @Readonly
    private fun improvementIsRemovable(city: City, tile: Tile): Boolean {
        val gameContext = GameContext(city.civ, city, tile = tile)
        val improvement = tile.tileImprovement ?: return false
        return !improvement.hasUnique(UniqueType.AutomatedUnitsWillNotReplace, gameContext) &&
            !improvement.hasUnique(UniqueType.Irremovable, gameContext)
    }

    /** Support [UniqueType.CreatesOneImprovement] unique - find best tile for placement automation */
    @Readonly
    fun getTileForConstructionImprovement(city: City, improvement: TileImprovement): Tile? {
        val civ = city.civ
        val civView = GameView(civ.gameInfo, civ).civView
        return city.getTiles().filter {
            (it.tileImprovement == null || improvementIsRemovable(city, it))
                && it.improvementFunctions.canBuildImprovement(improvement, city.state)
        }.maxByOrNull { 
            // Needs to take into account future improvement layouts, and better placement of citadel-like improvements
            rankStatsValue(it.stats.getStatDiffForImprovement(improvement, civ, city, it.stats.getTileStats(city, civ)), civView) + (
                if (improvement.hasUnique(UniqueType.DefensiveBonus)) { 
                    it.aerialDistanceTo(city.getCenterTile()) + it.getDefensiveBonus(false) } 
                else 0).toFloat()
        }
    }

    // Ranks a tile for any purpose except the expansion algorithm of cities
    @Readonly
    internal fun rankTile(tile: TileView, civView: CivView): Float {
        val tileOwner = tile.getOwner()
        if (tileOwner != null && tileOwner != civView) return 0f // Already belongs to another civilization, useless to us
        val stats = tile.getTileStats(civView)
        var rank = rankStatsValue(stats, civView)
        if (tile.improvement == null) rank += 0.5f // improvement potential!
        val isPillaged = tile.improvementIsPillaged || tile.roadIsPillaged
        if (isPillaged) rank += 0.6f
        val resource = tile.getViewableResource(civView)
        if (resource != null) {
            if (resource.resourceType != ResourceType.Bonus) rank += 1f // for usage
            if (tile.improvement == null) rank += 1f // improvement potential - resources give lots when improved!
            if (isPillaged) rank += 1.1f // even better, repair is faster
        }
        return rank
    }

    @Readonly
    fun rankStatsValue(stats: Stats, civView: CivView): Float {
        val civInfo = civView.getCiv()
        var rank = 0.0f
        rank += stats.food * 1.2f //food get more value to keep city growing

        rank += if (civInfo.gold < 0 && civInfo.stats.statsForNextTurn.gold <= 0)
                    stats.gold //build more gold infrastructure if in serious gold problems
        // This could lead to oscilliatory behaviour however: gold problem -> build trade post -> no gold problem -> replace trade posts -> gold problem
                else
                    stats.gold / 3 // Gold is valued less than is the case for citizen assignment,
        //otherwise the AI would replace tiles with trade posts upon entering a golden age,
        //and replace the trade post again when the golden age ends.
        // We need a way to take golden age gold into account before the GA actually takes place
        rank += stats.happiness
        rank += stats.production
        rank += stats.science
        rank += stats.culture
        rank += stats.faith
        return rank
    }
}

enum class ThreatLevel {
    VeryLow,
    Low,
    Medium,
    High,
    VeryHigh
}
