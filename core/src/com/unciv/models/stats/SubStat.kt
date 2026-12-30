package com.unciv.models.stats

import com.unciv.logic.civilization.NotificationIcon
import com.unciv.utils.EnumLookup

enum class SubStat(val text: String, val icon: String) : GameResource {
    GoldenAgePoints("Golden Age points", NotificationIcon.Happiness),
    StoredFood("Stored Food", NotificationIcon.Food), // city-scoped
    ;
    companion object : EnumLookup<SubStat>(entries, { it.text })
}
