package com.multiroute.hook

/**
 * Caches `Settings.Global.BOOT_COUNT` inside `system_server` without freezing an early-boot or
 * soft-reboot pre-increment value.
 *
 * - Before `sys.boot_completed == "1"`, reads remain unfinalized so boot-time increments are
 *   picked up cleanly.
 * - Once finalized, steady-state reads with a matching (or headerless) snapshot skip Binder/IPC.
 * - If a published snapshot carries a different `#boot:<N>` header, the cache revalidates live
 *   so soft-reboot races (where `ConnectivityService` runs before `BOOT_COUNT` increments) recover
 *   immediately.
 */
internal class BootCountCache(
    private val isBootCompleted: () -> Boolean = {
        SystemServerEnv.readSystemProperty("sys.boot_completed") == "1"
    }
) {
    @Volatile
    private var cachedBootCount: Int = -1

    @Volatile
    var isFinalized: Boolean = false
        private set

    fun resolve(published: String?, fetchBootCount: () -> Int): Int {
        val existing = cachedBootCount
        val snapshotBoot = EffectiveRouteSnapshot.parseBootCountHeader(published)
        if (isFinalized && existing >= 0 && (snapshotBoot == null || snapshotBoot == existing)) {
            return existing
        }
        val fetched = fetchBootCount()
        if (fetched >= 0) {
            cachedBootCount = fetched
            if (isBootCompleted()) {
                isFinalized = true
            }
        }
        return fetched
    }
}
