package com.unciv.ui.components.input

import com.badlogic.gdx.scenes.scene2d.Actor

/**
 *  What an [Actor] _means_, for players who can't see it: the "semantics" of other UI toolkits, e.g. Android or Flutter.
 *
 *  Stored in [ActorAttachments], and only allocated where the UI building code has something to say. Set using [semantics].
 *  Nothing here is needed for widgets that show plain text: that text already is their label.
 */
class ActorSemantics internal constructor() {
    /** What this is, as you'd say it: "Close", "Gold", "Difficulty". Untranslated, like the text you'd pass to `toLabel`. */
    var label: String? = null

    /** Like [label], but only used when the actor shows no text of its own.
     *  Actors with a [KeyboardBinding] get this from its [label][KeyboardBinding.label] automatically. */
    var defaultLabel: String? = null

    /** Can the player move the focus here?
     *  - `null`: decided by type - buttons and other controls, and anything with an activation action.
     *  - `true`: yes, and it is one single stop: nothing inside is offered separately.
     *  - `false`: no, but its children still may be. */
    var focusable: Boolean? = null

    /** Leaves out this actor and everything inside: for decoration, or for what can't be used one control at a time, like maps. */
    var hidden = false

    /** The current value, for actors that have one in addition to a [label]. Must already be translated. */
    var value: (() -> String)? = null

    /** The current state, if this is an on/off switch that isn't a CheckBox */
    var checked: (() -> Boolean)? = null

    /** Whether this is the chosen one of several alternatives, e.g. tabs */
    var selected: (() -> Boolean)? = null

    /** For something that shows or hides more content below it: whether that is shown */
    var expanded: (() -> Boolean)? = null

    /** How to change a value stepwise, `1` for up and `-1` for down */
    var adjust: ((direction: Int) -> Unit)? = null

    /** Replaces everything that would otherwise be spoken. Must already be translated. */
    var spokenText: (() -> String)? = null
}

/** The semantics of this Actor if any were set */
internal val Actor.semanticsOrNull: ActorSemantics?
    get() = ActorAttachments.getOrNull(this)?.semantics

/** Describes this Actor to screen readers - see [ActorSemantics] for the individual fields.
 *  Can be called repeatedly, parameters left out keep what was set before.
 *  @return `this` to allow chaining
 */
fun <T : Actor> T.semantics(
    label: String? = null,
    focusable: Boolean? = null,
    hidden: Boolean? = null,
    value: (() -> String)? = null,
    checked: (() -> Boolean)? = null,
    selected: (() -> Boolean)? = null,
    expanded: (() -> Boolean)? = null,
    adjust: ((direction: Int) -> Unit)? = null,
    spokenText: (() -> String)? = null
): T {
    val semantics = ActorAttachments.get(this).getOrCreateSemantics()
    if (label != null) semantics.label = label
    if (focusable != null) semantics.focusable = focusable
    if (hidden != null) semantics.hidden = hidden
    if (value != null) semantics.value = value
    if (checked != null) semantics.checked = checked
    if (selected != null) semantics.selected = selected
    if (expanded != null) semantics.expanded = expanded
    if (adjust != null) semantics.adjust = adjust
    if (spokenText != null) semantics.spokenText = spokenText
    return this
}
