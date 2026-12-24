package com.unciv.view

import com.unciv.logic.civilization.AlertType
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.PopupAlert

/** Snapshot of a [PopupAlert] exposed via the [CivView] API.
 * @property type The [AlertType] of this alert
 * @property name The name of the alert type, used to identify the alert in [CivView.getPopupAlert] and [CivView.activateAlertAction]
 * @property value The payload string of the underlying alert (civ name, city id, etc.)
 * @property noActionRequired `true` when all actions are pure dismissals, so clicking outside the popup can close it
 * @property actionNames The names of the actions the player can take in response to this alert */
class PopupAlertView(alert: PopupAlert, civ: Civilization) {
    val type: AlertType = alert.type
    val name: String = alert.type.name
    val value: String = alert.value
    val noActionRequired: Boolean = alert.type.noActionRequired
    val actionNames: List<String> = alert.type.getActions(alert, civ).keys.toList()
}
