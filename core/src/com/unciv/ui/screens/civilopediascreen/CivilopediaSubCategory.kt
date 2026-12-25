package com.unciv.ui.screens.civilopediascreen

import com.unciv.models.ruleset.BeliefType
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.INonPerpetualConstruction
import com.unciv.models.ruleset.Policy
import com.unciv.models.ruleset.Ruleset
import com.unciv.models.ruleset.nation.Nation
import com.unciv.models.ruleset.tech.Era
import com.unciv.models.ruleset.tile.ResourceType
import com.unciv.models.ruleset.tile.TerrainType
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.ruleset.unit.UnitMovementType
import com.unciv.models.ruleset.unit.UnitNameGroup
import com.unciv.models.translations.tr
import kotlin.collections.get

sealed interface CivilopediaSubCategory {
    val sortGroup: Int
    val label: String?

    private class SimpleSubCategory(override val sortGroup: Int, override val label: String) : CivilopediaSubCategory

    private class EraSubCategory(val era: Era) : CivilopediaSubCategory {
        override val sortGroup get() = era.eraNumber
        override val label get() = era.name
    }

    private class BeliefSubCategory(val type: BeliefType) : CivilopediaSubCategory {
        override val sortGroup get() = type.ordinal
        override val label get() = type.name.takeUnless { type == BeliefType.None || type == BeliefType.Any }
    }

    companion object {
        private val tutorials = SimpleSubCategory(-1, "Tutorials")

        private val greatPeople = SimpleSubCategory(1000, "Great People")
        private val religious = SimpleSubCategory(1001, "Religious")
        private val other = SimpleSubCategory(2000, "Other")

        private val civilizations = SimpleSubCategory(0, "Civilizations")
        private val cityStates = SimpleSubCategory(1, "City-States")

        val internationalProject: CivilopediaSubCategory = SimpleSubCategory(999, Building.BuildingType.InternationalProject.text)

        private val normalImprovements = SimpleSubCategory(0, "Tile Improvements")
        private val greatImprovements = SimpleSubCategory(1, "Great Improvement")
        private val actionImprovements = SimpleSubCategory(2, "Action")

        private val beliefTypes = BeliefType.entries.associateWith { type ->
            BeliefSubCategory(type)
        }

        /** This is deliberately not using a `mapOf(literals).mapValues` construct to get the exhaustiveness check of `when` */
        private val resourceTypes = ResourceType.entries.associateWith { type ->
            SimpleSubCategory(type.ordinal, when (type) {
                ResourceType.Luxury -> "Luxury resource"
                ResourceType.Strategic -> "Strategic resource"
                ResourceType.Bonus -> "Bonus resource"
            })
        }

        private val terrainTypes = TerrainType.entries.associateWith { type ->
            SimpleSubCategory(type.ordinal, when (type) {
                TerrainType.Land -> "Land"
                TerrainType.Water -> "Water"
                TerrainType.TerrainFeature -> "Features"
                TerrainType.NaturalWonder -> "Natural Wonders"
            })
        }

        fun byBeliefType(type: BeliefType): CivilopediaSubCategory = beliefTypes.getValue(type)

        fun byConstructionEra(ruleset: Ruleset, construction: INonPerpetualConstruction): CivilopediaSubCategory {
            val era = ruleset.technologies[construction.requiredTech]?.era(ruleset)
            fun isReligiousBuilding() = construction.getMatchingUniques(UniqueType.OnlyAvailable, GameContext.IgnoreConditionals)
                .firstOrNull()?.hasModifier(UniqueType.ConditionalReligionEnabled) == true
            fun isLimitedByOtherThanTech() = construction.hasUnique(UniqueType.Unavailable, GameContext.IgnoreConditionals) ||
                construction.hasUnique(UniqueType.OnlyAvailable, GameContext.IgnoreConditionals)
            return when {
                era != null -> EraSubCategory(era)
                construction.hasUnique(UniqueType.ReligiousUnit) -> religious
                isReligiousBuilding() -> religious
                construction is BaseUnit && construction.isGreatPerson -> greatPeople
                isLimitedByOtherThanTech() -> other
                construction.hasUnique(UniqueType.IndicatesCapital) -> other
                else -> EraSubCategory(ruleset.eras.values.first())
            }
        }

        fun byEra(era: Era?): CivilopediaSubCategory = if (era == null) other else EraSubCategory(era)

        fun byImprovementType(improvement: TileImprovement): CivilopediaSubCategory = when {
            improvement.isGreatImprovement() -> greatImprovements
            improvement.name.startsWith("Cancel ") -> actionImprovements
            improvement.name.startsWith("Remove ") -> actionImprovements
            improvement.name == "Repair" -> actionImprovements
            else -> normalImprovements
        }

        fun byNationType(nation: Nation): CivilopediaSubCategory = when {
            nation.isCityState -> cityStates
            nation.isBarbarian -> other
            else -> civilizations
        }

        fun byPolicyBranch(ruleset: Ruleset, policy: Policy): CivilopediaSubCategory {
            val eraNumber = ruleset.eras[policy.branch.era]?.eraNumber ?: 0
            val index = ruleset.policyBranches.keys.indexOf(policy.branch.name)
            val sort = eraNumber * 10000 + index * 100 + policy.policyBranchType.ordinal
            return SimpleSubCategory(sort, policy.branch.name)
        }

        fun byResourceType(type: ResourceType): CivilopediaSubCategory = resourceTypes.getValue(type)

        fun byTerrainType(type: TerrainType): CivilopediaSubCategory = terrainTypes.getValue(type)

        fun byTutorialCategory(category: String?) : CivilopediaSubCategory {
            if (category == null) return tutorials
            // Build a sort group number based on the first two characters of the category.
            val translatedCategory = category.tr().take(2).lowercase()
            val sort = if (translatedCategory.length < 2) translatedCategory[0].code
            else (translatedCategory[0].code shl 16) + translatedCategory[1].code
            return SimpleSubCategory(sort, category)
        }

        fun byUnitMovementType(unitMovementType: UnitMovementType?, isDomain: Boolean): CivilopediaSubCategory {
            if (unitMovementType == null) return other
            val sort = unitMovementType.ordinal * 2 + if (isDomain) 0 else 1
            return SimpleSubCategory(sort, unitMovementType.name)
        }

        fun byUnitTypes(ruleset: Ruleset, unitTypes: Collection<String>): CivilopediaSubCategory {
            val unitTypeName = unitTypes.firstOrNull() ?: return other
            val index = ruleset.unitTypes.keys.indexOf(unitTypeName)
            return SimpleSubCategory(index, unitTypeName)
        }

        fun forUnitNameGroup(ruleset: Ruleset, group: UnitNameGroup): CivilopediaSubCategory {
            val example = group.getUnits(ruleset).firstOrNull() ?: return other
            return byConstructionEra(ruleset, example)
        }
    }
}
