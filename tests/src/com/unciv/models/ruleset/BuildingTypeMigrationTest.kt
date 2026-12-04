package com.unciv.models.ruleset

import com.badlogic.gdx.files.FileHandle
import com.unciv.models.ruleset.validation.RulesetErrorSeverity
import com.unciv.testing.BaseTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

@RunWith(BaseTestRunner::class)
class BuildingTypeMigrationTest {
    @Test
    fun `legacy building type flags migrate to enum`() {
        val ruleset = loadRulesetWithBuildings(
            """[
                {"name":"Regular Building"},
                {"name":"World Wonder","isWonder":true},
                {"name":"National Wonder","isNationalWonder":true},
                {"name":"International Project","isInternationalProject":true}
            ]"""
        )

        assertEquals(Building.BuildingType.Building, ruleset.buildings["Regular Building"]!!.buildingType)
        assertEquals(Building.BuildingType.Wonder, ruleset.buildings["World Wonder"]!!.buildingType)
        assertEquals(Building.BuildingType.NationalWonder, ruleset.buildings["National Wonder"]!!.buildingType)
        assertEquals(Building.BuildingType.InternationalProject, ruleset.buildings["International Project"]!!.buildingType)
    }

    @Test
    fun `unknown building type falls back to building and warns`() {
        val rulesetName = "Test Ruleset"
        val ruleset = loadRulesetWithBuildings(
            """[{"name":"Unknown Type","buildingType":"International Project","cost":10}]""",
            rulesetName
        )
        val building = ruleset.buildings["Unknown Type"]!!

        assertEquals(Building.BuildingType.Building, building.buildingType)
        assertTrue(building.buildingTypeLoadWarning!!.contains("International Project"))

        val errors = ruleset.getErrorList()
        val warning = errors.singleOrNull { it.text.contains("unknown buildingType") }
        assertTrue(errors.getErrorText(true), warning != null)
        assertTrue(warning!!.text.startsWith("$rulesetName: [Unknown Type]"))
        assertEquals(RulesetErrorSeverity.Warning, warning.errorSeverityToReport)
        assertFalse(errors.any { it.errorSeverityToReport == RulesetErrorSeverity.Error })
    }

    private fun loadRulesetWithBuildings(buildingsJson: String, rulesetName: String = ""): Ruleset {
        val directory = Files.createTempDirectory("building-type-migration").toFile()
        try {
            FileHandle(directory).child("Buildings.json").writeString(buildingsJson, false, "UTF-8")
            return Ruleset().apply {
                name = rulesetName
                load(FileHandle(directory))
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
