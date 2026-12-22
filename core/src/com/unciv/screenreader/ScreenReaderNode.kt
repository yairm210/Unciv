package com.unciv.screenreader

import com.unciv.models.translations.tr

/** Kinds of controls a screen reader distinguishes. [text] is translatable. */
enum class ScreenReaderRole(val text: String) {
    Button("button"),
    CheckBox("checkbox"),
    Dropdown("dropdown"),
    Slider("slider"),
    TextField("text box"),
}

/**
 *  One control as a screen reader sees it. Texts are already translated.
 *
 *  @property value What a dropdown, slider or text field is set to, or the number belonging to a button
 *  @property checked On/off state, `null` for things that don't have one
 *  @property selected Whether it's the chosen one of several alternatives, `null` if there are none
 *  @property expanded Whether the content belonging to it is shown, `null` if there is none
 */
data class ScreenReaderNode(
    val label: String,
    val role: ScreenReaderRole,
    val value: String? = null,
    val checked: Boolean? = null,
    val selected: Boolean? = null,
    val expanded: Boolean? = null,
    val enabled: Boolean = true,
    private val spokenOverride: String? = null
) {
    /** The whole node as one text, e.g. "Difficulty, dropdown, Prince" */
    val spokenText: String get() {
        if (spokenOverride != null) return spokenOverride
        val parts = arrayListOf(label)
        if (role == ScreenReaderRole.Button && !value.isNullOrEmpty()) parts += value
        parts += role.text.tr()
        if (role != ScreenReaderRole.Button && value != null) parts += value.ifEmpty { "blank".tr() }
        parts += states
        if (!enabled) parts += "unavailable".tr()
        return parts.joinToString(", ")
    }

    /** What to say after the player changed it: only the part that can change */
    val spokenState: String get() = (listOfNotNull(value) + states).joinToString(", ")

    private val states: List<String> get() = listOfNotNull(
        checked?.let { if (it) "checked" else "not checked" },
        selected?.let { if (it) "selected" else null },
        expanded?.let { if (it) "expanded" else "collapsed" }
    ).map { it.tr() }
}
