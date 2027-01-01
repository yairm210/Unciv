package com.unciv.ui.screens.cityscreen

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.utils.Align
import com.unciv.Constants
import com.unciv.models.UncivSound
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.Building.BuildingType
import com.unciv.models.ruleset.IConstruction
import com.unciv.models.ruleset.INonPerpetualConstruction
import com.unciv.models.ruleset.PerpetualConstruction
import com.unciv.models.ruleset.RejectionReason
import com.unciv.models.ruleset.RejectionReasonType
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.stats.Stat
import com.unciv.models.translations.tr
import com.unciv.ui.audio.SoundPlayer
import com.unciv.ui.components.UncivTooltip.Companion.addTooltip
import com.unciv.ui.components.extensions.addBorder
import com.unciv.ui.components.extensions.addCell
import com.unciv.ui.components.extensions.addSeparator
import com.unciv.ui.components.extensions.brighten
import com.unciv.ui.components.extensions.darken
import com.unciv.ui.components.extensions.getConsumesAmountString
import com.unciv.ui.components.extensions.getTurnsToConstructionString
import com.unciv.ui.components.extensions.packIfNeeded
import com.unciv.ui.components.extensions.setEnabled
import com.unciv.ui.components.extensions.surroundWithCircle
import com.unciv.ui.components.extensions.toLabel
import com.unciv.ui.components.extensions.toTextButton
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.components.input.KeyboardBinding
import com.unciv.ui.components.input.keyShortcuts
import com.unciv.ui.components.input.onActivation
import com.unciv.ui.components.input.onClick
import com.unciv.ui.components.widgets.ColorMarkupLabel
import com.unciv.ui.components.widgets.ExpanderTab
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.popups.AnimatedMenuPopup.Companion.addContextMenu
import com.unciv.ui.popups.AnimatedMenuPopup.Companion.adjustContextMenuIndicators
import com.unciv.ui.popups.CityScreenConstructionMenu
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.utils.Concurrency
import com.unciv.utils.launchOnGLThread
import kotlin.math.max
import kotlin.math.min
import com.unciv.ui.components.widgets.AutoScrollPane as ScrollPane

private class ConstructionButtonDTO(
    val construction: IConstruction,
    val buttonText: String,
    val resourcesRequired: HashMap<String, Int>? = null,
    val rejectionReason: RejectionReason? = null)

/**
 * Manager to hold and coordinate two widgets for the city screen left side:
 * - Construction queue with the buy button.
 *   The queue is scrollable, limited to one third of the stage height.
 * - Available constructions display, scrolling, grouped with expanders and therefore of dynamic height.
 */
class CityConstructionsTable(private val cityScreen: CityScreen) {
    /* -1 = Nothing, >= 0 queue entry (0 = current construction) */
    var selectedQueueEntry = -1 // None

    private val cityView get() = cityScreen.cityView
    private val settings get() = cityScreen.game.settings

    private val upperTable = Table(BaseScreen.skin)
    private val constructionsQueueScrollPane: ScrollPane
    private val constructionsQueueTable = Table()
    private val queueExpander: ExpanderTab
    private val buttonsTable = Table()
    private val buyButtonFactory = BuyButtonFactory(cityScreen)

    private val lowerTable = Table()
    private val availableConstructionsScrollPane: ScrollPane
    private val availableConstructionsTable = Table()
    private val lowerTableScrollCell: Cell<ScrollPane>

    private val pad = 10f
    private val miniQueueHeight = 54f
    private val posFromEdge = CityScreen.posFromEdge
    private val stageHeight = cityScreen.stage.height

    private val highlightColor = Color.GREEN.darken(0.4f)

    /** Gets or sets visibility of [both widgets][CityConstructionsTable] */
    var isVisible: Boolean
        get() = upperTable.isVisible
        set(value) {
            upperTable.isVisible = value
            lowerTable.isVisible = value
        }

    init {
        constructionsQueueScrollPane = ScrollPane(constructionsQueueTable.addBorder(2f, Color.WHITE))
        constructionsQueueScrollPane.setOverscroll(false, false)
        constructionsQueueTable.background = BaseScreen.skinStrings.getUiBackground(
            "CityScreen/CityConstructionTable/ConstructionsQueueTable",
            tintColor = ImageGetter.CHARCOAL
        )
        queueExpander = ExpanderTab(
            "Construction queue",
            onChange = { cityScreen.updateAsync() },
            defaultPad = 0f,
            // keep lowerTable at fixed position
            startsOutOpened = false,
            expanderHeight = miniQueueHeight
        )

        upperTable.defaults().left().top()

        // The construction queue is collapsed by default, so there's more vertical space for the
        // available-constructions-table. When the user decides to expand the
        // queue, we can use the majority of available vertical space (3/4 of stage height)!
        // Landscape on Android benefits most from this UX/UI optimization.
        // Effectively, the available-construction-table takes almost all available vertical space
        // by default, and by expancing the construction queue, the user changes precedence to the
        // construction queue.
        upperTable.add(constructionsQueueScrollPane).padBottom(pad).maxHeight(stageHeight*3/4).row()
        upperTable.add(buttonsTable)
            .height("".toTextButton().height) // constant height in order to not let the lowerTable jump
            .padBottom(pad).row()

        availableConstructionsScrollPane = ScrollPane(availableConstructionsTable.addBorder(2f, Color.WHITE))
        availableConstructionsScrollPane.setOverscroll(false, false)
        availableConstructionsTable.background = BaseScreen.skinStrings.getUiBackground(
            "CityScreen/CityConstructionTable/AvailableConstructionsTable",
            tintColor = ImageGetter.CHARCOAL
        )
        lowerTableScrollCell = lowerTable.add(availableConstructionsScrollPane).bottom()
        lowerTable.row()
    }

    /** Forces layout calculation and returns the upper Table's (construction queue) width */
    fun getUpperWidth() = upperTable.packIfNeeded().width
    /** Forces layout calculation and returns the lower Table's (available constructions) width
     *  - or - the upper Table's width, whichever is greater (in case the former only contains "Loading...")
     */
    fun getLowerWidth() = max(lowerTable.packIfNeeded().width, getUpperWidth())

    fun addActorsToStage() {
        cityScreen.stage.addActor(upperTable)
        cityScreen.stage.addActor(lowerTable)
        lowerTable.setPosition(posFromEdge, posFromEdge, Align.bottomLeft)
    }

    fun update(selectedConstruction: IConstruction?) {
        updateQueueAndButtons(selectedConstruction)
        updateAvailableConstructions()
    }

    private fun updateQueueAndButtons(construction: IConstruction?) {
        updateButtons(construction)
        updateConstructionQueue()
        upperTable.pack()
        // Need to reposition when height changes as setPosition's alignment does not persist, it's just a readability shortcut to calculate bottomLeft
        upperTable.setPosition(posFromEdge, stageHeight - posFromEdge, Align.topLeft)
        lowerTableScrollCell.maxHeight(
            (stageHeight - upperTable.height - 2 * posFromEdge).coerceAtLeast(20f)
        )
        constructionsQueueTable.adjustContextMenuIndicators()
    }

    private fun updateButtons(construction: IConstruction?) {
        if (!cityScreen.canChangeState) return
        /** [UniqueType.MayBuyConstructionsInPuppets] support - we need a buy button for civs that could buy items in puppets */
        if (cityView.isPuppet() && !cityView.hasMatchingUnique(UniqueType.MayBuyConstructionsInPuppets)) return
        buttonsTable.clear()

        for (button in buyButtonFactory.getBuyButtons(construction)) {
            buttonsTable.add(button).width(120f).padRight(10f)
        }
        // priority buttons and remove button
        val queue = cityView.constructions.constructionQueue
        if (selectedQueueEntry in queue.indices && queue.size > 1) {
            val constructionName = queue[selectedQueueEntry]

            val raiseButton = getRaisePriorityButton(selectedQueueEntry, constructionName)
            raiseButton.setEnabled(cityScreen.canCityBeChanged() && selectedQueueEntry > 0)
            buttonsTable.add(raiseButton).padRight(5f)

            val lowerButton = getLowerPriorityButton(selectedQueueEntry, constructionName)
            lowerButton.setEnabled(selectedQueueEntry != queue.lastIndex && cityScreen.canCityBeChanged())
            buttonsTable.add(lowerButton).padRight(5f)

            if (cityScreen.canCityBeChanged() && !queueExpander.isOpen && selectedQueueEntry in 1..4)
                buttonsTable.add(getRemoveFromQueueButton(selectedQueueEntry)).padLeft(10f)
        }
    }

    private fun updateConstructionQueue() {
        val queueScrollY = constructionsQueueScrollPane.scrollY
        constructionsQueueTable.clear()

        val cityConstructions = cityView.constructions
        val queue = cityConstructions.constructionQueue // Read once: the whole refresh, entries included, works on this snapshot
        val currentConstruction = queue.firstOrNull() ?: ""

        constructionsQueueTable.defaults().pad(0f)
        constructionsQueueTable.add(getHeader("Current construction")).fillX()

        constructionsQueueTable.addSeparator()

        if (currentConstruction != "")
            constructionsQueueTable.add(getQueueEntry(queue, 0, currentConstruction))
                    .expandX().fillX().row()
        else
            constructionsQueueTable.add("Pick a construction".toLabel()).height(50f).pad(2f).row()

        if (settings.hintCityProduction && !settings.autoAssignCityProduction) {
            val hintConstruction = cityConstructions.getHintNextConstruction()
            if (hintConstruction != null && hintConstruction.name != currentConstruction) {
                val label = "Suggestion: [$hintConstruction]".toLabel().apply { setAlignment(Align.center) }
                constructionsQueueTable.add(label).pad(4f).growX().row()
                label.onClick {
                    addConstructionToQueue(hintConstruction)
                    cityScreen.updateAsync()
                }
            }
        }

        // always show queue expander, even when empty, in order to keep lowerTable at constant position
        queueExpander.innerTable.clear()
        queueExpander.headerContent.clear()
        queueExpander.isHeaderIconVisible = queue.size >= 2
        queueExpander.header.pad(0f)
        queueExpander.setText("Construction queue".tr())
        queue.forEachIndexed { i, constructionName ->
            // The first entry is already displayed as "Current construction"
            if (i != 0) {
                queueExpander.innerTable.add(getQueueEntry(queue, i, constructionName))
                    .expandX().fillX().row()
                if (i != queue.lastIndex) {
                    queueExpander.innerTable.addSeparator()
                }
            }
        }
        if (!queueExpander.isOpen) {
            updateQueuePreview(queue)
        }
        constructionsQueueTable.add(queueExpander).fillX().pad(2f)

        constructionsQueueScrollPane.layout()
        constructionsQueueScrollPane.scrollY = queueScrollY
        constructionsQueueScrollPane.updateVisualScroll()
    }

    private fun updateQueuePreview(queue: List<String>) {
        queueExpander.header.pad(-5f, 0f, -5f, 0f)
        val title = when(queue.size) {
            in 0..1 -> "Queue empty".tr()
            in 2..4 -> "Queue".tr()
            else -> ""
        }
        queueExpander.setText(title)
        queue.forEachIndexed { i, constructionName ->
            if (i in 1..3) {
                val color = if (selectedQueueEntry == i) highlightColor else BaseScreen.skinStrings.skinConfig.baseColor
                val image = ImageGetter.getConstructionPortrait(constructionName, 40f).surroundWithCircle(miniQueueHeight, false, color)
                image.addListener(object: ClickListener() {
                    // Calling event.stop() to prevent click propagation to the parent,
                    // the expander header.
                    // We are using touchDown and touchUp here, because event.stop()
                    // won't work on the click() callback alone. This is because a click consists
                    // of both a touch down and touch up.
                    override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
                        event.stop()
                        return super.touchDown(event, x, y, pointer, button)
                    }
                    override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
                        cityScreen.selectConstruction(constructionName)
                        selectedQueueEntry = i
                        cityScreen.updateAsync()
                        event.stop()
                        super.touchUp(event, x, y, pointer, button)
                    }
                })
                queueExpander.headerContent.add(image)
            }
            if (i == 4) {
                queueExpander.headerContent.add("(+{${queue.size - i}})".toLabel())
            }
        }
    }

    private fun getConstructionButtonDTOs(): ArrayList<ConstructionButtonDTO> {
        val constructionButtonDTOList = ArrayList<ConstructionButtonDTO>()

        val cityConstructions = cityView.constructions
        // Read once: this list is built on a background thread while the queue can still be edited, and every entry is checked against it
        val queue = cityConstructions.constructionQueue

        val constructionsSequence = cityView.getRuleset().units.values.asSequence() +
                cityView.getRuleset().buildings.values.asSequence()

        cityView.updateTileStats() // only once
        for (entry in constructionsSequence.filter { cityConstructions.shouldBeDisplayed(it, queue) }) {

            val useStoredProduction = entry is Building || entry.name !in queue

            // this is susceptible to comodification since ANY change in unique sources - for example a new building -
            //   can cause comodification change
            // This is however rare enough and short enough in duration that a second run will work
            val buttonText = try {
                cityConstructions.getTurnsToConstructionString(entry, useStoredProduction).trim()
            } catch (_: Exception){
                cityConstructions.getTurnsToConstructionString(entry, useStoredProduction).trim()
            }

            val resourcesRequired = cityView.getResourceRequirementsPerTurn(entry)
            val mostImportantRejection =
                    cityConstructions.getRejectionReasons(entry, queue)
                        .filter { it.isImportantRejection() }
                        .minByOrNull { it.getRejectionPrecedence() }

            constructionButtonDTOList.add(
                ConstructionButtonDTO(
                    entry,
                    buttonText,
                    if (resourcesRequired.isEmpty()) null else resourcesRequired,
                    mostImportantRejection
                )
            )
        }

        for (specialConstruction in PerpetualConstruction.perpetualConstructionsMap.values
                .filter { cityConstructions.shouldBeDisplayed(it) }
        ) {
            constructionButtonDTOList.add(
                ConstructionButtonDTO(
                    specialConstruction,
                    "Produce [${specialConstruction.name}]".tr() + " " + cityView.getProductionTooltip(specialConstruction).trim()
                )
            )
        }

        return constructionButtonDTOList
    }

    private fun updateAvailableConstructions() {
        val constructionsScrollY = availableConstructionsScrollPane.scrollY

        if (!availableConstructionsTable.hasChildren()) { //
            availableConstructionsTable.add(Constants.loading.toLabel()).pad(10f)
        }

        Concurrency.run("Construction info gathering - ${cityView.name}") {
            // Since this can be a heavy operation and leads to many ANRs on older phones we put the metadata-gathering in another thread.
            val constructionButtonDTOList = getConstructionButtonDTOs()
            launchOnGLThread {
                val units = ArrayList<Table>()
                val buildableWonders = ArrayList<Table>()
                val buildableNationalWonders = ArrayList<Table>()
                val buildableBuildings = ArrayList<Table>()
                val buildableInternationalProjects = ArrayList<Table>()
                val specialConstructions = ArrayList<Table>()
                val blacklisted = ArrayList<Table>()
                val disabledAutoAssignConstructions: Set<String> = cityView.getDisabledConstructions()

                var maxButtonWidth = constructionsQueueTable.width
                for (dto in constructionButtonDTOList) {

                    /** filter out showing buildings that have RequiresBuildingInThisCity
                     * rejection (eg requiredBuilding entry) which are buildable.
                     * The rejection for RequiresBuildingInThisCity isn't yielded if
                     * the prerequisite is in the queue
                     */
                    if (dto.construction is Building
                            && dto.rejectionReason?.type == RejectionReasonType.RequiresBuildingInThisCity
                            && constructionButtonDTOList.any {
                                (it.construction is Building) && (it.construction.name == dto.construction.requiredBuilding
                                        || it.construction.replaces == dto.construction.requiredBuilding
                                        || it.construction.hasTagUnique(dto.construction.requiredBuilding!!, cityView.getState()))
                            })
                        continue

                    val constructionButton = getConstructionButton(dto)
                    if (dto.construction.name in disabledAutoAssignConstructions)
                        blacklisted.add(constructionButton)
                    else when (dto.construction) {
                        is BaseUnit -> units.add(constructionButton)
                        is Building -> {
                            when {
                                dto.construction.type == BuildingType.Wonder -> buildableWonders += constructionButton
                                dto.construction.type == BuildingType.NationalWonder -> buildableNationalWonders += constructionButton
                                dto.construction.type == BuildingType.InternationalProject -> buildableInternationalProjects += constructionButton
                                else -> buildableBuildings += constructionButton
                            }
                        }
                        is PerpetualConstruction -> specialConstructions.add(constructionButton)
                    }
                    maxButtonWidth = max(maxButtonWidth, constructionButton.packIfNeeded().width)
                }

                availableConstructionsTable.apply {
                    clear()
                    defaults().left().bottom()
                    addCategory("Units", units, maxButtonWidth, KeyboardBinding.BuildUnits)
                    addCategory("Buildings", buildableBuildings, maxButtonWidth, KeyboardBinding.BuildBuildings)
                    addCategory("Wonders", buildableWonders, maxButtonWidth, KeyboardBinding.BuildWonders)
                    addCategory("National Wonders", buildableNationalWonders, maxButtonWidth, KeyboardBinding.BuildNationalWonders)
                    addCategory("International Projects", buildableInternationalProjects, maxButtonWidth, KeyboardBinding.BuildInternationalProjects)
                    addCategory("Other", specialConstructions, maxButtonWidth, KeyboardBinding.BuildOther)
                    addCategory("Disabled", blacklisted, maxButtonWidth, KeyboardBinding.BuildDisabled, startsOutOpened = false)
                    pack()
                }

                availableConstructionsScrollPane.apply {
                    setSize(maxButtonWidth, min(availableConstructionsTable.prefHeight, lowerTableScrollCell.maxHeight))
                    layout()
                    scrollY = constructionsScrollY
                    updateVisualScroll()
                }
                lowerTable.pack()
                availableConstructionsTable.adjustContextMenuIndicators()
            }
        }
    }

    private fun getQueueEntry(queue: List<String>, constructionQueueIndex: Int, constructionName: String): Table {
        val cityConstructions = cityView.constructions

        val table = Table()
        table.align(Align.left).pad(5f)
        highlightQueueEntry(table, constructionQueueIndex == selectedQueueEntry)

        val construction = cityConstructions.getConstruction(constructionName)
        val isFirstConstructionOfItsKind = cityConstructions.isFirstConstructionOfItsKind(queue, constructionQueueIndex, constructionName)

        var text = constructionName.tr(true) +
                if (constructionName in PerpetualConstruction.perpetualConstructionsMap) "\n" + Fonts.infinity
                else cityConstructions.getTurnsToConstructionString(construction, isFirstConstructionOfItsKind)

        val constructionResource = cityView.getResourceRequirementsPerTurn(construction)
        for ((resourceName, amount) in constructionResource) {
            val resource = cityView.getRuleset().tileResources[resourceName] ?: continue
            text += "\n" + resourceName.getConsumesAmountString(amount, resource.isStockpiled).tr()
        }

        table.defaults().pad(2f).minWidth(40f)
        if (isFirstConstructionOfItsKind) table.add(getProgressBar(constructionName)).minWidth(5f)
        else table.add().minWidth(5f)
        table.add(ImageGetter.getConstructionPortrait(constructionName, 40f)).padRight(10f)
        table.add(text.toLabel()).expandX().fillX().left()

        if (queueExpander.isOpen) {
            if (constructionQueueIndex > 0 && cityScreen.canCityBeChanged()){
                table.add(getRaisePriorityButton(constructionQueueIndex, constructionName)).right()}
            else table.add().right()
            if (constructionQueueIndex != queue.lastIndex && cityScreen.canCityBeChanged())
                table.add(getLowerPriorityButton(constructionQueueIndex, constructionName)).right()
            else table.add().right()
        }

        if (cityScreen.canCityBeChanged()) table.add(getRemoveFromQueueButton(constructionQueueIndex)).right()
        else table.add().right()

        table.touchable = Touchable.enabled

        table.onClick { selectQueueEntry(constructionQueueIndex) }
        if (cityScreen.canCityBeChanged()) {
            table.addContextMenu {
                selectQueueEntry(constructionQueueIndex) {
                    CityScreenConstructionMenu(cityScreen.stage, table, cityView, construction) {
                        cityView.tryReassignPopulation()
                        cityScreen.updateAsync()
                    }
                }
            }
        }

        return table
    }

    private fun <T> selectQueueEntry(constructionQueueIndex: Int, onBeforeUpdate: () -> T): T {
        if (constructionQueueIndex in cityView.constructions.constructionQueue.indices) {
            cityScreen.selectConstructionFromQueue(constructionQueueIndex)
            selectedQueueEntry = constructionQueueIndex
        } else {
            cityScreen.clearSelection()
            selectedQueueEntry = -1
        }
        val result = onBeforeUpdate()
        cityScreen.updateAsync()  // Not before CityScreenConstructionMenu or table will have no parent to get stage coords
        ensureQueueEntryVisible()
        return result
    }
    private fun selectQueueEntry(constructionQueueIndex: Int) = selectQueueEntry(constructionQueueIndex) {}

    private fun highlightQueueEntry(queueEntry: Table, highlight: Boolean) {
        queueEntry.background =
            if (highlight)
                BaseScreen.skinStrings.getUiBackground(
                    "CityScreen/CityConstructionTable/QueueEntrySelected",
                    tintColor = highlightColor
                )
            else
                BaseScreen.skinStrings.getUiBackground(
                    "CityScreen/CityConstructionTable/QueueEntry",
                    tintColor = ImageGetter.CHARCOAL
                )
    }

    private fun getProgressBar(constructionName: String): Group {
        val cityConstructions = cityView.constructions
        val construction = cityConstructions.getConstruction(constructionName)
        if (construction is PerpetualConstruction) return Table()
        if (cityConstructions.getWorkDone(constructionName) == 0) return Table()

        val constructionPercentage = cityConstructions.getWorkDone(constructionName) /
                cityView.getConstructionProductionCost(construction as INonPerpetualConstruction).toFloat()
        return ImageGetter.getProgressBarVertical(2f, 30f, constructionPercentage,
                Color.BROWN.brighten(0.5f), Color.WHITE)
    }

    private fun getConstructionButton(constructionButtonDTO: ConstructionButtonDTO): Table {
        val construction = constructionButtonDTO.construction
        val pickConstructionButton = Table().apply {
            isTransform = false
            align(Align.left).pad(5f)
            touchable = Touchable.enabled
        }

        highlightConstructionButton(pickConstructionButton, !isSelectedQueueEntry() && cityScreen.selectedConstruction == construction)

        val icon = ImageGetter.getConstructionPortrait(construction.name, 40f)
        pickConstructionButton.add(getProgressBar(construction.name)).padRight(5f)
        pickConstructionButton.add(icon).padRight(10f)

        val constructionTable = Table().apply { isTransform = false }
        val resourceTable = Table().apply { isTransform = false }

        val textColor = if (constructionButtonDTO.rejectionReason == null) Color.WHITE else Color.RED

        val statIcons = if (construction is Building)
            " " + Stat.entries.filter { cityView.isStatRelated(it, construction) }.map { it.character }.joinToString("")
        else ""

        val constructionNameText = "${construction.name.tr(hideIcons = true)}$statIcons"

        constructionTable.add(constructionNameText.toLabel(fontColor = textColor, hideIcons = true).apply { wrap=true })
            .width(cityScreen.stage.width/5).expandX().left().row()

        resourceTable.add(constructionButtonDTO.buttonText.toLabel()).expandX().left()
        if (constructionButtonDTO.resourcesRequired != null) {
            for ((resource, amount) in constructionButtonDTO.resourcesRequired) {
                val color = if (constructionButtonDTO.rejectionReason?.type == RejectionReasonType.ConsumesResources)
                    Color.RED else Color.WHITE
                resourceTable.add(amount.tr().toLabel(fontColor = color)).expandX().left().padLeft(5f)
                resourceTable.add(ImageGetter.getResourcePortrait(resource, 15f)).padBottom(1f)
            }
        }
        for ((resourceName, amount) in cityView.getStockpiledResourceRequirements(constructionButtonDTO.construction)) {
            val color = if (constructionButtonDTO.rejectionReason?.type == RejectionReasonType.ConsumesResources)
                Color.RED else Color.WHITE
            resourceTable.add(ColorMarkupLabel(amount.toString(), color)).expandX().left().padLeft(5f)
            resourceTable.add(ImageGetter.getResourcePortrait(resourceName, 15f)).padBottom(1f)
        }
        constructionTable.add(resourceTable).expandX().left()

        pickConstructionButton.add(constructionTable).expandX().left()

        if (!cannotAddConstructionToQueue(construction)) {
            val addToQueueButton = ImageGetter.getImage("OtherIcons/New")
                .apply { color = ImageGetter.CHARCOAL }.surroundWithCircle(40f)
            addToQueueButton.onClick(UncivSound.Silent) {
                // Since the pickConstructionButton.onClick adds the construction if it's selected,
                // this effectively adds the construction even if it's unselected
                cityScreen.selectConstruction(construction)
            }
            pickConstructionButton.add(addToQueueButton)
        }
        pickConstructionButton.row()

        // no rejection reason means we can build it!
        if (constructionButtonDTO.rejectionReason != null) {
            pickConstructionButton.color.a = 0.9f
            icon.color.a = 0.5f
            if (constructionButtonDTO.rejectionReason.type != RejectionReasonType.ConsumesResources) {
                pickConstructionButton.add(
                    ColorMarkupLabel(constructionButtonDTO.rejectionReason.errorMessage, Color.RED)
                        .apply { wrap = true })
                    .colspan(pickConstructionButton.columns)
                    .width(cityScreen.stage.width/4).fillX().left().padTop(2f)
            }
        }

        pickConstructionButton.onClick {
            if (cityScreen.selectedConstruction == construction) {
                addConstructionToQueue(construction)
            } else {
                cityScreen.selectConstruction(construction)
                highlightConstructionButton(pickConstructionButton, true, true)  // without, will highlight but with visible delay
            }
            selectedQueueEntry = -1
            cityScreen.updateAsync()
        }

        if (!cityScreen.canCityBeChanged()) return pickConstructionButton

        pickConstructionButton.addContextMenu {
            if (cityScreen.selectedConstruction != construction) {
                // Ensure context is visible
                cityScreen.selectConstruction(construction)
                highlightConstructionButton(pickConstructionButton, true, true)
                cityScreen.updateWithoutConstructionAndMap()
            }
            CityScreenConstructionMenu(cityScreen.stage, pickConstructionButton, cityView, construction) {
                cityView.tryReassignPopulation()
                cityScreen.updateAsync()
            }
        }
        return pickConstructionButton
    }

    private fun highlightConstructionButton(
        pickConstructionButton: Table,
        highlight: Boolean,
        clearOthers: Boolean = false
    ) {
        val unselected by lazy {
            // Lazy because possibly not needed (highlight true, clearOthers false) and slightly costly
            BaseScreen.skinStrings.getUiBackground(
                "CityScreen/CityConstructionTable/PickConstructionButton",
                tintColor = ImageGetter.CHARCOAL
            )
        }

        pickConstructionButton.background =
            if (highlight)
                BaseScreen.skinStrings.getUiBackground(
                    "CityScreen/CityConstructionTable/PickConstructionButtonSelected",
                    tintColor = highlightColor
                )
            else unselected

        if (!clearOthers) return
        // Using knowledge about Widget hierarchy - Making the Buttons their own class might be a better design.
        for (categoryExpander in availableConstructionsTable.children.filterIsInstance<ExpanderTab>()) {
            if (!categoryExpander.isOpen) continue
            for (button in categoryExpander.innerTable.children.filterIsInstance<Table>()) {
                if (button == pickConstructionButton) continue
                button.background = unselected
            }
        }

        if (!isSelectedQueueEntry()) return
        // Same as above but worse - both buttons and headers are typed `Table`
        for (button in constructionsQueueTable.children.filterIsInstance<Table>()) {
            if (button.children.size == 1) continue // Skip headers, they only have 1 Label
            highlightQueueEntry(button, false)
        }
        selectedQueueEntry = -1
    }

    private fun isSelectedQueueEntry(): Boolean = selectedQueueEntry >= 0

    private fun cannotAddConstructionToQueue(construction: IConstruction): Boolean {
        val cityConstructions = cityView.constructions
        val queue = cityConstructions.constructionQueue // Read once for all the checks
        return !cityScreen.canChangeState
                || cityView.isPuppet()
                || !cityConstructions.canAddToQueue(construction, queue)
                || construction is PerpetualConstruction && construction.name in queue
    }

    private fun addConstructionToQueue(construction: IConstruction) {
        // Some evil person decided to double tap real fast - #4977
        if (cannotAddConstructionToQueue(construction))
            return

        // UniqueType.CreatesOneImprovement support - don't add yet, postpone until target tile for the improvement is selected
        if (construction is Building && construction.hasCreateOneImprovementUnique()) {
            cityScreen.startPickTileForCreatesOneImprovement(construction, Stat.Gold, false)
            return
        }
        cityScreen.stopPickTileForCreatesOneImprovement()

        SoundPlayer.play(getConstructionSound(construction))

        cityView.tryAddToQueue(construction.name)
        if (!cityView.constructions.shouldBeDisplayed(construction)) // For buildings - unlike units which can be queued multiple times
            cityScreen.clearSelection()
        if (cityView.constructions.constructionQueue.first() == construction.name)
            cityView.tryReassignPopulation()
        settings.addCompletedTutorialTask("Pick construction")
    }

    private fun getConstructionSound(construction: IConstruction): UncivSound {
        return when(construction) {
            is Building -> UncivSound.Construction
            is BaseUnit -> UncivSound.Promote
            PerpetualConstruction.Gold -> UncivSound.Coin
            PerpetualConstruction.Science -> UncivSound.Paper
            PerpetualConstruction.Culture -> UncivSound.Policy
            PerpetualConstruction.Faith -> UncivSound.Choir
            else -> UncivSound.Click
        }
    }

    private fun getMovePriorityButton(
        arrowDirection: Int,
        binding: KeyboardBinding,
        constructionQueueIndex: Int,
        name: String,
        movePriority: (Int) -> Int?
    ): Table {
        val button = Table()
        button.add(ImageGetter.getArrowImage(arrowDirection).apply { color = ImageGetter.CHARCOAL }.surroundWithCircle(40f))
        button.touchable = Touchable.enabled
        // Don't bind the queue reordering keys here - those should affect only the selected entry, not all of them
        button.onActivation {
            button.touchable = Touchable.disabled
            selectedQueueEntry = movePriority(constructionQueueIndex) ?: return@onActivation
            // Selection display may need to update as I can click the button of a non-selected entry.
            cityScreen.selectConstruction(name)
            cityView.tryReassignPopulation()
            cityScreen.updateAsync()
            //cityScreen.updateWithoutConstructionAndMap()
            updateQueueAndButtons(cityScreen.selectedConstruction)
            ensureQueueEntryVisible()  // Not passing current button info - already outdated, our parent is already removed from the stage hierarchy and replaced
        }
        if (selectedQueueEntry == constructionQueueIndex) {
            button.keyShortcuts.add(binding)  // This binds without automatic tooltip
            button.addTooltip(binding)
        }
        return button
    }

    private fun getRaisePriorityButton(constructionQueueIndex: Int, name: String) =
        getMovePriorityButton(Align.top, KeyboardBinding.RaisePriority, constructionQueueIndex, name, cityView::tryRaisePriority)

    private fun getLowerPriorityButton(constructionQueueIndex: Int, name: String) =
        getMovePriorityButton(Align.bottom, KeyboardBinding.LowerPriority, constructionQueueIndex, name, cityView::tryLowerPriority)

    private fun getRemoveFromQueueButton(constructionQueueIndex: Int): Table {
        val tab = Table()
        tab.add(ImageGetter.getImage("OtherIcons/Stop").surroundWithCircle(40f))
        tab.touchable = Touchable.enabled
        tab.onClick {
            tab.touchable = Touchable.disabled
            Concurrency.run {
                val success = cityView.tryRemoveFromQueue(constructionQueueIndex, false)
                if (!success) {
                    Concurrency.runOnGLThread { cityScreen.updateAsync() }
                    return@run
                }
                cityView.tryReassignPopulation()
                Concurrency.runOnGLThread {
                    cityScreen.clearSelection()
                    // Select next entry in list if available.
                    // If the last one was deleted, select the new last one.
                    selectQueueEntry(constructionQueueIndex.coerceAtMost(cityView.constructions.constructionQueue.lastIndex)) { }
                }
            }
        }
        return tab
    }

    private fun getHeader(title: String): Table {
        return Table()
                .background(
                    BaseScreen.skinStrings.getUiBackground(
                        "CityScreen/CityConstructionTable/Header",
                        tintColor = BaseScreen.skinStrings.skinConfig.baseColor
                    )
                )
                .addCell(title.toLabel(fontSize = Constants.headingFontSize))
                .pad(4f)
    }

    private fun ensureQueueEntryVisible() {
        getSelectedQueueButton()?.let {
            constructionsQueueScrollPane.scrollTo(2f, it.y, it.width, it.height, true, true)
        }
    }

    /** The queue widgets can be out of sync with the construction queue when this is called:
     *  [selectQueueEntry] triggers the *asynchronous* [CityScreen.updateAsync] and then scrolls to the
     *  selected entry, so the cells read here are still the ones of the previous layout - and they are
     *  not even guaranteed to exist, as this table is only populated by [updateConstructionQueue].
     *  Therefore: check the bounds instead of indexing blindly, a missing button simply means no scrolling. */
    private fun getSelectedQueueButton(): Actor? {
        if (selectedQueueEntry == 0) {
            val cells = constructionsQueueTable.cells
            if (cells.size == 0) return null
            return cells[0].actor
        }
        if (selectedQueueEntry > 0 && selectedQueueEntry < cityView.constructions.constructionQueue.size) {
            // *2 because it's always the entry and a separator
            val cells = queueExpander.innerTable.cells
            val index = selectedQueueEntry * 2 - 2
            if (index >= cells.size) return null
            return cells[index].actor
        }
        return null
    }

    private fun resizeAvailableConstructionsScrollPane() {
        availableConstructionsScrollPane.height =
            min(availableConstructionsTable.prefHeight, lowerTableScrollCell.maxHeight)
        lowerTable.pack()
    }

    private fun Table.addCategory(
        title: String,
        list: ArrayList<Table>,
        prefWidth: Float,
        toggleKey: KeyboardBinding,
        startsOutOpened: Boolean = !cityScreen.isCrampedPortrait()
    ) {
        if (list.isEmpty()) return

        if (rows > 0) addSeparator()
        val expander = ExpanderTab(
            title,
            startsOutOpened = startsOutOpened,
            defaultPad = 0f,
            expanderWidth = prefWidth,
            persistenceID = "CityConstruction.$title",
            toggleKey = toggleKey,
            onChange = { resizeAvailableConstructionsScrollPane() }
        ) {
            for (table in list) {
                it.addSeparator(colSpan = 1)
                it.add(table).left().row()
            }
        }
        add(expander).prefWidth(prefWidth).growX().row()
    }
}
