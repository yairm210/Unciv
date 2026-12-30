package com.unciv.ui.components.extensions

import com.badlogic.gdx.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class ColorBrightenTests {
    @Test
    fun `zero brightening copies black`() {
        val result = Color.BLACK.brighten(0f)

        assertNotSame(Color.BLACK, result)
        assertChannels(0f, 0f, 0f, 1f, result)
    }

    @Test
    fun `brightening black produces grey with the original alpha`() {
        val black = Color(0f, 0f, 0f, 0.25f)

        assertChannels(0.125f, 0.125f, 0.125f, 0.25f, black.brighten(0.125f))
        assertChannels(1f, 1f, 1f, 0.25f, black.brighten(1f))
    }

    @Test
    fun `brightening preserves the RGB proportions and alpha`() {
        val color = Color(0.5f, 0.25f, 0.125f, 0.5f)
        val result = color.brighten(0.5f)

        assertNotSame(color, result)
        assertChannels(0.75f, 0.375f, 0.1875f, 0.5f, result)
        assertChannels(0.5f, 0.25f, 0.125f, 0.5f, color)
    }

    @Test
    fun `brightening a very dark color keeps its hue`() {
        val darkPurple = Color(Float.MIN_VALUE, 0f, Float.MIN_VALUE, 1f)

        assertChannels(0.5f, 0f, 0.5f, 1f, darkPurple.brighten(0.5f))
    }

    @Test
    fun `full brightening scales an opaque color to its maximum channel`() {
        val color = Color(0f, 0.25f, 0.5f, 1f)

        assertChannels(0f, 0.5f, 1f, 1f, color.brighten(1f))
    }

    private fun assertChannels(r: Float, g: Float, b: Float, a: Float, actual: Color) {
        assertEquals("red", r, actual.r, 0f)
        assertEquals("green", g, actual.g, 0f)
        assertEquals("blue", b, actual.b, 0f)
        assertEquals("alpha", a, actual.a, 0f)
    }
}
