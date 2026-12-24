package com.unciv.models.ruleset

import com.badlogic.gdx.Gdx
import com.unciv.models.ruleset.Building.BuildingType
import com.badlogic.gdx.files.FileHandle
import com.unciv.Constants
import com.unciv.json.fromJsonFile
import com.unciv.json.json
import com.unciv.logic.BackwardCompatibility.updateDeprecations
import com.unciv.logic.GameInfo
import com.unciv.logic.map.tile.RoadStatus
import com.unciv.models.metadata.BaseRuleset
import com.unciv.models.ruleset.nation.CityStateType
import com.unciv.models.ruleset.nation.Difficulty
import com.unciv.models.ruleset.nation.Nation
import com.unciv.models.ruleset.nation.Personality
import com.unciv.models.ruleset.tech.Era
import com.unciv.models.ruleset.tech.TechColumn
import com.unciv.models.ruleset.tech.Technology
import com.unciv.models.ruleset.tile.Terrain
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.models.ruleset.tile.TileResource
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.ruleset.unit.Promotion
import com.unciv.models.ruleset.unit.UnitNameGroup
import com.unciv.models.ruleset.unit.UnitType
import com.unciv.models.ruleset.validation.RulesetValidator
import com.unciv.models.ruleset.validation.UniqueValidator
import com.unciv.models.stats.GameResource
import com.unciv.models.stats.INamed
import com.unciv.models.stats.Stat
import com.unciv.models.stats.SubStat
import com.unciv.models.translations.tr
import com.unciv.ui.screens.civilopediascreen.ICivilopediaText
import com.unciv.utils.Log
import org.jetbrains.annotations.VisibleForTesting
import yairm210.purity.annotations.Readonly
import java.util.EnumSet
import kotlin.collections.set

/** Specifies filenames to load for a Ruleset, and how to extract shared views over their contents.
 *
 *  [getRulesetObjects] and [getUniques] are used by ruleset-wide validation and unique parsing.
 *  [getINamed] backs [getNames] for files whose entries have names without being [IRulesetObject]s.
 *  Override [getNames] directly when a file contains names outside its main objects, such as nation
 *  city names or spy names.
 */
enum class RulesetFile(
    val filename: String,
    @Readonly val getRulesetObjects: Ruleset.() -> Sequence<IRulesetObject> = { emptySequence() },
    @Readonly val getUniques: Ruleset.() -> Sequence<Unique> = { getRulesetObjects().flatMap { it.uniqueObjects } },
    @Readonly val getINamed: Ruleset.() -> Sequence<INamed> = { getRulesetObjects() },
    @Readonly val getNames: Ruleset.() -> Sequence<RulesetName> = { getINamed().map { it.toRulesetName(this, getINamed) } }
) {
    Beliefs("Beliefs.json", { beliefs.values.asSequence() }),
    Buildings("Buildings.json", { buildings.values.asSequence() }),
    Eras("Eras.json", { eras.values.asSequence() }),
    Religions("Religions.json", getNames = { religions.asSequence().map { rulesetName(it, "Religion") } }),
    Nations("Nations.json", { nations.values.asSequence() }, getNames = {
        val ruleset = this
        nations.values.asSequence().flatMap { nation ->
            sequence {
                yield(nation.toRulesetName(ruleset))
                yield(ruleset.rulesetName(nation.leaderName, "Nation.leaderName", nation.originRuleset.ifEmpty { ruleset.name }))
                yieldAll(nation.cities.map { ruleset.rulesetName(it, "Nation.cities", nation.originRuleset.ifEmpty { ruleset.name }) })
                yieldAll(nation.spyNames.map { ruleset.rulesetName(it, "Nation.spyNames", nation.originRuleset.ifEmpty { ruleset.name }) })
            }
        }
    }),
    Policies("Policies.json", { policies.values.asSequence() }),
    Techs("Techs.json", { technologies.values.asSequence() }),
    Terrains("Terrains.json", { terrains.values.asSequence() }),
    Tutorials("Tutorials.json", { tutorials.values.asSequence() }),
    TileImprovements("TileImprovements.json", { tileImprovements.values.asSequence() }),
    TileResources("TileResources.json", { tileResources.values.asSequence() }),
    Specialists("Specialists.json", getINamed = { specialists.values.asSequence() }),
    Units("Units.json", { units.values.asSequence() }),
    UnitPromotions("UnitPromotions.json", { unitPromotions.values.asSequence() }),
    UnitNameGroup("UnitNameGroups.json", { unitNameGroups.values.asSequence() }, getNames = {
        val ruleset = this
        unitNameGroups.values.asSequence().flatMap { group ->
            sequence {
                yield(group.toRulesetName(ruleset))
                yieldAll(group.unitNames.map { ruleset.rulesetName(it, "UnitNameGroup.unitNames", group.originRuleset.ifEmpty { ruleset.name }) })
            }
        }
    }),
    UnitTypes("UnitTypes.json", { unitTypes.values.asSequence() }),
    VictoryTypes("VictoryTypes.json", { victories.values.asSequence() }),
    CityStateTypes("CityStateTypes.json", getUniques =
        { cityStateTypes.values.asSequence().flatMap {
            it.allyBonusUniqueMap.getAllUniques() + it.friendBonusUniqueMap.getAllUniques() + it.uniqueObjects
        } },
        getINamed = { cityStateTypes.values.asSequence() }),
    Personalities("Personalities.json", { personalities.values.asSequence() }),
    Events("Events.json", { events.values.asSequence() + events.values.flatMap { it.choices } }),
    GlobalUniques("GlobalUniques.json", { sequenceOf(globalUniques) }),
    ModOptions("ModOptions.json", getUniques = { modOptions.uniqueObjects.asSequence() }),
    Speeds("Speeds.json", { speeds.values.asSequence() }),
    Difficulties("Difficulties.json", getINamed = { difficulties.values.asSequence() }),
    Quests("Quests.json", getINamed = { quests.values.asSequence() }),
    Ruins("Ruins.json", { ruinRewards.values.asSequence() });
}

class Ruleset {

    /** If (and only if) this Ruleset is a mod, this will be the source folder.
     *  In other words, this is `null` for built-in and combined rulesets.
     */
    var folderLocation: FileHandle? = null

    /** A Ruleset instance can represent a built-in ruleset, a mod or a combined ruleset.
     *
     *  `name` will be the built-in's fullName, the mod's name as displayed (same as folder name),
     *  or in the case of combined rulesets it will be empty.
     *
     *  @see toString
     *  @see BaseRuleset.fullName
     *  @see RulesetCache.getComplexRuleset
     */
    var name = ""

    /** The list of mods that made up this Ruleset, including the base ruleset. */
    val mods = LinkedHashSet<String>()

    //region Json fields
    val beliefs = LinkedHashMap<String, Belief>()
    val buildings = LinkedHashMap<String, Building>()
    val difficulties = LinkedHashMap<String, Difficulty>()
    val eras = LinkedHashMap<String, Era>()
    val speeds = LinkedHashMap<String, Speed>()
    /** Only [Ruleset.load], [GameInfo], [BaseUnit] and [RulesetValidator] should access this directly.
     *  All other uses should call [GameInfo.getGlobalUniques] instead. */
    internal var globalUniques = GlobalUniques()
    val nations = LinkedHashMap<String, Nation>()
    val policies = LinkedHashMap<String, Policy>()
    val policyBranches = LinkedHashMap<String, PolicyBranch>()
    val religions = ArrayList<String>()
    val ruinRewards = LinkedHashMap<String, RuinReward>()
    val quests = LinkedHashMap<String, Quest>()
    val specialists = LinkedHashMap<String, Specialist>()
    val technologies = LinkedHashMap<String, Technology>()
    val techColumns = ArrayList<TechColumn>()
    val terrains = LinkedHashMap<String, Terrain>()
    val tileImprovements = LinkedHashMap<String, TileImprovement>()
    val tileResources = LinkedHashMap<String, TileResource>()
    val tutorials = LinkedHashMap<String, Tutorial>()
    val units = LinkedHashMap<String, BaseUnit>()
    val unitPromotions = LinkedHashMap<String, Promotion>()
    val unitNameGroups = LinkedHashMap<String, UnitNameGroup>()
    val unitTypes = LinkedHashMap<String, UnitType>()
    var victories = LinkedHashMap<String, Victory>()
    var cityStateTypes = LinkedHashMap<String, CityStateType>()
    val personalities = LinkedHashMap<String, Personality>()
    val events = LinkedHashMap<String, Event>()
    var modOptions = ModOptions()
    //endregion

    //region cache fields
    val greatGeneralUnits by lazy {
        units.values.filter { it.hasUnique(UniqueType.GreatPersonFromCombat, GameContext.IgnoreConditionals) }
    }

    val tileRemovals by lazy { tileImprovements.values.filter { it.name.startsWith(Constants.remove) } }
    val nonRoadTileRemovals by lazy { tileRemovals.filter { rulesetImprovement ->
            RoadStatus.entries.toTypedArray().none { it.removeAction == rulesetImprovement.name } } }

    /** Contains all happiness levels that moving *from* them, to one *below* them, can change uniques that apply */
    val allHappinessLevelsThatAffectUniques by lazy {
        sequence {
            for (unique in this@Ruleset.allUniques())
                for (conditional in unique.modifiers){
                    if (conditional.type == UniqueType.ConditionalWhenBelowAmountStatResource
                        && conditional.params[1] == "Happiness") yield(conditional.params[0].toInt())
                    if (conditional.type == UniqueType.ConditionalWhenAboveAmountStatResource
                        && conditional.params[1] == "Happiness") yield(conditional.params[0].toInt())
                    if (conditional.type == UniqueType.ConditionalWhenBetweenStatResource
                        && conditional.params[2] == "Happiness"){
                        yield(conditional.params[0].toInt())
                        yield(conditional.params[1].toInt() + 1)
                    }
                    if (conditional.type == UniqueType.ConditionalHappy) yield(0)
                }
        }.toSet()
    }

    val roadImprovement: TileImprovement? by lazy { RoadStatus.Road.improvement(this) }
    val railroadImprovement: TileImprovement? by lazy { RoadStatus.Railroad.improvement(this) }

    /** Unique types that appear with local effect on at least one [TileResource] in this ruleset. */
    val resourceLocalUniqueTypes: Set<UniqueType> by lazy {
        val types = EnumSet.noneOf(UniqueType::class.java)
        for (resource in tileResources.values)
            for (unique in resource.uniqueObjects)
                if (unique.isLocalEffect && unique.type != null) types.add(unique.type)
        types
    }
    //endregion

    fun clone(): Ruleset {
        val newRuleset = Ruleset()
        newRuleset.add(this)
        // Make sure the clone is recognizable - e.g. startNewGame fallback when a base mod was removed needs this
        newRuleset.name = name
        newRuleset.modOptions.isBaseRuleset = modOptions.isBaseRuleset
        return newRuleset
    }

    fun getGameResource(resourceName: String): GameResource? = Stat.safeValueOf(resourceName)
        ?: SubStat.safeValueOf(resourceName)
        ?: tileResources[resourceName]

    /** The victories offered as checkboxes in the new game options, and enabled by the "all victories" default. */
    @Readonly fun selectableVictories(): List<Victory> =
        victories.values.filter { !it.hasUnique(UniqueType.WillNotBeChosenForNewGames) }

    private inline fun <reified T : INamed> createHashmap(items: Array<T>): LinkedHashMap<String, T> {
        val hashMap = LinkedHashMap<String, T>(items.size)
        for (item in items) {
            val itemName = try { item.name }
            catch (_: Exception) {
                throw Exception("${T::class.simpleName} is missing a name!")
            }

            hashMap[itemName] = item
            (item as? IRulesetObject)?.originRuleset = name // RULESET name
        }
        return hashMap
    }

    fun add(ruleset: Ruleset) {
        beliefs.selectiveRemove(ruleset.modOptions.beliefsToRemove) { matchesFilter(it) }
        beliefs.putAll(ruleset.beliefs)
        buildings.selectiveRemove(ruleset.modOptions.buildingsToRemove) { matchesFilter(it) }
        buildings.putAll(ruleset.buildings)
        difficulties.selectiveRemove(ruleset.modOptions.difficultiesToRemove)
        difficulties.putAll(ruleset.difficulties)
        eras.putAll(ruleset.eras)
        speeds.selectiveRemove(ruleset.modOptions.speedsToRemove)
        speeds.putAll(ruleset.speeds)
        globalUniques = GlobalUniques.combine(globalUniques, ruleset.globalUniques)
        nations.selectiveRemove(ruleset.modOptions.nationsToRemove) { matchesFilter(it) }
        nations.putAll(ruleset.nations)
        mergePolicies(ruleset)
        quests.selectiveRemove(ruleset.modOptions.questsToRemove)
        quests.putAll(ruleset.quests)

        // Remove associated Religions, including when they're favored by Nations
        religions.removeAll(ruleset.modOptions.religionsToRemove)
        religions.addAll(ruleset.religions)
        nations.filter { it.value.favoredReligion !in religions }
            .forEach { it.value.favoredReligion = null }

        ruinRewards.selectiveRemove(ruleset.modOptions.ruinRewardsToRemove)
        ruinRewards.putAll(ruleset.ruinRewards)
        specialists.selectiveRemove(ruleset.modOptions.specialistsToRemove)
        specialists.putAll(ruleset.specialists)
        mergeTechnologies(ruleset)
        terrains.selectiveRemove(ruleset.modOptions.terrainsToRemove) { matchesFilter(it) }
        terrains.putAll(ruleset.terrains)
        tileImprovements.selectiveRemove(ruleset.modOptions.improvementsToRemove) { matchesFilter(it) }
        tileImprovements.putAll(ruleset.tileImprovements)
        tileResources.selectiveRemove(ruleset.modOptions.resourcesToRemove) { matchesFilter(it) }
        tileResources.putAll(ruleset.tileResources)
        tutorials.selectiveRemove(ruleset.modOptions.tutorialsToRemove)
        tutorials.putAll(ruleset.tutorials)
        unitTypes.selectiveRemove(ruleset.modOptions.unitTypesToRemove) { matchesFilter(it) }
        unitTypes.putAll(ruleset.unitTypes)
        victories.selectiveRemove(ruleset.modOptions.victoriesToRemove)
        victories.putAll(ruleset.victories)
        cityStateTypes.selectiveRemove(ruleset.modOptions.cityStateTypesToRemove)
        cityStateTypes.putAll(ruleset.cityStateTypes)
        units.selectiveRemove(ruleset.modOptions.unitsToRemove) {
            setRuleset(this@Ruleset)
            matchesFilter(it)
        }
        units.putAll(ruleset.units)
        personalities.selectiveRemove(ruleset.modOptions.personalitiesToRemove)
        personalities.putAll(ruleset.personalities)
        events.selectiveRemove(ruleset.modOptions.eventsToRemove)
        events.putAll(ruleset.events)
        unitPromotions.selectiveRemove(ruleset.modOptions.unitPromotionsToRemove)
        unitPromotions.putAll(ruleset.unitPromotions)
        unitNameGroups.selectiveRemove(ruleset.modOptions.unitNameGroupsToRemove)
        unitNameGroups.putAll(ruleset.unitNameGroups)

        modOptions.uniques.addAll(ruleset.modOptions.uniques)
        modOptions.constants.merge(ruleset.modOptions.constants)

        mods += ruleset.mods
    }

    /** Helper for the "ToRemove" lists of ModOptions */
    private fun <T: INamed> MutableMap<String, T>.selectiveRemove(
        removals: Set<String>,
        filter: T.(String) -> Boolean = { it in Constants.all || name == it }
    ) {
        if (removals.isEmpty()) return
        removals.flatMap { item ->
            filter { it.value.filter(item) }.keys
        }.toSet().forEach {
            remove(it)
        }
    }

    private fun mergePolicies(ruleset: Ruleset) {
        // Ensure we're not modifying a base or mod ruleset
        check(folderLocation == null)
        val removals = ruleset.modOptions.policiesToRemove
        val branchRemovals = ruleset.modOptions.policyBranchesToRemove
        if (removals.isEmpty() && branchRemovals.isEmpty() && ruleset.policies.isEmpty() && ruleset.policyBranches.isEmpty()) return

        // Policy and PolicyBranch instances are shared with the source rulesets and refer to each other
        // (Policy.branch), so they must never be modified here. Whenever a branch needs to change,
        // we build a new one, and it gets its own clones of the policies so back-references stay consistent.
        fun Policy.copyDataTo(target: Policy) {
            target.name = name
            target.originRuleset = originRuleset
            target.uniques = ArrayList(uniques)
            target.civilopediaText = civilopediaText
            target.row = row
            target.column = column
            target.requires = requires?.let { ArrayList(it) }
        }

        // Builds a new branch that owns clones of [members].
        fun PolicyBranch.derive(members: List<Policy>): PolicyBranch {
            val newBranch = PolicyBranch()
            copyDataTo(newBranch)
            newBranch.branch = newBranch
            newBranch.priorities = HashMap(priorities)
            newBranch.era = era
            newBranch.policies = ArrayList(members.map { member ->
                Policy().also {
                    member.copyDataTo(it)
                    it.branch = newBranch
                }
            })
            return newBranch
        }

        /** We must remove all policies from a policy branch otherwise we have policies that cannot be picked
         *  but are still considered "available". The branch itself is registered in `policies` too. */
        fun removePolicyBranch(policyBranch: PolicyBranch) {
            policyBranches.remove(policyBranch.name)
            policies.remove(policyBranch.name)
            for (policy in policyBranch.policies)
                policies.remove(policy.name)
        }

        // Drop the branches that are removed or redefined by the incoming mod, with all their old members
        branchRemovals
            .flatMap { branchToRemove ->
                policyBranches.filter { it.value.matchesFilter(branchToRemove) }.values
            }.toSet().forEach {
                removePolicyBranch(it)
            }
        policyBranches.filter { it.key in ruleset.policyBranches }.values.toList().forEach {
            removePolicyBranch(it)
        }

        // Removals apply to what existed before this mod, so they run before the mod's own entries are merged in
        if (removals.isNotEmpty()) {
            policies.selectiveRemove(removals) { matchesFilter(it) }

            // Remove the policies if they exist in the policy branches too. Only branches that actually lose members are copied
            for (branch in policyBranches.values.toList()) {
                val kept = branch.policies.filter { member -> removals.none { member.matchesFilter(it) } }
                if (kept.size == branch.policies.size) continue
                val pruned = branch.derive(kept)
                policyBranches[pruned.name] = pruned
                // The branch stays registered in `policies` even when a filter such as "[X] branch" matched the branch
                // entry along with its members; surviving members only if they were registered before.
                policies[pruned.name] = pruned
                for (member in pruned.policies)
                    if (member.name in policies) policies[member.name] = member
            }
        }

        policyBranches.putAll(ruleset.policyBranches)
        policies.putAll(ruleset.policies)
    }

    private fun mergeTechnologies(ruleset: Ruleset) {
        // Ensure we're not modifying a base or mod ruleset
        check(folderLocation == null)
        // Ensure existing techColumns are correctly numbered (dense, increasing, 0-based)
        check(techColumns.withIndex().all { it.value.columnNumber == it.index })
        val removals = ruleset.modOptions.techsToRemove
        if (removals.isEmpty() && ruleset.technologies.isEmpty()) return

        // Incoming columns need to be ordered by columnNumber, but may have gaps and needn't start at 0
        val incomingCols = ruleset.techColumns.sortedBy { it.columnNumber }

        // Technology and TechColumn instances are shared with the source rulesets and refer to each other
        // (Technology.column), so they must never be modified here. Whenever a column needs to change,
        // we build a new one, and it gets its own clones of the techs so back-references stay consistent.
        fun Technology.cloneWithoutColumn() = Technology().also {
            it.name = name
            it.originRuleset = originRuleset
            it.uniques.addAll(uniques)
            it.civilopediaText = civilopediaText
            it.cost = cost
            it.prerequisites.addAll(prerequisites)
            it.row = row
            it.quote = quote
        }

        // Builds a new column that owns clones of [techs] (also registered in [technologies]).
        // [props] supplies era and costs.
        fun TechColumn.derive(
            columnNumber: Int = this.columnNumber,
            techs: List<Technology> = this.techs,
            props: TechColumn = this
        ): TechColumn {
            val newColumn = TechColumn().also {
                it.columnNumber = columnNumber
                it.era = props.era
                it.techCost = props.techCost
                it.buildingCost = props.buildingCost
                it.wonderCost = props.wonderCost
            }
            for (tech in techs) {
                val clone = tech.cloneWithoutColumn()
                clone.column = newColumn
                newColumn.techs += clone
                technologies[clone.name] = clone
            }
            return newColumn
        }

        // Reuse the instance if it's already in the right place
        fun TechColumn.at(position: Int) =
            if (columnNumber == position) this else derive(columnNumber = position)

        // Drop techs that are removed or superseded by the incoming mod.
        // Only columns that actually lose techs are copied; columns left empty disappear.
        technologies.selectiveRemove(removals) { matchesFilter(it) }  // no-op if removals is empty
        val existingCols = techColumns.mapNotNull { column ->
            val kept = column.techs.filter { it.name in technologies && it.name !in ruleset.technologies }
            when {
                kept.size == column.techs.size -> column
                kept.isEmpty() -> null
                else -> column.derive(techs = kept)
            }
        }

        // Add new techs (replaces superseded entries by name)
        technologies.putAll(ruleset.technologies)

        // Merge both column lists in columnNumber order. The output position becomes the new
        // columnNumber, so the result is dense, increasing and 0-based again.
        val resultCols = ArrayList<TechColumn>(existingCols.size + incomingCols.size)
        var i = 0
        var j = 0
        while (true) {
            val position = resultCols.size
            val a = existingCols.getOrNull(i)
            val b = incomingCols.getOrNull(j)
            when {
                a == null && b == null -> break
                b == null || (a != null && a.columnNumber < b.columnNumber) -> {
                    resultCols += a!!.at(position)
                    i++
                }
                a == null || b.columnNumber < a.columnNumber -> {
                    resultCols += b.at(position)
                    j++
                }
                else -> {  // same columnNumber: merge, incoming mod's era and costs win
                    resultCols += a.derive(position, a.techs + b.techs, props = b)
                    i++
                    j++
                }
            }
        }

        // Every tech is in exactly one column, and column and map agree on the instances
        check(resultCols.sumOf { it.techs.size } == technologies.size)
        // columns.techs and the technologies map agree on the instances
        check(resultCols.all { col -> col.techs.all { it.column === col && technologies[it.name] === it } })

        techColumns.clear()
        techColumns.addAll(resultCols)
    }

    fun clear() {
        beliefs.clear()
        buildings.clear()
        difficulties.clear()
        eras.clear()
        speeds.clear()
        globalUniques = GlobalUniques()
        mods.clear()
        nations.clear()
        policies.clear()
        policyBranches.clear()
        quests.clear()
        religions.clear()
        ruinRewards.clear()
        specialists.clear()
        technologies.clear()
        techColumns.clear()
        terrains.clear()
        tileImprovements.clear()
        tileResources.clear()
        tutorials.clear()
        unitPromotions.clear()
        unitNameGroups.clear()
        units.clear()
        unitTypes.clear()
        victories.clear()
        cityStateTypes.clear()
        personalities.clear()
        events.clear()
    }

    @Readonly
    fun allRulesetObjects(): Sequence<IRulesetObject> = RulesetFile.entries.asSequence().flatMap { it.getRulesetObjects(this) }
    @Readonly
    fun allUniques(): Sequence<Unique> = RulesetFile.entries.asSequence().flatMap { it.getUniques(this) }
    /** Returns all non-empty ruleset names that can act as translation keys, with their source metadata. */
    @Readonly
    fun allNames(): Sequence<RulesetName> =
        RulesetFile.entries.asSequence().flatMap { it.getNames(this) }.filter { it.name.isNotEmpty() }
    @Readonly fun allICivilopediaText(): Sequence<ICivilopediaText> = allRulesetObjects()

    fun load(folderHandle: FileHandle) {
        fun RulesetFile.file() = folderHandle.child(filename)

        // Note: Most files are loaded using createHashmap, which sets originRuleset automatically.
        // For other files containing IRulesetObject's we'll have to remember to do so manually - e.g. Tech.
        val modOptionsFile = RulesetFile.ModOptions.file()
        if (modOptionsFile.exists()) {
            try {
                modOptions = json().fromJsonFile(ModOptions::class.java, modOptionsFile)
                modOptions.updateDeprecations()
            } catch (ex: Exception) {
                Log.error("Failed to get modOptions from json file; Mod name: $name, folder: ${folderHandle.path()}", ex)
            }
        }

        val techFile = RulesetFile.Techs.file()
        if (techFile.exists()) {
            val techColumns = json().fromJsonFile(Array<TechColumn>::class.java, techFile)
            for (techColumn in techColumns) {
                this.techColumns.add(techColumn)
                for (tech in techColumn.techs) {
                    if (tech.cost == 0) tech.cost = techColumn.techCost
                    tech.column = techColumn
                    tech.originRuleset = name
                    technologies[tech.name] = tech
                }
            }
        }

        val buildingsFile = RulesetFile.Buildings.file()
        if (buildingsFile.exists()) buildings += createHashmap(json().fromJsonFile(Array<Building>::class.java, buildingsFile))

        val terrainsFile = RulesetFile.Terrains.file()
        if (terrainsFile.exists()) {
            terrains += createHashmap(json().fromJsonFile(Array<Terrain>::class.java, terrainsFile))
            for (terrain in terrains.values) {
                terrain.originRuleset = name
                terrain.setTransients()
            }
        }

        val resourcesFile = RulesetFile.TileResources.file()
        if (resourcesFile.exists()) tileResources += createHashmap(json().fromJsonFile(Array<TileResource>::class.java, resourcesFile))

        val improvementsFile = RulesetFile.TileImprovements.file()
        if (improvementsFile.exists()) tileImprovements += createHashmap(json().fromJsonFile(Array<TileImprovement>::class.java, improvementsFile))

        val erasFile = RulesetFile.Eras.file()
        if (erasFile.exists()) eras += createHashmap(json().fromJsonFile(Array<Era>::class.java, erasFile))
        // While `eras.values.toList()` might seem more logical, eras.values is a MutableCollection and
        // therefore does not guarantee keeping the order of elements like a LinkedHashMap does.
        // Using map{} sidesteps this problem
        eras.map { it.value }.withIndex().forEach { it.value.eraNumber = it.index }

        val speedsFile = RulesetFile.Speeds.file()
        if (speedsFile.exists()) {
            speeds += createHashmap(json().fromJsonFile(Array<Speed>::class.java, speedsFile))
        }

        val unitTypesFile = RulesetFile.UnitTypes.file()
        if (unitTypesFile.exists()) unitTypes += createHashmap(json().fromJsonFile(Array<UnitType>::class.java, unitTypesFile))

        val unitsFile = RulesetFile.Units.file()
        if (unitsFile.exists()) units += createHashmap(json().fromJsonFile(Array<BaseUnit>::class.java, unitsFile))

        val promotionsFile = RulesetFile.UnitPromotions.file()
        if (promotionsFile.exists()) unitPromotions += createHashmap(json().fromJsonFile(Array<Promotion>::class.java, promotionsFile))

        val unitNameGroupsFile = RulesetFile.UnitNameGroup.file()
        if (unitNameGroupsFile.exists()) unitNameGroups += createHashmap(json().fromJsonFile(Array<UnitNameGroup>::class.java, unitNameGroupsFile))

        val questsFile = RulesetFile.Quests.file()
        if (questsFile.exists()) quests += createHashmap(json().fromJsonFile(Array<Quest>::class.java, questsFile))

        val specialistsFile = RulesetFile.Specialists.file()
        if (specialistsFile.exists()) specialists += createHashmap(json().fromJsonFile(Array<Specialist>::class.java, specialistsFile))

        val policiesFile = RulesetFile.Policies.file()
        if (policiesFile.exists()) {
            policyBranches += createHashmap(
                json().fromJsonFile(Array<PolicyBranch>::class.java, policiesFile)
            )
            for (branch in policyBranches.values) {
                // Setup this branch
                branch.requires = ArrayList()
                branch.branch = branch
                for (victoryType in victories.values) {
                    if (victoryType.name !in branch.priorities.keys) {
                        branch.priorities[victoryType.name] = 0
                    }
                }
                policies[branch.name] = branch

                // Append child policies of this branch
                for (policy in branch.policies) {
                    policy.branch = branch
                    policy.originRuleset = name
                    if (policy.requires == null) {
                        policy.requires = arrayListOf(branch.name)
                    }

                    if (policy != branch.policies.last()) {
                        // If mods override a previous policy's location, we don't want that policy to stick around,
                        // because it leads to softlocks on the policy picker screen
                        val conflictingLocationPolicy = policies.values.firstOrNull {
                            it.branch.name == policy.branch.name
                                && it.column == policy.column
                                && it.row == policy.row
                        }
                        if (conflictingLocationPolicy != null)
                            policies.remove(conflictingLocationPolicy.name)
                    }
                    policies[policy.name] = policy

                }

                // Add a finisher
                branch.policies.last().name =
                    branch.name + Policy.branchCompleteSuffix
            }
        }

        val beliefsFile = RulesetFile.Beliefs.file()
        if (beliefsFile.exists())
            beliefs += createHashmap(json().fromJsonFile(Array<Belief>::class.java, beliefsFile))

        val religionsFile = RulesetFile.Religions.file()
        if (religionsFile.exists())
            religions += json().fromJsonFile(Array<String>::class.java, religionsFile).toList()

        val ruinRewardsFile = RulesetFile.Ruins.file()
        if (ruinRewardsFile.exists())
            ruinRewards += createHashmap(json().fromJsonFile(Array<RuinReward>::class.java, ruinRewardsFile))

        val nationsFile = RulesetFile.Nations.file()
        if (nationsFile.exists()) {
            nations += createHashmap(json().fromJsonFile(Array<Nation>::class.java, nationsFile))
            for (nation in nations.values) nation.setTransients()
        }

        val difficultiesFile = RulesetFile.Difficulties.file()
        if (difficultiesFile.exists())
            difficulties += createHashmap(json().fromJsonFile(Array<Difficulty>::class.java, difficultiesFile))

        val globalUniquesFile = RulesetFile.GlobalUniques.file()
        if (globalUniquesFile.exists()) {
            globalUniques = json().fromJsonFile(GlobalUniques::class.java, globalUniquesFile)
            globalUniques.originRuleset = name
        }

        val victoryTypesFile = RulesetFile.VictoryTypes.file()
        if (victoryTypesFile.exists()) {
            victories += createHashmap(json().fromJsonFile(Array<Victory>::class.java, victoryTypesFile))
        }

        val cityStateTypesFile = RulesetFile.CityStateTypes.file()
        if (cityStateTypesFile.exists()) {
            cityStateTypes += createHashmap(json().fromJsonFile(Array<CityStateType>::class.java, cityStateTypesFile))
        }

        val personalitiesFile = RulesetFile.Personalities.file()
        if (personalitiesFile.exists()) {
            personalities += createHashmap(json().fromJsonFile(Array<Personality>::class.java, personalitiesFile))
        }

        val eventsFile = RulesetFile.Events.file()
        if (eventsFile.exists()) {
            events += createHashmap(json().fromJsonFile(Array<Event>::class.java, eventsFile))
        }

        // Tutorials exist per builtin ruleset or mod, but there's also a global file that should always be loaded in a game.
        // Note we can't rely on UncivGame.Current here, so we do the same thing getBuiltinRulesetFileHandle in RulesetCache does.
        // Only load them when not running console mode, and only for base rulesets.
        // (games with extensions should get them from the base, and having them loaded in all extension mods would have the
        // extension as originRuleset in combined rulesets, not to mention wasting some memory).
        if (modOptions.isBaseRuleset && Gdx.files != null) { // we're not running console mode
            val globalTutorialsFile = Gdx.files.internal("jsons").child(RulesetFile.Tutorials.filename)
            if (globalTutorialsFile.exists())
                tutorials += createHashmap(json().fromJsonFile(Array<Tutorial>::class.java, globalTutorialsFile))
        }

        val tutorialsFile = RulesetFile.Tutorials.file()
        if (tutorialsFile.exists())
            tutorials += createHashmap(json().fromJsonFile(Array<Tutorial>::class.java, tutorialsFile))

        // Add objects that might not be present in base ruleset mods, but are required
        if (modOptions.isBaseRuleset) {
            val fallbackRuleset by lazy { RulesetCache.getVanillaRuleset() } // clone at most once
            // This one should be temporary
            if (unitTypes.isEmpty()) {
                unitTypes.putAll(fallbackRuleset.unitTypes)
            }

            // These should be permanent
            if (!ruinRewardsFile.exists())
                ruinRewards.putAll(fallbackRuleset.ruinRewards)

            if (!globalUniquesFile.exists()) {
                globalUniques = fallbackRuleset.globalUniques
            }
            // If we have no victories, add all the default victories
            if (victories.isEmpty()) victories.putAll(fallbackRuleset.victories)

            if (speeds.isEmpty()) speeds.putAll(fallbackRuleset.speeds)
            if (difficulties.isEmpty()) difficulties.putAll(fallbackRuleset.difficulties)

            if (cityStateTypes.isEmpty())
                for (cityStateType in fallbackRuleset.cityStateTypes.values)
                    cityStateTypes[cityStateType.name] = CityStateType().apply {
                        name = cityStateType.name
                        color = cityStateType.color
                        uniques = ArrayList(cityStateType.uniques.filter {
                            UniqueValidator(this@Ruleset).checkUnique(
                                Unique(it),
                                null
                            ).isEmpty()
                        })
                        friendBonusUniques = ArrayList(cityStateType.friendBonusUniques.filter {
                            UniqueValidator(this@Ruleset).checkUnique(
                                Unique(it),
                                null
                            ).isEmpty()
                        })
                        allyBonusUniques = ArrayList(cityStateType.allyBonusUniques.filter {
                            UniqueValidator(this@Ruleset).checkUnique(
                                Unique(it),
                                null
                            ).isEmpty()
                        })
                    }

            updateResourceTransients()
        }
    }

    /** Building costs are unique in that they are dependant on info in the technology part.
     *  This means that if you add a building in a mod, you want it to depend on the original tech values.
     *  Alternatively, if you edit a tech column's building costs, you want it to affect all buildings in that column.
     *  This deals with that
     *  */
    internal fun updateBuildingCosts() {
        for (building in buildings.values) {
            if (building.cost != -1) continue
            if (building.getMatchingUniques(UniqueType.Unbuildable).any { it.modifiers.isEmpty() }) continue
            val column = building.techColumn(this) ?: continue
            building.cost = if (building.type != BuildingType.Building) column.wonderCost else column.buildingCost
        }
    }

    /** Introduced to support UniqueType.ImprovesResources: gives a resource the chance to scan improvements */
    internal fun updateResourceTransients() {
        for (resource in tileResources.values)
            resource.setTransients(this)
    }

    @VisibleForTesting
    /** For use by class TestGame. Use only before triggering the globalUniques.uniqueObjects lazy. */
    fun addGlobalUniques(vararg uniques: String) {
        globalUniques.uniques.addAll(uniques)
    }

    /** Used for displaying a RuleSet's name */
    override fun toString() = when {
        name.isNotEmpty() -> name
        mods.size == 1 && RulesetCache[mods.first()]!!.modOptions.isBaseRuleset -> mods.first()
        else -> "Combined RuleSet ($mods)"
    }

    @Readonly
    fun getSummary(): String {
        val stringList = ArrayList<String>()
        if (modOptions.isBaseRuleset) stringList += "Base Ruleset"
        if (technologies.isNotEmpty()) stringList += "[${technologies.size}] Techs"
        if (nations.isNotEmpty()) stringList += "[${nations.size}] Nations"
        if (units.isNotEmpty()) stringList += "[${units.size}] Units"
        if (buildings.isNotEmpty()) stringList += "[${buildings.size}] Buildings"
        if (tileResources.isNotEmpty()) stringList += "[${tileResources.size}] Resources"
        if (tileImprovements.isNotEmpty()) stringList += "[${tileImprovements.size}] Improvements"
        if (religions.isNotEmpty()) stringList += "[${religions.size}] Religions"
        if (beliefs.isNotEmpty()) stringList += "[${beliefs.size}] Beliefs"
        return stringList.joinToString { it.tr() }
    }

    fun getErrorList(tryFixUnknownUniques: Boolean = false) = RulesetValidator.create(this, tryFixUnknownUniques).getErrorList()
}
