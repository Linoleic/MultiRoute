package com.multiroute.util

import android.util.Log

/** Owns the service.d file. An empty plan can still need an uninstall cleanup stub. */
internal class RouteBootStore(private val shell: RootShellExecutor) {
    private companion object {
        const val TAG = "MultiRoute-SU"
        const val PATH = "/data/adb/service.d/00-multiroute-restore.sh"
    }

    fun save(kernel: KernelRoutePlan, managed: Set<Int>): Boolean {
        val restore = kernel.bootRestore(managed) ?: return shell.executeCommand("rm -f $PATH")
        return updateBootRestoreScript(
            restore.script, restore.interfaces, restore.vpnInterfaces, managed, restore.clearOnBoot
        )
    }

    /**
     * Deploys a dynamic boot restore script to the KernelSU/Magisk `service.d` directory.
     */
    fun updateBootRestoreScript(
        applyScript: String,
        interfaces: Collection<String>,
        vpnInterfaces: Set<String> = emptySet(),
        managedCellularUids: Collection<Int> = emptySet(),
        clearCellularOnBootUids: Collection<Int> = emptySet()
    ): Boolean {
        return try {
            val scriptContent = RouteRuleBuilder.buildBootRestoreScript(
                applyScript,
                interfaces,
                vpnInterfaces = vpnInterfaces,
                managedCellularUids = managedCellularUids,
                clearCellularOnBootUids = clearCellularOnBootUids
            )

            val staged = "/data/adb/multiroute/restore.tmp"
            val cmd = "mkdir -p /data/adb/service.d /data/adb/multiroute && " +
                "chmod 700 /data/adb/multiroute && " +
                "(cat << 'MCROUTE_EOF' > $staged\n" +
                "$scriptContent\n" +
                "MCROUTE_EOF\n" +
                ") && chmod 755 $staged && mv -f $staged $PATH"

            val success = shell.executeCommand(cmd)
            if (!success) {
                Log.w(TAG, "Boot restore script deployment returned a non-zero exit code")
            }
            success
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to update boot restore script: ${t.message}")
            false
        }
    }
}
