package com.unciv.ui.components.widgets

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Stack
import com.badlogic.gdx.utils.Align
import com.unciv.Constants
import com.unciv.models.translations.tr
import com.unciv.ui.components.extensions.toLabel
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.basescreen.BaseScreen
import kotlin.math.exp

/**
 *  A widget containing two [Label]s superimposed with an offset to create a shadow effect.
 *
 *  Reported [prefWidth], [prefHeight], [minWidth] and [minHeight] are always those of the Label plus `shadowOffset`.
 *
 *  If not sized by a parent Layout hierarchy, this starts pre-"pack"ed at its preferred size.
 *
 *  @param text The label text (sic), autotranslated
 *  @param fontSize as the name says
 *  @param labelColor as the name says
 *  @param shadowColor as the name says
 *  @param hideIcons passed to [translation function][String.tr]
 *  @param shadowOffset displacement distance of the shadow to right and to bottom
 *  @param shadowBlurRadius if > 0, the shadow is blurred (approximated by doing 9 shifted and weighted-alpha draws)
 */

class ShadowedLabel(
    text: String,
    fontSize: Int = Constants.defaultFontSize,
    labelColor: Color = Color.WHITE,
    shadowColor: Color = ImageGetter.CHARCOAL,
    hideIcons: Boolean = true,
    shadowOffset: Float = 1f,
    shadowBlurRadius: Float = 0f
) : Stack() {
    private val widthWithShadow: Float
    private val heightWithShadow: Float

    init {
        touchable = Touchable.disabled
        val shadow = if (shadowBlurRadius <= 0f) text.toLabel(shadowColor, fontSize, Align.bottomRight, hideIcons)
            else BlurredLabel(text, shadowColor, fontSize, Align.bottomRight, hideIcons, shadowBlurRadius)
        shadow.touchable = Touchable.disabled
        addActor(shadow)
        val label = text.toLabel(labelColor, fontSize, Align.topLeft, hideIcons)
        label.touchable = Touchable.disabled
        addActor(label)

        // Displace the shadow under the label by shadowOffset.
        // Extending our size is enough due to their different Align values.
        widthWithShadow = label.prefWidth + shadowOffset
        heightWithShadow = label.prefHeight + shadowOffset
        // Stack has already initialized width and height to bogus 150x150 units - if we will be part of a Layout hierarchy, we'll get
        // a new size soon enough, but for "floating" use like in BattleTableHelpers.createDamageLabel it's nicer to start with something sensible.
        setSize(widthWithShadow, heightWithShadow)
    }

    override fun getPrefWidth() = widthWithShadow
    override fun getPrefHeight() = heightWithShadow
    // A Label has min=pref, but Stack overrides so we must override too
    // or Stack will return the smaller values directly from Label
    override fun getMinWidth() = widthWithShadow
    override fun getMinHeight() = heightWithShadow
}

/** A [Label] drawn 9 or 25 times with small offsets and near-gaussian alpha to fake a blur */
private class BlurredLabel(
    text: String,
    fontColor: Color = Color.WHITE,
    fontSize: Int = Constants.defaultFontSize,
    alignment: Int = Align.left,
    hideIcons: Boolean = false,
    radius: Float = 1.5f
) : Label(text.tr(hideIcons), createStyle(fontColor, fontSize)) {
    private val taps: List<Triple<Float, Float, Float>>  // x offset, y offset, weight

    init {
        val range = if (radius < 1.5f) 1 else 2
        val step = radius / range
        val raw = (-range..range).flatMap { dx ->
            (-range..range).map { dy ->
                val weight = exp(-(dx * dx + dy * dy) / (2f * range * range))
                Triple(dx * step, dy * step, weight)
            }
        }
        // 25 taps would be much darker than 9, so scale down to the 3x3 total (about 4.9)
        val scale = if (range == 2) 4.9f / raw.map { it.third }.sum() else 1f
        taps = raw.map { (x, y, weight) -> Triple(x, y, weight * scale) }

        setFontScale(fontSize / Fonts.ORIGINAL_FONT_SIZE)
        setAlignment(alignment)
    }

    override fun draw(batch: Batch, parentAlpha: Float) {
        validate()
        val centerX = x
        val centerY = y
        for ((dx, dy, weight) in taps) {
            setPosition(centerX + dx, centerY + dy)
            super.draw(batch, parentAlpha * weight)
        }
        setPosition(centerX, centerY)
    }

    companion object {
        private fun createStyle(fontColor: Color, fontSize: Int): LabelStyle {
            val defaultStyle = BaseScreen.skin.get(LabelStyle::class.java)
            val style = LabelStyle(defaultStyle)
            style.fontColor = fontColor
            if (fontSize != Constants.defaultFontSize) style.font = Fonts.font
            return style
        }
    }
}
