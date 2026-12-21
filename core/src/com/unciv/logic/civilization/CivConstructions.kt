package com.unciv.logic.civilization

import com.unciv.logic.IsPartOfGameInfoSerialization
import com.unciv.logic.city.City
import com.unciv.models.Counter
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.INonPerpetualConstruction
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.stats.Stat
import com.unciv.utils.addToMapOfSets
import com.unciv.utils.yieldAllNotNull
import yairm210.purity.annotations.Readonly

class CivConstructions : IsPartOfGameInfoSerialization {

    @Transient
    lateinit var civInfo: Civilization

    /** Maps construction names to the amount of times bought */
    val boughtItemsWithIncreasingPrice: Counter<String> = Counter()

    /** Maps construction names to the amount of times built */
    val builtItemsWithIncreasingCost: Counter<String> = Counter()

    /** Maps cities by id to a set of all free buildings by name they contain.
     *  The building name is the Nation-specific equivalent if available.
     *  Sources: [UniqueType.FreeStatBuildings] **and** [UniqueType.FreeSpecificBuildings]
     *  This is persisted and _never_ cleared or elements removed (per civ and game).
     */
    private val freeBuildings: HashMap<String, HashSet<String>> = hashMapOf()

    /** Maps stat names to a set of cities by id that have received a building of that stat.
     *  Source: [UniqueType.FreeStatBuildings]
     *  This is persisted and _never_ cleared or elements removed (per civ and game).
     */
    // We can't use the Stat enum instead of a string, due to the inability of the JSON-parser
    // to function properly and forcing this to be an `HashMap<String, HashSet<String>>`
    // when loading, even if this wasn't the original type, leading to run-time errors.
    private val freeStatBuildingsProvided: HashMap<String, HashSet<String>> = hashMapOf()

    /** Maps buildings by name to a set of cities by id that have received that building.
     *  The building name is the Nation-specific equivalent if available.
     *  Source: [UniqueType.FreeSpecificBuildings]
     *  This is persisted and _never_ cleared or elements removed (per civ and game).
     */
    private val freeSpecificBuildingsProvided: HashMap<String, HashSet<String>> = hashMapOf()

    /** First N slots include cities that already had the building or must wait for an eligible one. */
    private val firstCitySlots = hashMapOf<String, ArrayList<String>>()

    fun clone(): CivConstructions {
        val toReturn = CivConstructions()
        toReturn.civInfo = civInfo
        toReturn.firstCitySlots.putAll(firstCitySlots.mapValues { ArrayList(it.value) })
        toReturn.freeBuildings.putAll(freeBuildings.mapValues { it.value.toHashSet() })
        toReturn.freeStatBuildingsProvided.putAll(freeStatBuildingsProvided.mapValues { it.value.toHashSet() })
        toReturn.freeSpecificBuildingsProvided.putAll(freeSpecificBuildingsProvided.mapValues { it.value.toHashSet() })
        toReturn.boughtItemsWithIncreasingPrice.add(boughtItemsWithIncreasingPrice)  // add copies
        toReturn.builtItemsWithIncreasingCost.add(builtItemsWithIncreasingCost)
        return toReturn
    }

    fun setTransients(civInfo: Civilization) {
        this.civInfo = civInfo
    }

    fun startTurn() {
        tryAddFreeBuildings()
    }

    fun tryAddFreeBuildings() {
        addFreeStatsBuildings()
        addFreeSpecificBuildings()
        addFreeBuildings()
    }

    /** Common to [hasFreeBuildingByName] and [getFreeBuildingNames] - 'has' doesn't need the whole set, one enumeration is enough.
     *  Note: Operates on String city.id and String building name, close to the serialized and stored form.
     *  When/if we do a transient cache for these using our objects, please rewrite this.
     */
    @Readonly
    private fun getFreeBuildingNamesSequence(cityId: String) = sequence {
        yieldAllNotNull(freeBuildings[cityId])
        for (city in civInfo.cities) {
            yieldAllNotNull(city.cityConstructions.freeBuildingsProvidedFromThisCity[cityId])
        }
    }

    /** Gets a Set of all building names the [city] has for free, from nationwide sources or buildings in other cities */
    @Readonly
    fun getFreeBuildingNames(city: City) =
        getFreeBuildingNamesSequence(city.id).toSet()

    /** Tests whether the [city] has [building] for free, from nationwide sources or buildings in other cities */
    @Readonly
    fun hasFreeBuilding(city: City, building: Building) =
        hasFreeBuildingByName(city.id, building.name)

    /** Tests whether a city by [cityId] has a building named [buildingName] for free, from nationwide sources or buildings in other cities */
    @Readonly
    private fun hasFreeBuildingByName(cityId: String, buildingName: String) =
        getFreeBuildingNamesSequence(cityId).contains(buildingName)

    private fun addFreeBuilding(cityId: String, building: String) {
        freeBuildings.addToMapOfSets(cityId, civInfo.getEquivalentBuilding(building).name)
    }

    private fun addFreeStatsBuildings() {
        val statUniquesData = civInfo.getMatchingUniques(UniqueType.FreeStatBuildings)
            .filter { !it.hasTriggerConditional() }
            .groupBy { it.params[0] }
            .mapKeys { Stat.valueOf(it.key) }
            .mapValues { unique -> unique.value.sumOf { it.params[1].toInt() } }

        for ((stat, amount) in statUniquesData) {
            addFreeStatBuildings(stat, amount)
        }
    }

    private inline fun forEachFirstCity(key: String, amount: Int, granted: Set<String>, grant: (City) -> Unit) {
        if (granted.size >= amount) return
        val slots = firstCitySlots.getOrPut(key) {
            // Legacy saves lack slot order. Keep current city order, reserving room for lost recipients.
            val ordered = ArrayList<String>()
            var unfilled = amount - granted.size
            for (city in civInfo.cities.take(amount)) {
                if (city.id !in granted) {
                    if (unfilled == 0) continue
                    unfilled--
                }
                ordered.add(city.id)
            }
            ordered.addAll(granted - ordered)
            ordered
        }
        for (city in civInfo.cities) {
            if (slots.size < amount && city.id !in slots) slots.add(city.id)
            if (slots.indexOf(city.id) !in 0 until amount || city.id in granted) continue
            grant(city)
            if (granted.size >= amount) break
        }
    }

    fun addFreeStatBuildings(stat: Stat, amount: Int) {
        val granted = freeStatBuildingsProvided.getOrPut(stat.name) { hashSetOf() }
        forEachFirstCity("stat:$stat", amount, granted) { city ->
            val building = city.cityConstructions.cheapestStatBuilding(stat)
                ?: return@forEachFirstCity

            granted.add(city.id)
            addFreeBuilding(city.id, building.name)
            city.cityConstructions.completeConstruction(building)
        }
    }

    private fun addFreeSpecificBuildings() {
        val buildingsUniquesData = civInfo.getMatchingUniques(UniqueType.FreeSpecificBuildings)
            .filter { !it.hasTriggerConditional() }
            .groupBy { it.params[0] }
            .mapValues { unique -> unique.value.sumOf { it.params[1].toInt() } }

        for ((building, amount) in buildingsUniquesData) {
            val civBuildingEquivalent = civInfo.getEquivalentBuilding(building)
            addFreeBuildings(civBuildingEquivalent, amount)
        }
    }

    fun addFreeBuildings(building: Building, amount: Int) {
        val equivalentBuilding = civInfo.getEquivalentBuilding(building)
        val granted = freeSpecificBuildingsProvided.getOrPut(equivalentBuilding.name) { hashSetOf() }
        forEachFirstCity("building:${equivalentBuilding.name}", amount, granted) { city ->
            if (city.cityConstructions.containsBuildingOrEquivalent(building.name)) return@forEachFirstCity

            granted.add(city.id)
            addFreeBuilding(city.id, equivalentBuilding.name)
            city.cityConstructions.completeConstruction(equivalentBuilding)
        }
    }

    fun addFreeBuildings() {
        val autoGrantedBuildings = civInfo.gameInfo.ruleset.buildings.values
            .filter { it.hasUnique(UniqueType.GainBuildingWhereBuildable) }

        // "Gain a free [buildingName] [cityFilter]"
        val freeBuildingsFromCiv = civInfo.getMatchingUniques(UniqueType.GainFreeBuildings, GameContext.IgnoreConditionals)
        for (city in civInfo.cities) {
            val freeBuildingsFromCity = city.getLocalMatchingUniques(UniqueType.GainFreeBuildings, GameContext.IgnoreConditionals)
            val freeBuildingUniques = (freeBuildingsFromCiv + freeBuildingsFromCity)
                .filter { city.matchesFilter(it.params[1]) && it.conditionalsApply(city.state)
                    && !it.hasTriggerConditional() }
            
            // When adding a building, the list of applicable free buildings can change! Hence, toList()
            for (unique in freeBuildingUniques.toList()) {
                val freeBuilding = city.civ.getEquivalentBuilding(unique.params[0])
                city.cityConstructions.freeBuildingsProvidedFromThisCity.addToMapOfSets(city.id, freeBuilding.name)

                if (city.cityConstructions.containsBuildingOrEquivalent(freeBuilding.name)) continue
                city.cityConstructions.completeConstruction(freeBuilding)
            }

            for (building in autoGrantedBuildings)
                if (building.isBuildable(city.cityConstructions))
                    city.cityConstructions.completeConstruction(building)
        }
    }

    /** Calculates a civ-wide total for [objectToCount].
     *
     *  It counts:
     *  * "Spaceship part" units added to "spaceship" in capital
     *  * Built buildings or those in a construction queue
     *  * Units on the map, and every copy in a construction queue (each queued copy becomes a unit)
     *
     *  @param checkedCity The city the count is made for, if any.
     *  @param checkedCityQueue If given, this is taken as [checkedCity]'s queue instead of its current one - the part that counts as
     *  existing. Used so an already-enqueued entry does not count against itself when it is re-checked.
     *  Callers pass a snapshot they took once; the queues of all other cities are read once each.
     */
    @Readonly
    fun countConstructedObjects(
        objectToCount: INonPerpetualConstruction,
        checkedCity: City? = null,
        checkedCityQueue: List<String>? = null
    ): Int {
        val amountInSpaceShip = civInfo.victoryManager.currentsSpaceshipParts[objectToCount.name]
        fun City.queue() = if (this == checkedCity && checkedCityQueue != null) checkedCityQueue else cityConstructions.constructionQueue

        return amountInSpaceShip + when (objectToCount) {
            is Building -> civInfo.cities.count {
                it.cityConstructions.containsBuildingOrEquivalent(objectToCount.name) || objectToCount.name in it.queue()
            }
            is BaseUnit -> civInfo.units.getCivUnits().count { it.name == objectToCount.name } +
                civInfo.cities.sumOf { city -> city.queue().count { it == objectToCount.name } }
            else -> 0
        }
    }
}
