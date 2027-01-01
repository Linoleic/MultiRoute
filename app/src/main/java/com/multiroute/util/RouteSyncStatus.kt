package com.multiroute.util

/** In-process diagnostics for one attempt. A failed script can have changed some rules. */
internal data class RouteSyncStatus(
    val requested: Int? = null,
    val planned: Int? = null,
    val blocked: Int? = null,
    val kernel: Kernel = Kernel.NOT_STARTED,
    val publication: RoutePublication? = null,
    val accounting: Boolean? = null,
    val finished: Boolean = false,
    val interrupted: Boolean = false
) {
    enum class Kernel { NOT_STARTED, UNCONFIRMED, APPLIED }

    fun applying(plan: RoutePlan) = copy(
        planned = plan.live.activeChannelMap.values.sumOf { it.size },
        blocked = plan.live.blockedUids.size,
        kernel = Kernel.UNCONFIRMED
    )

    // Accounting may be unavailable on devices without mangle support.
    val successful: Boolean get() = finished && !interrupted && kernel == Kernel.APPLIED && publication?.complete == true

    fun summary(): String = buildString {
        append("requested=${requested ?: "-"} planned=${planned ?: "-"} blocked=${blocked ?: "-"}")
        append(" kernel=$kernel")
        publication?.let { append(" cache=${it.cachePublished} cellular=${it.cellularUpdated} boot=${it.bootSaved}") }
        append(" accounting=${accounting ?: "-"}")
        append(" result=" + when {
            !finished -> "running"
            successful -> "ok"
            else -> "incomplete"
        })
    }
}
