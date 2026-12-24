package com.unciv.utils

import yairm210.purity.annotations.Immutable
import yairm210.purity.annotations.Pure

abstract class EnumLookup<E : Enum<E>>(
    values: Collection<E>,
    key: (E) -> String = { it.name }
) {
    @Immutable
    private val valuesAsMap: Map<String, E> = values.associateBy(key)

    @Pure fun safeValueOf(name: String): E? = valuesAsMap[name]
    @Pure fun isValid(name: String) = name in valuesAsMap
    @Pure fun names() = valuesAsMap.keys
}
