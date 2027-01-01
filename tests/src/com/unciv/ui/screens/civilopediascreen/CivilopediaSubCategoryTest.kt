package com.unciv.ui.screens.civilopediascreen

import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.Ruleset
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.testing.BaseTestRunner
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class CivilopediaSubCategoryTest {

    /**
     * Regression test for #16410: Civilopedia search crashed with a `NoSuchElementException`
     * when a mod filter was selected (a non-base-ruleset ruleset from [RulesetCache]) and the
     * search box was empty.
     *
     * Such a mod-only ruleset typically has no eras (those are defined in the base ruleset),
     * so [CivilopediaSubCategory.byConstructionEra] hit `ruleset.eras.values.first()` in its
     * `else` branch and threw.
     */
    @Test
    fun byConstructionEraDoesNotCrashOnRulesetWithoutEras() {
        val ruleset = Ruleset()  // empty — simulates a mod-only ruleset with no eras

        val building = Building().apply { name = "TestBuilding" }  // no requiredTech
        val unit = BaseUnit().apply { name = "TestUnit" }          // no requiredTech

        // These should not throw — they fall back to the "other" subcategory
        building.getSubCategory(ruleset)
        unit.getSubCategory(ruleset)
    }
}
