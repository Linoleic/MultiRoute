package com.multiroute.util

internal data class RoutePublication(
    val cachePublished: Boolean,
    val cellularUpdated: Boolean,
    val bootSaved: Boolean
) {
    val complete: Boolean get() = cachePublished && cellularUpdated && bootSaved
}

/**
 * Called under the route gate after kernel success, before the next suspension point.
 * Retry only idempotent file replacements. Never replay a cellular read/modify/write
 * or a positional firewall edit on an ambiguous result.
 */
internal fun publishAppliedRoutes(
    publish: () -> Boolean,
    cellular: () -> CellularPreferenceUpdate,
    saveBoot: (Set<Int>) -> Boolean,
    notify: () -> Unit
): RoutePublication {
    val published = publish() || publish()
    val preferences = cellular()
    val saved = saveBoot(preferences.owned) || saveBoot(preferences.owned)
    if (published) notify()
    return RoutePublication(published, preferences.success, saved)
}
