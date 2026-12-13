package com.unciv.ui.screens.basescreen

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.unciv.testing.GdxTestRunner
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.stubbing.Answer
import java.nio.IntBuffer

@RunWith(GdxTestRunner::class)
class TextureArraySpriteBatchTests {
    private val previousGl = Gdx.gl
    private val previousGl20 = Gdx.gl20

    @Before
    fun setUp() {
        installShaderCapableGl()
    }

    @After
    fun tearDown() {
        Gdx.gl = previousGl
        Gdx.gl20 = previousGl20
        val maxTextureUnits = TextureArraySpriteBatch::class.java.getDeclaredField("maxTextureUnits")
        maxTextureUnits.isAccessible = true
        maxTextureUnits.setInt(null, -1)
    }

    @Test
    fun transformUpdatesRebindShaderBeforeUploadingMatrix() {
        val shader = Mockito.mock(ShaderProgram::class.java)
        val batch = TextureArraySpriteBatch(16, shader)
        batch.projectionMatrix.setToOrtho2D(0f, 0f, 100f, 100f)

        batch.begin()
        Mockito.clearInvocations(shader)

        // Nested offscreen rendering can replace the bound program while this batch is drawing.
        TextureArraySpriteBatch.invalidateTextureBindings()
        batch.setTransformMatrix(Matrix4().setToTranslation(1f, 2f, 0f))

        val order = Mockito.inOrder(shader)
        order.verify(shader).bind()
        order.verify(shader).setUniformMatrix(Mockito.eq("u_projTrans"), Mockito.any(Matrix4::class.java))
        batch.dispose()
    }

    private fun installShaderCapableGl() {
        val gl = Mockito.mock(GL20::class.java)
        Mockito.`when`(gl.glCreateShader(Mockito.anyInt())).thenReturn(1)
        Mockito.`when`(gl.glCreateProgram()).thenReturn(1)
        Mockito.`when`(gl.glGenBuffer()).thenReturn(1)
        Mockito.`when`(gl.glGetShaderInfoLog(Mockito.anyInt())).thenReturn("")
        Mockito.`when`(gl.glGetProgramInfoLog(Mockito.anyInt())).thenReturn("")
        val reportStatus = Answer<Any> { invocation ->
            val params = invocation.getArgument<IntBuffer>(2)
            val value = when (invocation.getArgument<Int>(1)) {
                GL20.GL_COMPILE_STATUS, GL20.GL_LINK_STATUS -> GL20.GL_TRUE
                else -> 0
            }
            params.put(0, value)
            null
        }
        Mockito.doAnswer(reportStatus).`when`(gl).glGetShaderiv(Mockito.anyInt(), Mockito.anyInt(), Mockito.any())
        Mockito.doAnswer(reportStatus).`when`(gl).glGetProgramiv(Mockito.anyInt(), Mockito.anyInt(), Mockito.any())
        Mockito.doAnswer {
            val params = it.getArgument<IntBuffer>(1)
            params.put(0, 8)
            null
        }.`when`(gl).glGetIntegerv(Mockito.eq(GL20.GL_MAX_TEXTURE_IMAGE_UNITS), Mockito.any())
        Gdx.gl = gl
        Gdx.gl20 = gl
    }
}
