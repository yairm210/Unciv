package com.unciv.models.ruleset

import com.badlogic.gdx.files.FileHandle
import com.unciv.models.ruleset.validation.RulesetErrorSeverity
import com.unciv.testing.BaseTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class DuplicateTechnologyTests {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun loadTechs(vararg columns: List<String>): Ruleset {
        val folder = temporaryFolder.newFolder()
        folder.resolve("Techs.json").writeText(columns.withIndex().joinToString(",", "[", "]") { (index, names) ->
            """{"columnNumber":$index,"era":"Ancient era","techCost":35,"techs":[${
                names.mapIndexed { row, name -> """{"name":"$name","row":${row + 1}}""" }.joinToString(",")
            }]}"""
        })
        return Ruleset().apply {
            name = "DuplicateTechRepro"
            load(FileHandle(folder))
        }
    }

    private fun assertDuplicateReported(mod: Ruleset, asBase: Boolean = false) {
        val validationErrors = mod.getErrorList()
        assertTrue(validationErrors.any {
            it.errorSeverityToReport == RulesetErrorSeverity.Error &&
                it.text == "Technology Duplicate is defined more than once in Techs.json"
        })

        val cachedRulesets = RulesetCache.toMap()
        try {
            val base = Ruleset().apply { name = "Test base"; modOptions.isBaseRuleset = true }
            mod.modOptions.isBaseRuleset = asBase
            RulesetCache[base.name] = base
            RulesetCache[mod.name] = mod
            val (combined, errors) = RulesetCache.checkCombinedModLinks(
                linkedSetOf(mod.name), if (asBase) mod.name else base.name
            )
            assertNull(combined)
            assertTrue(errors.isError())
            assertTrue(errors.single().text.contains("${mod.name} defines duplicate technology names in Techs.json: Duplicate"))
            // Reporting the error must not discard or mutate the original definitions.
            assertEquals(2, mod.techColumns.sumOf { it.techs.size })
            assertEquals(1, mod.technologies.size)
        } finally {
            RulesetCache.clear()
            RulesetCache.putAll(cachedRulesets)
        }
    }

    @Test
    fun duplicateNamesAcrossColumnsAreReported() {
        assertDuplicateReported(loadTechs(listOf("Duplicate"), listOf("Duplicate")))
    }

    @Test
    fun duplicateNamesWithinOneColumnAreReported() {
        assertDuplicateReported(loadTechs(listOf("Duplicate", "Duplicate")))
    }

    @Test
    fun duplicateNamesInBaseRulesetAreReported() {
        assertDuplicateReported(loadTechs(listOf("Duplicate"), listOf("Duplicate")), asBase = true)
    }

    @Test
    fun extensionCanStillOverrideBaseTechnology() {
        val base = loadTechs(listOf("Existing"))
        val mod = loadTechs(listOf("Existing", "New"))
        val combined = Ruleset().apply { add(base); add(mod) }
        assertEquals(setOf("Existing", "New"), combined.technologies.keys)
        assertNotNull(combined.technologies["Existing"])
        assertEquals(2, combined.techColumns.sumOf { it.techs.size })
    }
}
