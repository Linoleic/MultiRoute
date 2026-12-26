# MultiRoute

[English](README.md) | [简体中文](README_CN.md)<br>
[Architecture](ARCHITECTURE.md) · [Building](BUILDING.md) · [Automation API](AUTOMATION.md) · [Changelog](CHANGELOG.md)

> Download installation packages from [GitHub Releases](https://github.com/Linoleic/MultiRoute/releases) or install via the [LSPosed Module Repository](https://modules.lsposed.org/module/io.github.linoleic.multiroute).

[![build](https://github.com/Linoleic/MultiRoute/actions/workflows/build.yml/badge.svg)](https://github.com/Linoleic/MultiRoute/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Linoleic/MultiRoute?label=release)](https://github.com/Linoleic/MultiRoute/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B%20%28verified%20on%2016%20%2F%2017%29-green.svg)](https://developer.android.com)
[![LSPosed](https://img.shields.io/badge/LSPosed-module%20page-orange.svg)](https://modules.lsposed.org/module/io.github.linoleic.multiroute)
[![LibXposed API](https://img.shields.io/badge/LibXposed-min%20101%20%C2%B7%20target%20102-orange.svg)](https://github.com/libxposed)

MultiRoute is an Android LSPosed module for per-app network routing (including secondary SIM channel controls and SIM-based assignments), secondary Wi-Fi management, personal hotspot & tethering management, per-channel traffic monitoring, and wireless debugging controls. Device and ROM behavior varies by function.

> **Prerequisites**: Requires **Root** (`KernelSU` / `Magisk` / `APatch`) and **LSPosed** (LibXposed API 101+), scoped to **System Framework** (`system`) and the **NetworkStack Tethering** packages.

---

## Features

- **Per-app policy routing & quick policies**: Assign individual apps to **Primary Wi-Fi**, **Secondary Wi-Fi**, **Cellular** (including secondary SIM selection on dual-SIM devices), **VPN** (persisted by owner package across `tunX` renumbering), **Ethernet**, **System Default**, or quick policies (**Wi-Fi only** fail-closed without cellular fallback, and **Block internet** via kernel IPv4/IPv6 `unreachable` with VPN bypass) via Linux kernel policy routing without a userspace VPN. Physical channels (Wi-Fi / Ethernet / Cellular) support system-level per-UID `NetId` pinning, connected LAN subnets stay routed on their own interfaces so local devices (NAS, printers, casting) remain reachable, and individual apps can optionally disable IPv6 (`unreachable`).
- **Cloned apps & scenario plans**: Cloned spaces (e.g., Xiaomi XSpace `(999)`) and work profiles are listed as separate targets. Save named **Scenario Plans** with primary triggers (*Wi-Fi SSID*, *Dual Wi-Fi active*, *Cellular only*, *Always*, or *Manual*), an optional **VPN state condition** (*Any* / *When VPN is on* / *When VPN is off*), and **VPN app filters** (*All VPNs* / *Only selected* / *Exclude selected*, e.g., excluding Tailscale), plus **Pause all base routing rules**, **Plans off / global pause**, drag-handle reordering, and a decoupled full-screen app editor. Matching plans stack in priority order and re-evaluate automatically on network or VPN changes even when the app UI is closed (using freeze-bypass `ContentProvider.call` wakeup with foreground broadcast fallback).
- **Dual Wi-Fi management (`STA + STA`)**: Connect and switch a secondary Wi-Fi network alongside primary Wi-Fi, distinguish access points sharing an SSID by BSSID and band, and show band compatibility indicators.
- **Personal hotspot upstream & tethering management**: Choose the personal hotspot upstream directly in Channels (**System Default**, active physical links such as **Primary/Secondary Wi-Fi**, **Ethernet**, or specific **SIM Cellular**, plus **Default mobile data** on demand), and use **Tools → Hotspot & Tethering** to toggle Wi-Fi/USB tethering, edit SoftAP settings (band & Wi-Fi channel selection, IPv4+IPv6 / IPv4-only / IPv6-only address modes, custom idle timeout, save-and-restart, local Wi-Fi QR code), inspect connected clients and per-client traffic, block or route individual clients, share an active VPN over hotspot (with DNS DNAT, IPv6 leak guard & optional kill-switch), and enable AP client isolation or optional fixed TTL.
- **Channel monitoring, topology, traffic stats & egress probes**: Switch between List, auto-orienting Topology, and a dedicated Realtime / 30-day Stats tab (with landscape/tablet dual-pane & multi-column layouts) to inspect live rates, hourly/7-day/monthly trends, and cumulative usage, verify per-app split egress via `MULTIROUTE_STATS`, assign per-channel backup failover chains, and run TCP RTT checks alongside dual-stack IPv4/IPv6 public egress and multi-endpoint connectivity probes.
- **Wireless debugging helper & Quick Settings tiles**: Manage Android 11+ Native TLS wireless debugging and Legacy TCP mode (configurable port `1024..65535`), inspect active ADB connections and peer IPs, copy `adb connect` commands, configure trusted Wi-Fi automation, and toggle global routing pause or Wireless ADB from Quick Settings tiles.

---

## Requirements & Compatibility

| Requirement | Details |
| :--- | :--- |
| **Root** | KernelSU / Magisk / APatch (policy routing and root shell queries require root) |
| **Xposed Framework** | LSPosed or another framework implementing LibXposed API 101+ |
| **Module Scope** | **System Framework** (`system` / `system_server`) and **NetworkStack** (`com.android.networkstack.tethering`, etc.) |
| **Android Version** | Android **11** (`minSdk 30`) or later |

| Verified Environments | Status |
| :--- | :--- |
| **Android 17 / Pixel (Google Mainline)** | Verified hotspot upstream hook (`TetheringGoogle` Connectivity APEX), hotspot management (SoftAP toggle, custom idle timeout, per-client block/split, VPN share, client isolation), foreground/background VPN state scenario switching, app routing, and rule recovery |
| **Android 17 / HyperOS (Phone)** | Verified Dual Wi-Fi, secondary SIM controls and SIM-based routing, hotspot management (Wi-Fi & USB `rndis0`, per-client block/split, VPN share & kill-switch, traffic accounting, client isolation), app and clone routing, IPv4/IPv6 routing, and rule recovery |
| **Android 16 / HyperOS (Tablet)** | Verified Dual Wi-Fi, app and clone routing, IPv4/IPv6 routing, DNS redirection, and rule recovery (no cellular hardware) |
| **Android 16 / AOSP** | Verified connecting, disconnecting, and IPv4 Internet access via saved secondary Wi-Fi networks; other features not broadly verified |
| **Android 11 – 15** | ⚠️ Not verified |
| **Android 7 – 10** | ❌ Not supported (required framework interfaces were added in Android 11) |

> Hardware, firmware, and ROM behavior vary. Dual Wi-Fi radio combinations, concurrent dual-SIM data, and hotspot upstream policies cannot be determined by Android version alone.

---

## Installation & Getting Started

1. **Install the APK**: Download `MultiRoute-<VersionCode>-<VersionName>.apk` from [Releases](https://github.com/Linoleic/MultiRoute/releases), or install from LSPosed Manager's module repository (`io.github.linoleic.multiroute`). Both methods support update checks via [`xposed_update.json`](xposed_update.json).
2. **Enable in LSPosed**: Open **LSPosed Manager → Modules → MultiRoute**, enable the module, and check its scope (`system` and NetworkStack Tethering packages). Supported managers pre-select this list from the embedded `scope.list` metadata.
3. **Reboot**: Reboot the device, or restart the system server (`su -c 'setprop ctl.restart zygote'`).
4. **Verify status**: Open MultiRoute, grant Root permission, and tap the **module status icon** on the toolbar. It should report **Activated (hooks ready)**.
   - To route apps over Cellular while Wi-Fi is connected, enable **Mobile data always on** in Developer Options (or your ROM's equivalent setting).

<details>
<summary>Upgrading from 1.1.x (Package ID change)</summary>

From v1.2 onward, the package ID changed from `com.multiroute` to `io.github.linoleic.multiroute` to match the Xposed Module Repository ownership namespace:
1. Uninstall `1.1.x` first (assignments do not migrate automatically).
2. Install the current APK, enable the new entry in LSPosed Manager, configure its scope, and remove the old uninstalled entry.

</details>

<details>
<summary>Uninstalling / Cleaning Up</summary>

1. Inside the app: set Hotspot Upstream back to **System Default**, disable Hotspot VPN sharing and clear hotspot client policies, disconnect any managed Secondary Wi-Fi, and run **App routing → menu → Clear all app routing rules**.
2. If Dual Wi-Fi was used, revert any device/overlay changes that were applied before using MultiRoute and remove `/data/adb/service.d/01-multiroute-dualwifi.sh` if present.
3. Disable MultiRoute in LSPosed Manager, uninstall the APK, and reboot.
- If the app cannot be opened before removal, see [manual cleanup commands](ARCHITECTURE.md#5-manual-cleanup-commands).

</details>

---

## Usage

MultiRoute provides five main destinations (**App routing**, **Channels**, **Stats**, **Tools**, and **Settings**), using bottom navigation on narrow screens and a navigation rail with list-detail panes on wide screens:

### 1. App Routing
- **Single-app routing panel & quick policies**: Tap an app (or its `(999)` clone / work profile entry) to open its live-updating routing panel (stays open across channel, quick-policy, IPv6, and gateway changes with a top-right close button). Choose a target channel or use the 2-column **Quick policies** tiles (**Wi-Fi only** fail-closed without cellular fallback, or **Block internet** via kernel IPv4/IPv6 `unreachable` with VPN bypass; tap again to reset to System Default). Pull down on the app list to rescan installed/cloned apps and re-sort by current rules.
- **Batch assignment**: Long-press an item to enter multi-select mode and assign or reset multiple apps together (including quick policies).
- **Scenario plans**: Save assignments as named plans with primary triggers (*Wi-Fi network*, *Dual Wi-Fi online*, *Cellular only*, *Always*, or *Manual*), an optional **VPN state condition** (*Any* / *When VPN is on* / *When VPN is off*), and **VPN app filters** (*All VPNs* / *Only selected* / *Exclude selected*, e.g., excluding Tailscale), including a **Pause all base routing rules** option (falls back to system default without losing saved base rules). Plans support drag-handle reordering, per-plan enable switches, a **Plans off** mode, and a decoupled full-screen **Edit apps** editor, while the top-bar chip shows a concise label and a `+N` badge when multiple plans match. Plans re-evaluate automatically on link or VPN changes, both in the foreground and when MultiRoute is closed (with batched `ip rule` / `iptables-restore` sync and freeze-bypass wakeup).
- **Rule actions**: Use the toolbar menu to toggle **Pause all routing** (with a 1-tap Resume banner while paused), reapply rules, or clear all app routing rules.

### 2. Channels
- **Channel list**: View active links (`Primary Wi-Fi`, `Secondary Wi-Fi`, `Cellular`, app-labeled `VPN · <App> (<iface>)`, `Hotspot` downlinks, `Ethernet`) with live RX/TX speeds and status badges; dual-SIM devices sort the default data SIM first and show system `VALIDATED` / `Unvalidated` badges on channel cards and details.
- **Network topology view**: Switch between **List** and **Topology** at the top; in **Topology**, inspect a 3-layer directed graph of traffic sources (system default, active scenario overrides, routed apps, proxy egress drafts, hotspot downlinks), relays (primary/secondary VPN slots, CIDR intranet passthrough, hotspot VPN share, transparent proxy gateway), and physical egresses with live traffic, health, and RTT readouts; auto-selects **Horizontal / Vertical** layout from screen orientation (with manual toggle), minimizes edge crossings, and supports double-tap / spring zoom reset plus single-tap path spotlighting.
- **Channel details, backup chain, fail-closed block & latency checks**: Tap a channel card to inspect interface name, IP addresses, gateway, DNS servers, MTU, metered status, **System-estimated throughput**, **Wi-Fi link rate** (negotiated RX/TX Mbps) plus band and channel, configure per-channel backup failover targets (including per-channel **Block fallback / disconnect offline** protection), or run TCP 1-RTT latency and per-channel DNS egress/leak checks.
- **Egress check & connectivity probing**: Use the top-bar egress check sheet to run **dual-stack IPv4/IPv6** reachability, public IP/location, and latency checks concurrently across channels via built-in HTTPS presets (including **Cloudflare Trace**, **ipinfo.io**, and `ip.sb`) or strictly validated custom URLs, displaying each channel as it completes; **Direct / Physical**, **VPN**, and **Connectivity** test endpoints are unified in one picker with URL copy and inline probing.
- **VPN & Personal Hotspot upstream**: Change **VPN** and **Personal Hotspot** upstreams directly from channel cards, channel details, or the topology view (the unified hotspot upstream picker includes active physical links and VPN channels, plus pre-configuring hotspot upstream before enabling it, including on-demand default mobile data; forwarding, NAT, IPv6, and offload remain managed by Android Tethering, and Tethering hook status is shown in Module Diagnostics).
- **Secondary SIM & inactive links**: Inactive or establishing links (such as the non-default data SIM on supported dual-SIM devices with bidirectional Auto mode and an optional boot auto-start toggle, Secondary Wi-Fi, or disabled Personal Hotspot) expose quick management actions directly in the Channels tab.

### 3. Traffic Stats
- **4 views & realtime telemetry**: Dedicated **Stats** tab supporting **Realtime** (default, 1Hz per-digit rolling speed counters, active sort, and pause toggle), **Today**, **7 Days**, and **This Month** with pull-to-refresh across Overview, Channels, Apps, and Processes views plus bidirectional cross-query sheets and adaptive landscape/tablet layouts (compact single-row header, dual-pane overview/channels, and multi-column grids).
- **Fused accounting & UID attribution**: Combines `NetworkStatsManager` with bidirectional kernel `CONNMARK` accounting, tracks tethering and uninstalled-app UIDs, provides a system UID catalog with candidate-process inspection, and supports SIM billing-cycle quotas, CSV export, and an optional 30-minute local-only snapshot job stored strictly in `noBackupFilesDir`.

### 4. Tools
- **Hotspot & Tethering Management**: Toggle Wi-Fi hotspot and USB tethering in-app, edit SoftAP settings (SSID, security, band, Wi-Fi channel selection, IPv4+IPv6 / IPv4-only / IPv6-only address modes, max clients, custom 1–1440 min idle auto-shutdown timeout, immediate restart after saving), and generate local Wi-Fi QR codes; inspect live connected clients and per-client traffic with aliases, MAC blocking, per-client physical/VPN routing, and offline policy editing; share any system-registered VPN over the hotspot (with IPv4 DNS DNAT, IPv6 DNS `INPUT` leak guard, and an optional VPN-disconnect kill-switch), enable AP client isolation, or enable kernel-gated fixed forwarded TTL.
- **Dual Wi-Fi Manager**:
  - Choose a connection scheme (**Auto** is the default; runtime probing checks `SlaveWifiService`, ROM properties, and Wi-Fi resources packages `com.google.android.wifi.resources` / `com.android.wifi.resources`, so Xiaomi/HyperOS devices use `SlaveWifiService` coordination and keepalive hooks while AOSP/custom ROMs on OEM hardware automatically fall back to Overlay/Root options).
  - System Multi-Internet schemes only connect to networks already saved in Android Wi-Fi settings; MultiRoute does not store or send Wi-Fi passwords in those requests. Access points with the same SSID are listed separately by BSSID and band, dual-5G (HBS) capability is probed to flag 5 GHz + 5 GHz conflicts on devices that require 2.4 GHz + 5 GHz, and Wi-Fi details surface auto-join, meteredness, user-preferred, and selection-status diagnostic tags.
- **VPN Management**: Manage **Same-User Multi-VPN Coexistence** (run allowlisted `VpnService` apps in dedicated secondary slots without revoking the primary VPN, automatically excluding active secondary owner and clone UIDs and yielding to Always-On / Lockdown VPN), **Secondary VPN Intranet CIDR Passthrough** (high-priority destination-prefix rules alongside the primary VPN, auto-pausing on global default routes, automatic local LAN conflict avoidance, custom CIDR overrides, optional hotspot tethered-client forwarding, and one-tap Clash/sing-box intranet DNS snippet copy), and **Hide Active VPN** (zero-injection `system_server` masking of VPN traits and proxies for selected apps).
- **Transparent proxy upstream (Experimental)**: Configure a local Clash-compatible controller for live upstream switching, or set up, validate, and export sing-box / Mihomo per-app gateway rules and binding snippets (detects root/low-UID `mihomo`, `sing-box`, and `clash-meta` transparent proxy processes automatically on entry; see FAQ below).
- **Wireless Debugging Helper**: Switch between **Native TLS** (Android 11+ dynamic port and pairing) and **Legacy TCP** (`1024..65535`, default `5555`), inspect active connections and peer IPs, copy the `adb connect` command, and configure a trusted Wi-Fi list for boot/unlock recovery, automatic enablement/switching on Wi-Fi connect (via `system_server` callbacks), or system auto-start takeover.
- **Automation Control API**: Opt-in local `ContentProvider` (`content call`) and `BroadcastReceiver` interface (default off, isolated 32-char token, optional Root/Shell UID exemption on Provider, and 30-entry audit log) for Tasker, MacroDroid, Termux, and ADB scripting — see [Automation API](AUTOMATION.md).
- **Runtime logs & module status**: Open the toolbar status icon to verify hook readiness and build parity, or open **Tools → Runtime logs** to inspect an interactive **Event Timeline**, the in-app runtime event buffer, expanded Logcat, per-UID rule effectiveness, system default network / validation / Captive Portal state, failover & hook cache snapshots, boot logs, and wireless ADB automation logs, with default-on privacy redaction (hiding SSIDs, public IPv4/IPv6, MACs, private DNS host, and custom probe URL) for safe export and sharing.

### 5. Settings & Backup
- Configure **Auto-Failover** (fall back to the default network when an assigned link drops, with optional multi-endpoint concurrent connectivity checks and customizable probe URLs), **System Captive Portal** presets and custom URLs (with current-default detection), **Per-App DNS Redirection**, **Pause all routing** (under **Settings → Routing behavior**), failover hold-off timers, **Theme / Material You**, **App Language** (`Follow system` / `简体中文` / `English`), and manual **Check for updates** in the About card.
- **Backup & Restore (v3 JSON)**: Preview and restore selected categories (app routing, SIM targets, scenario plans, network policies, hotspot settings & per-client policies, non-secret Dual Wi-Fi settings, SIM billing-cycle quotas, appearance, and probe servers). Compatible with v1/v2 backups; Wi-Fi/SoftAP passwords, UID caches, logs, and wireless ADB automation settings are excluded.

---

## FAQ & Troubleshooting

<details>
<summary><strong>Module shows "Not activated" or "Loaded older build"</strong></summary>

- **Not activated**: Confirm MultiRoute is enabled in LSPosed Manager with **System Framework (`system`)** and **NetworkStack Tethering** scopes selected, then reboot.
- **Loaded older build**: Android's `system_server` cannot hot-reload framework code after an app update. Reboot, or run `su -c 'setprop ctl.restart zygote'`, then check the status icon again.

</details>

<details>
<summary><strong>An assignment has no effect</strong></summary>

1. Open **Tools → Runtime logs** and check the **Rule effectiveness** section to see whether the UID shows **in effect** or was skipped (for example, if the target interface currently lacks a default route).
2. When routing apps over Cellular while Wi-Fi is connected, enable **Mobile data always on** in Developer Options.
3. If a **VPN** is active, the LSPosed module automatically excludes apps explicitly routed to physical channels from non-lockdown VPN ranges when active; if the module is inactive or VPN lockdown is enabled, VPN routing policy can still override or capture traffic (see the DNS & VPN notes below).

</details>

<details>
<summary><strong>Rules disappear after reboot</strong></summary>

Check section 3 (`/data/adb/multiroute/last_boot_sync.log`) in **Tools → Runtime logs**, and confirm your root manager executes `/data/adb/service.d/` scripts on this ROM. Boot recovery restores routing rules when interfaces become available; it does not connect Secondary Wi-Fi.

</details>

<details>
<summary><strong>Secondary Wi-Fi is missing or fails to connect</strong></summary>

1. Check detected hardware capability in **Tools → Dual Wi-Fi Manager** and keep Connection Scheme set to **Auto** unless testing a specific method (the AOSP overlay option requires Android 13+). Root access cannot add dual-STA concurrency if hardware or firmware lacks support.
2. Save the target Wi-Fi network in system Wi-Fi settings before selecting it as Secondary Wi-Fi.
3. If two access points share the same band on a hardware configuration that rejects same-band pairing, try an access point on a complementary band (e.g., 2.4 GHz + 5 GHz).

</details>

<details>
<summary><strong>DNS behavior or VPN interaction differs from expectations</strong></summary>

MultiRoute redirects **IPv4 UDP/TCP port 53** to the selected channel's DNS server, probes IPv6 kernel capabilities (`ip -6 rule`, `ip6tables -t filter`, `ip6tables -t nat`) for 3-tier IPv6 DNS handling (`ip6tables -t nat` DNAT / `filter` REJECT / `ip -6 rule` unreachable) plus optional per-app IPv6 disable, and verifies per-channel DNS egress/leaks. **Private DNS (DoT, port 853)** and **DoH** are not rewritten. With an active VPN (`tun0`):
- **VPN access control / split-tunneling rules**: When the LSPosed module is active, apps explicitly assigned to a physical channel are automatically excluded from non-lockdown `VpnService` UID ranges—equivalent to excluding them in the VPN app's bypass list—to prevent VPN DNS/Fake-IP interception (with UI fallback hints when the module is inactive or VPN lockdown is enabled). Do not assign an app to `tun0` in MultiRoute if you already excluded it inside the VPN app, and note that app pickers restrict VPN owner UIDs and recognized VPN clients from selecting VPN channels to reduce routing loops.
- **Local HTTP proxy and Fake-IP hot-switching**: Some VPN apps (such as Clash/FlClash clients) expose a system local HTTP proxy (for example, `127.0.0.1:7890`). An already-open browser or app hot-switched to a physical channel may temporarily continue using that proxy or cached Fake-IP addresses (`198.18.0.0/16`); force-stop and reopen the app to establish a direct physical connection (MultiRoute also shows an in-app hint when an active VPN exposes a system HTTP proxy).

</details>

<details>
<summary><strong>Hotspot VPN clients have slow loading, missing images, or stale egress IP after switching proxy nodes</strong></summary>

- **Supported VPN types**: Hotspot VPN sharing dynamically matches any VPN interface registered with Android `ConnectivityManager` (`tun*`, `wg*`, `ppp*`, etc.—not limited to `tun0`). Root `TPROXY` transparent-proxy modules intercept packets directly in `PREROUTING` and do not use interface-based sharing.
- **DNS poisoning & missing images**: MultiRoute DNATs IPv4 port 53 to the VPN DNS server and fast-rejects IPv6 `53/853` queries on tethered `INPUT` to prevent bypass. If the VPN client on the phone (e.g., Clash/FlClash) uses `redir-host` with plaintext UDP foreign DNS, downstream clients can still receive poisoned IPs; enable **`fake-ip`** mode (or encrypted DoH/DoT with domain Sniffer) in the VPN client.
- **Stale egress IP after switching nodes**: Existing TCP / HTTP2 / QUIC connections on tethered clients may stay pinned to the previous proxy outbound; enable "close connections on node switch" or clear active connections in the VPN client.
- **Behavior when VPN disconnects**: By default, sharing rules are cleaned up and hotspot traffic falls back to the default upstream. Enable **Block hotspot if VPN disconnects** in Hotspot Management to prevent WAN leaks (clients explicitly pinned to physical channels remain unaffected).

</details>

<details>
<summary><strong>Using an eBPF transparent proxy</strong></summary>

Assigning a physical channel tells the kernel which network interface to prefer for an app. If a transparent proxy intercepts traffic only on other interfaces, the app may still connect directly. Open diagnostics from the top bar to inspect interface interception and cgroup attachments, then test with a new connection from the target app.

For live switching with a Clash-compatible controller, open **Tools → Transparent proxy upstream** and expand **Switch proxy upstream**. Enter the local controller port and secret, choose the manual selector that handles the traffic, and map the channels to its outbounds. Use **Network Channels → Transparent proxy upstream** to switch the selector's outbound. The secret defaults to session-only and can be saved encrypted on this device.

To configure an app, open its channel picker under **App Routing** and choose a channel under **Proxy egress rule**. Enter the outbound name in the picker the first time you use that channel. Each outbound must already exist in the proxy and be bound to the target interface. You can also manage mappings under **Tools → Transparent proxy upstream → Multi-channel gateway**.

If the app already has a physical route, the proxy egress is saved as a draft and the current route stays active. To export that draft, set the app to follow system routing and check that a scenario does not override it.

After saving a proxy egress, select **View export preview** in the app's channel picker to check that app first. In the gateway tool, choose **sing-box JSON** or **Mihomo YAML**, then select **Preview export**. Review which apps, channels, and outbounds will be exported and why other entries were skipped. Save the file and merge `route.rules` or `rules` into the proxy configuration. Preserve the priority of DNS, direct, and blocking rules, and place UID rules before the general fallback. Apply the configuration and test a new connection from the target app. Setup and export work without a Clash controller. Export again after changing app routes, UIDs, interfaces, or outbound mappings.

NetProxy's local `socket_assign` mode follows the default interface. An app assigned directly to another interface may bypass interception. For those physical assignments, try NetProxy's **local** `cgroup` mode. Shared-network settings are independent. [NetProxy transparent proxy guide](https://netproxy.store/guide/transparent-proxy)

</details>

<details>
<summary><strong>Choosing per-app Wi-Fi egress in an Android VPN</strong></summary>

**Client requirements.** The client must support binding proxy outbounds to Android networks and declare `io.github.linoleic.multiroute.vpn_gateway_version=1` in its app manifest. Testing used a locally patched FlClash 0.9.4 development build (`2026110401`). The test APK is unpublished. Official FlClash APKs and other clients have yet to be verified. [Upstream FlClash source revision](https://github.com/chen08209/FlClash/commit/afe7136002271fd64f098b154e7fff40be721eb8)

**Verified scope.** Two apps made IPv4 HTTPS connections over separate Wi-Fi networks on Android 16 (HyperOS 3). This export format supports Wi-Fi egress. IPv6, UDP, other OS versions, and other device configurations have yet to be verified.

Connect a compatible Mihomo VPN client to enable the **Mihomo (Android VPN)** gateway format. Include the target apps in the VPN client, then select a **Proxy egress rule** for each app in MultiRoute. Leave the app on system routing or select that VPN as its channel.

The preview includes apps whose UIDs are in the active VPN's coverage and have no conflicting physical route. Use a distinct existing outbound for each Wi-Fi network. Follow the exported comments to set `interface-name: android-vpn:<interface>` on each outbound, then merge the UID rules into the client configuration.

</details>

<details>
<summary><strong>Wi-Fi band is not shown, or Public-IP probe times out</strong></summary>

- **Band not shown**: Neither Android's platform API nor the `dumpsys` fallback reported frequency data for that interface.
- **Probe timeout**: The channel may lack Internet reachability or access to the selected endpoint; switch presets or configure another reachable URL in **Settings**.

</details>

<details>
<summary><strong>Known limitations</strong></summary>

- Routing rules install both IPv4 and IPv6 kernel tables without a userspace VPN; IPv4 port 53 is redirected to the channel resolver while IPv6 DNS uses kernel-probed 3-tier handling (`ip6tables -t nat` / `filter` / `ip -6 rule`) plus optional per-app IPv6 disable, leaving Private DNS (DoT) and DoH untouched.
- Cloned-app lookup uses root package listing, displays numeric space IDs (e.g., `(999)`), and covers ROMs where clones run as real Android users.
- Secondary cellular controls require two active SIMs, manage only the non-default data SIM without changing the default data SIM, and keep boot auto-start off by default (optional in the secondary SIM panel); actual dual-data behavior depends on device hardware, carrier, and ROM handling of `mobile_data_preferred_uids`.
- Outside supported Xiaomi hooks, secondary Wi-Fi screen-off recovery relies on a foreground service monitor and cannot override hardware or firmware Doze behavior.

</details>

---

## Related Documentation

- [Architecture & Technical Reference](ARCHITECTURE.md) ([简体中文](ARCHITECTURE_CN.md))
- [Building & Releasing](BUILDING.md) ([简体中文](BUILDING_CN.md))
- [Changelog](CHANGELOG.md)

## Disclaimer

This is a **root** networking module that modifies kernel routing rules and injects into the system framework. Use it at your own risk. Sending traffic over cellular or sharing mobile data over hotspot may incur carrier charges and may conflict with carrier terms. Keep a way to recover (recovery boot or disabling the module) before experimenting.

## Privacy

- **No telemetry**: MultiRoute has no analytics, crash-reporting, telemetry, or advertising backend and does not require an account.
- **Local storage & app list**: Configuration is stored in app-private storage (backups exclude Wi-Fi passwords, logs, and wireless ADB automation settings, while wireless ADB status and rolling logs stay in app `noBackupFilesDir`); `QUERY_ALL_PACKAGES` is used only to list installed apps and clone spaces locally.
- **User-controlled outbound requests**: Channels public-IP and manual RTT probes run only when initiated by the user, and manual update checks in **About** query `xposed_update.json` on GitHub only when tapped. Optional connectivity validation under Auto-Failover sends a single HTTP 204 request only when a channel connects or recovers (with no continuous background polling and no device IDs, app lists, or rules) and makes no requests when turned off. Optional foreground-only RTT auto-probing is **off by default**; when enabled, it sends 0-byte HTTP 204 requests only while the Channels tab is visible in the foreground, and sends no automatic requests when off.
- **Root usage**: `su` is used for routing/DNS rules, boot scripts, Dual Wi-Fi / Hotspot / ADB operations, interface traffic counters, and diagnostic snapshots (see [Architecture](ARCHITECTURE.md#privacy--network-activity) for details).

## License & Acknowledgements

Licensed under [GNU General Public License v3.0](LICENSE). Built with [LibXposed API](https://github.com/libxposed), [LSPosed](https://github.com/LSPosed/LSPosed), Jetpack Compose, and Material 3.
