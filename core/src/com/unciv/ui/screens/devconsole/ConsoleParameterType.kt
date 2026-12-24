package com.unciv.ui.screens.devconsole

import com.unciv.logic.GameInfo
import com.unciv.logic.civilization.diplomacy.DiplomacyFlags
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.logic.map.mapgenerator.RiverGenerator
import com.unciv.models.UnitActionType
import com.unciv.models.ruleset.tile.TerrainType
import com.unciv.models.ruleset.unique.UniqueParameterType
import com.unciv.models.ruleset.unique.UniqueTarget
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.stats.Stat

@Suppress("EnumEntryName", "unused")

/**
 *  Enum encapsulates knowledge about console command parameter types
 *  - Extensible
 *  - Currently limited to supplying autocomplete possibilities: use [Companion.getOptions]
 *  - Supports multi-type parameters via [Companion.multiOptions]
 */
internal enum class ConsoleParameterType(
    private val getOptions: GameInfo.() -> Iterable<String>,
    val preferquoted: Boolean = false
) {
    none( { emptyList() } ),
    civName( { civilizations.map { it.civID } } ),
    unitName( { ruleset.units.keys } ),
    promotionName( { ruleset.unitPromotions.keys } ),
    improvementName( { ruleset.tileImprovements.keys } ),
    featureName( { ruleset.terrains.values.filter { it.type == TerrainType.TerrainFeature }.map { it.name } } ),
    terrainName( { ruleset.terrains.values.filter { it.type.isBaseTerrain || it.type == TerrainType.NaturalWonder }.map { it.name } } ),
    resourceName( { ruleset.tileResources.keys } ),
    stat( { Stat.names() } ),
    religionName( { religions.keys } ),
    buildingName( { ruleset.buildings.keys } ),
    direction( { RiverGenerator.RiverDirections.names } ),
    policyName( { ruleset.policyBranches.keys + ruleset.policies.keys } ),
    techName( { ruleset.technologies.keys } ),
    cityName( { civilizations.flatMap { civ -> civ.cities.map { it.name } } } ),
    triggeredCivUniqueTemplate( { getTriggeredUniques(UniqueTarget.Triggerable) }, preferquoted = true ),
    triggeredUnitUniqueTemplate( { getTriggeredUniques(UniqueTarget.UnitTriggerable) }, preferquoted = true ),
    difficulty( { ruleset.difficulties.keys } ),
    boolean( { listOf("true", "false") }),
    diplomacyFlag( { DiplomacyFlags.entries.map { it.name } }),
    diplomaticModifier( { DiplomaticModifiers.entries.map { it.name } }),
    newCivName({ ruleset.nations.keys.filterNot { civilizations.any { civ -> civ.nation.name == it } } }),
    tileFilter( { UniqueParameterType.TileFilter.getKnownValuesForAutocomplete(ruleset) }, preferquoted = true),
    gpName( { ruleset.units.values.filter { it.isGreatPerson }.map { it.name } } ),
    quest( { ruleset.quests.keys } ),
    cityState( { civilizations.filter { it.isCityState }.map { it.civID } } ),
    unitAction({ UnitActionType.entries.filter { it != UnitActionType.TriggerUnique }.map { it.name } }),
    ;

    private fun getOptions(console: DevConsolePopup) = console.gameInfo.getOptions()

    companion object {
        fun safeValueOf(name: String): ConsoleParameterType = entries.firstOrNull { it.name == name } ?: none
        fun getOptions(name: String, console: DevConsolePopup) = safeValueOf(name).let { type ->
            if (type.preferquoted) type.getOptions(console).map { CliInput(it, CliInput.Method.Quoted) }
            else type.getOptions(console).map { CliInput(it) }
        }
        fun multiOptions(name: String, console: DevConsolePopup) = name.split('|').flatMap { getOptions(it, console) }

        private fun getTriggeredUniques(target: UniqueTarget) =
            // Not canAcceptUniqueTarget, we want to separate civ/unit triggerables
            UniqueType.entries.asSequence()
                .filter { target in it.targetTypes }
                .filterNot { it.getDeprecationAnnotation()?.level == DeprecationLevel.ERROR }
                .map { it.text }
                .asIterable()
    }
}
