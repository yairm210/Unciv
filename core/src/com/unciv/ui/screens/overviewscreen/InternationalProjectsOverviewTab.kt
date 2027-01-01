package com.unciv.ui.screens.overviewscreen

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.Align
import com.unciv.Constants
import com.unciv.models.InternationalProject
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.unique.Countables
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.translations.tr
import com.unciv.ui.components.extensions.*
import com.unciv.ui.components.input.onClick
import com.unciv.ui.components.widgets.ShadowedLabel
import com.unciv.ui.components.widgets.TabbedPager
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.objectdescriptions.FormattedLineListBuilder
import com.unciv.ui.objectdescriptions.FormattedLineListBuilder.Companion.buildCivilopediaText
import com.unciv.ui.screens.civilopediascreen.MarkupRenderer
import com.unciv.view.CivView
import kotlin.math.min

internal fun hasAvailableInternationalProjects(viewingPlayer: CivView): Boolean =
    viewingPlayer.getCiv().gameInfo.internationalProjects.values.any {
        it.isInternationalProjectAvailable(viewingPlayer.getCiv())
    }

class InternationalProjectsOverviewTab(
    viewingPlayer: CivView,
    overviewScreen: EmpireOverviewScreen
) : EmpireOverviewTab(viewingPlayer, overviewScreen) {

    private val headerTable = Table()
    private val projectsTable = Table()
    private val maxProjectLineWidth = overviewScreen.stage.width - 74f // (5f this + 15f projectsTable + 12f projectTable + 5f for good measure) * 2

    override fun getFixedContent() = headerTable

    override fun activated(index: Int, caption: String, pager: TabbedPager) {
        super.activated(index, caption, pager)
        if (projectsTable.cells.isEmpty)
            updateProjectsTable()
    }

    init {
        headerTable.apply {
            defaults().pad(5f)
            add("International Projects".toLabel(fontSize = Constants.headingFontSize)).padTop(10f).row()
            addSeparator()
        }

        projectsTable.defaults().pad(15f).center()

        defaults().pad(5f)
        top()
        add(projectsTable).growX()
    }

    private fun updateProjectsTable() {
        projectsTable.clear()
        val projects = gameInfo.internationalProjects.values
            .filter { it.isInternationalProjectAvailable(viewingPlayer.getCiv()) }
            .toList()
        if (projects.isEmpty()) {
            projectsTable.add("No international projects in this game.".toLabel()).row()
        } else {
            for (project in projects) {
                val building = viewingPlayer.ruleset.buildings[project.name]
                projectsTable.add(createProjectTable(project, building)).growX().row()
            }
        }
    }

    private fun createProjectTable(project: InternationalProject, building: Building?): Table {
        val projectTable = Table()
        projectTable.defaults().pad(12f)

        // Header row: Icon + Name + Status
        val headerTable = Table()

        val nameLabel = project.name.toLabel(fontSize = Constants.headingFontSize)
        nameLabel.onClick {
            overviewScreen.openCivilopedia(building?.makeLink() ?: "Building/${project.name}")
        }
        headerTable.add(nameLabel).expandX().left()

        val statusText = if (project.isConstructed()) "Completed" else "In Progress"
        val statusLabel = statusText.toLabel(if (project.isConstructed()) Color.LIME else Color.YELLOW)
        headerTable.add(statusLabel).right()

        headerTable.addSeparator(Color.WHITE, height = 2f)

        projectTable.add(headerTable).growX().row()

        // Contributions Breakdown with individual bar charts and notches
        projectTable.add(createContributionsTable(project, building)).growX().padBottom(10f).row()

        projectTable.addSeparator(height = 2f)

        // Rewards / Effects
        if (building != null && building.uniqueObjects.isNotEmpty()) {
            projectTable.add(createRewardsTable(building)).growX().row()
        }

        return projectTable
    }

    private fun extractContributionGoals(building: Building): List<Float> {
        val goals = mutableListOf<Float>()
        for (unique in building.uniqueObjects) {
            for (conditional in unique.modifiers) {
                if (conditional.type == UniqueType.ConditionalInternationalProjectContributionAbove) {
                    val parameter = conditional.params.firstOrNull() ?: continue
                    val amount = Countables.getCountableAmount(
                        parameter,
                        viewingPlayer.getCiv().state
                    ) ?: continue
                    goals.add(amount.toFloat().coerceIn(0f, 100f))
                }
            }
        }
        return goals
    }

    private fun addContributionRow(
        table: Table,
        labelName: String,
        amount: Int,
        color: Color,
        totalCost: Int,
        goals: List<Float>,
        labelColor: Color = Color.WHITE,
        withNotches: Boolean = true
    ) {
        val label = labelName.toLabel(labelColor, hideIcons = true)

        val civRow = Table()
        civRow.defaults().padRight(15f).align(Align.left)
        civRow.add(label).width(160f).left()

        val percentage = if (totalCost > 0) min(1f, amount.toFloat() / totalCost) else 0f
        val barWidth = 320f
        val barHeight = 30f
        val progressBar = ImageGetter.ProgressBar(barWidth, barHeight,  false)
        progressBar.setBackground(ImageGetter.CHARCOAL.cpy().apply { a = 0.9f })
        progressBar.setProgress(color, percentage)
        val shadowedLabel = ShadowedLabel(
            text = "$amount / $totalCost",
            fontSize = Constants.smallerHeadingFontSize,
            labelColor = Color.valueOf("fff0ccff"),  // lighter than Color.TAN.brighten(1f)
            shadowColor = Color(.07f, .07f, .07f, .3f),
            shadowOffset = 1.1f,
            shadowBlurRadius = 1.8f
        )
        progressBar.addActor(shadowedLabel)
        shadowedLabel.center(progressBar)
        shadowedLabel.moveBy(0f, -2.5f)

        // Add notches for contribution goals
        if (withNotches) {
            for (goalPercent in goals) {
                val notch = ImageGetter.getWhiteDot()
                notch.color = Color.GRAY
                val notchWidth = 4f
                val notchHeight = 8f
                notch.setSize(notchWidth, notchHeight)
                val notchX = (goalPercent / 100f) * barWidth - notchWidth / 2f
                notch.setPosition(notchX, barHeight - notchHeight / 2)
                progressBar.addActor(notch)
            }
        }

        civRow.add(progressBar).left().row()
        table.add(civRow).growX().left().row()
    }

    private fun createContributionsTable(project: InternationalProject, building: Building?): Table {
        val contributionsTable = Table()
        contributionsTable.defaults().pad(6f).align(Align.left)

        val totalCost = project.getCost()
        val goals = building?.let { extractContributionGoals(it) } ?: emptyList()

        var sortedContributions = project.contributions.entries.sortedByDescending { it.value }
        if (!project.isConstructed()) sortedContributions = sortedContributions.filter { it.key == viewingPlayer.civID }
        for ((civName, amount) in sortedContributions) {
            val civ = gameInfo.civilizations.firstOrNull { it.civName == civName }
            val civColor = civ?.nation?.getOuterColor() ?: Color.WHITE
            val displayName = civName.tr()
            addContributionRow(contributionsTable, displayName, amount, civColor, totalCost, goals)
        }

        val totalContributions = project.getTotalContributions()
        addContributionRow(contributionsTable, "Total".tr(), totalContributions, Color.WHITE, totalCost, goals, withNotches = false)

        return contributionsTable
    }

    private fun createRewardsTable(building: Building): Table = with(building) {
        val lines = buildCivilopediaText {
            add("Rewards / Effects:", color = "#bfbfbf")
            addUniques(FormattedLineListBuilder.SeparatorType.None)
        }
        MarkupRenderer.render(lines, maxProjectLineWidth) { overviewScreen.openCivilopedia(it) }
    }
}
