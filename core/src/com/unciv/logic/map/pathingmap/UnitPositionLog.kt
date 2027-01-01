package com.unciv.logic.map.pathingmap

/**
 * Remembers on which tiles units were recently put or removed, so that a [PathingMap] can tell whether
 * other units moved somewhere that matters to the paths it already cached.
 *
 * This is a fixed-size ring buffer: a cache that has missed more than [CAPACITY] changes is treated as outdated.
 */
class UnitPositionLog {
    private val tileIndexes = IntArray(CAPACITY)
    private val owners = Array(CAPACITY) { "" }

    /** How many changes were ever added */
    @Volatile
    var changeCount = 0
        private set

    @Synchronized
    fun add(tileIndex: Int, unitOwner: String) {
        tileIndexes[changeCount % CAPACITY] = tileIndex
        owners[changeCount % CAPACITY] = unitOwner
        changeCount++
    }

    /** Whether any change after the first [seenCount] ones matches [predicate], or is no longer remembered */
    @Synchronized
    fun anySince(seenCount: Int, predicate: (tileIndex: Int, unitOwner: String) -> Boolean): Boolean {
        if (changeCount - seenCount > CAPACITY) return true
        return (seenCount until changeCount).any { predicate(tileIndexes[it % CAPACITY], owners[it % CAPACITY]) }
    }

    companion object {
        const val CAPACITY = 1024
    }
}
