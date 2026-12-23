package com.unciv.ui.screens.basescreen

import com.unciv.models.translations.tr

/**
 *  This controls what the "Scene2D debug mode" actually does.
 *
 *  Class can be directly used in a SelectBox.
 *
 *  Note - regrettably, there is no way to have mouseover debug lines for the next ascendant Table if there is one,
 *  but fall back the parent if there is one, or the hit actor if it's floating alone.
 *
 *  @see [com.badlogic.gdx.scenes.scene2d.Stage.drawDebug]
 */
enum class SceneDebugMode(val label: String) {
    None("Off"),
    Tables("Tables"),
    All("All actors"),
    VisibleActors("Visible actors"),
    ;

    /** True for any mode except [None]. */
    val active get() = this != None
    fun next() = entries[(ordinal + 1) % entries.size]
    override fun toString() = label.tr()
}
