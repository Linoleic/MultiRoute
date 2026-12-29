# MultiRoute Automation API

[English](AUTOMATION.md) | [简体中文](AUTOMATION_CN.md)

MultiRoute exposes a local, opt-in automation API so tools such as **Tasker**, **MacroDroid**, **Automate**, **Termux**, and **ADB** scripts can control routing policies, scenarios, hotspot/tethering, wireless debugging, and inspect structured diagnostics.

---

## 1. Security Model

- **Disabled by default**: Both endpoints reject every call with `code="disabled"` until you turn on the master switch in **Tools → Automation Control**.
- **Isolated credentials**: The master switch, Root/Shell exemption toggle, API token, and audit log live in a dedicated `multiroute_automation` SharedPreferences file and are **excluded from Config Backup / Restore**.
- **Token verification**: A 32-character random token is generated with `SecureRandom` and verified in constant time (`MessageDigest.isEqual`). You can reveal, copy, or rotate it from the UI.
- **Root / Shell UID exemption (`ContentProvider` only)**: When **Allow Root / Shell without Token** is enabled (default on), calls to `AutomationProvider` from UID `0` (Root) or UID `2000` (ADB Shell) do not need `token`. Normal app UIDs must always pass a valid `token`.
- **Broadcast always requires Token**: `AutomationReceiver` never grants UID exemption because Broadcast callers cannot be reliably authenticated on Android.
- **Audit log**: The latest 30 requests (source, command, result, error code, timestamp) are recorded in the in-app ring buffer without storing the token.
- **Freeze-thaw compatibility**: On HyperOS / aggressive background restriction ROMs, `ContentProvider.call` allows the system to wake/thaw MultiRoute synchronously even when its UI is closed.
- **No secret leakage**: Query and diagnostic commands never return Wi-Fi passphrases, VPN secrets/proxy credentials, or API tokens.

---

## 2. Invocation Protocols

### A. ContentProvider (Synchronous — Recommended for Root / ADB / Termux)

- **URI**: `content://io.github.linoleic.multiroute.automation`
- **Authority**: `io.github.linoleic.multiroute.automation`
- **Method**: `<cmd>`
- **Command template**:
  ```sh
  content call --uri content://io.github.linoleic.multiroute.automation --method <cmd> [--extra <key>:s:<value> ...]
  ```
- **Timeout**: `15s` for standard commands, `30s` for `probe_channel`.
- **Return format**: Synchronous `Bundle`:

| Key | Type | Description |
| :--- | :--- | :--- |
| `ok` | `Boolean` | `true` on success, `false` on auth/parse/runtime failure |
| `code` | `String` | `"ok"` or an error code (see [Error Codes](#5-error-codes)) |
| `message` | `String` | Human-readable summary |
| `data` | `String` (optional) | JSON payload for query, probe, and reset commands |

### B. BroadcastReceiver (Tasker / MacroDroid / Automate)

- **Action**: `io.github.linoleic.multiroute.ACTION_AUTOMATION`
- **Package**: `io.github.linoleic.multiroute`
- **Class**: `com.multiroute.automation.AutomationReceiver`
- **Required extras**:
  - `cmd` (`String`): command name
  - `token` (`String`): API token from **Tools → Automation Control**
- **Optional extras**: command parameters as `String` (booleans accept `true/false`, `1/0`, `on/off`, `yes/no`, case-insensitive).

Use an explicit ordered broadcast to receive the JSON response in `resultData`. The result code is `Activity.RESULT_OK` on success and `Activity.RESULT_CANCELED` on failure. Ordinary broadcasts have no reply.

---

## 3. Control & Routing Commands (10)

| Command (`cmd`) | Parameters | Description |
| :--- | :--- | :--- |
| `set_pause` | `paused=<bool>` **or** `toggle=<bool>` | Pause/resume all routing globally and sync kernel rules. |
| `set_scenario` | `mode=auto\|manual\|disabled`, optional `id=<id>` or `name=<name>`, optional `action=replace\|add\|remove\|toggle` (default `replace`) | Switch scenario selection mode or manually apply/toggle a scenario plan. Omitting `mode` while passing `id`/`name` implies `mode=manual`. |
| `set_app_route` | `package` (or `rule_key`), `target=<target>` | Assign an app (or clone `pkg@999`) to a channel/policy and resync. |
| `set_app_block` | `package` (or `rule_key`), `blocked=<bool>` | Independently enable or clear an app's Internet block and resync. |
| `set_app_ipv6` | `package` (or `rule_key`), `disabled=<bool>` | Enable/disable per-app IPv6 (`unreachable`) and resync. |
| `sync_rules` | *(none)* | Trigger a full kernel policy routing resynchronization. |
| `set_wireless_adb` | `enabled=<bool>`, optional `mode=tls\|tcp`, optional `port=1024..65535` | Enable/disable Wireless Debugging without turning off automation. |
| `set_hotspot` | `enabled=<bool>`, optional `type=wifi\|usb` (default `wifi`) | Headlessly start or stop Wi-Fi hotspot / USB tethering. |
| `set_hotspot_upstream` | `target=<target>`, optional `vpn_kill_switch=<bool>` | Set hotspot upstream (`default`, `cellular`, `sub:<id>`, interface name, or VPN id/iface). |
| `get_status` | *(none)* | Return a compact JSON summary of current state. |

### Route Targets and Independent Blocks

| Alias | Canonical Value | Meaning |
| :--- | :--- | :--- |
| `default` | `default` | System default routing |
| `block` | `policy:block` | Enable the independent Internet block. IPv4 only without `ip -6 rule`. |
| `wifi_only` / `wifi-only` | `policy:wifi_only` | Fail-closed Wi-Fi only (no cellular fallback) |
| `vpn_only` / `vpn-only` | `policy:vpn_only` | Fail-closed VPN only |
| `<channelId>` / `<iface>` | *(unchanged)* | Specific channel ID (e.g., `vpn:com.example.vpn`, `wlan0`, `sim:<key>`) |

> **Cloned / work-profile apps**: Use `rule_key` (or `package`) in `<pkg>@<userId>` format, e.g., `com.tencent.mm@999`.

`set_app_route` with any non-block target changes the route and preserves the current independent block state. Previously, `set_app_route target=default` also cleared the block; it no longer does. Use `set_app_block` with `blocked=false` to clear the block.

`set_hotspot` requires both a bridge acknowledgement and confirmation of the requested tethering state. For `set_hotspot_upstream`, `hotspot_upstream_failed` means the physical write was not confirmed and VPN sharing settings were left unchanged. `hotspot_settings_failed` indicates a VPN settings save failure. `hotspot_policy_failed` means the target was saved but policy application failed.

### `get_status` Response (`data` JSON)

`hotspotActive` reports the Wi-Fi hotspot state at query time. `hotspotUpstream` reports the saved physical target, which may differ from the current route. Either field is `null` if its source is unavailable.

```json
{
  "routingPaused": false,
  "scenarioMode": "auto",
  "manualScenarioIds": [],
  "activeScenarios": ["Office Wi-Fi"],
  "configuredAppsCount": 12,
  "blockedAppsCount": 1,
  "onlineChannels": ["wlan0", "rmnet_data0"],
  "hotspotActive": false,
  "hotspotUpstream": "default",
  "hotspotVpnShare": "",
  "wirelessAdbMode": "tls"
}
```

---

## 4. Developer, Diagnostics & Testing Commands (7)

These commands are intended for debugging, regression checks, and scripting. They are **not** shown as form chips in the in-app template builder so the UI stays concise.

### `list_channels`

Returns all active channels (including Wi-Fi, cellular, VPN, Ethernet, and hotspot downlinks).

- **Parameters**: none
- **`data` JSON**:
  ```json
  {
    "count": 1,
    "channels": [
      {
        "id": "wlan0",
        "interfaceName": "wlan0",
        "transportType": "WLAN",
        "shortName": "wlan0 (Office)",
        "ssid": "Office",
        "frequencyMhz": 5180,
        "ipAddress": "192.168.1.20",
        "allIpAddresses": ["192.168.1.20"],
        "gateway": "192.168.1.1",
        "dnsServers": ["192.168.1.1"],
        "mtu": 1500,
        "isMetered": false,
        "isDefault": true,
        "isValidated": true,
        "isHotspot": false,
        "isVpn": false,
        "vpnOwnerUid": -1,
        "vpnOwnerPackage": null,
        "vpnAppLabel": null,
        "underlyingIface": null,
        "vpnHasDefaultRoute": false,
        "cellularLabel": null,
        "subscriptionId": -1,
        "cellularSlot": -1,
        "isDefaultDataSim": false,
        "cellularRestricted": false
      }
    ]
  }
  ```

### `list_rules`

Returns configured base rules, optional effective targets (after active scenario overlays and pause state), resolved UID, and per-app IPv6 disable status.

- **Parameters**:
  - `package` / `rule_key` *(optional)*: inspect a single app/clone
  - `effective` *(optional boolean, default `true`)*: compute effective targets with active scenarios
- **`data` JSON**:
  ```json
  {
    "routingPaused": false,
    "activeScenarios": [],
    "count": 1,
    "rules": [
      {
        "ruleKey": "com.multiroute.probe",
        "uid": 10301,
        "baseTarget": "default",
        "internetBlocked": true,
        "effectiveTarget": "policy:block",
        "ipv6Disabled": true
      }
    ]
  }
  ```

### `list_scenarios`

Lists all scenario profiles, their VPN filter settings, whether each matches the current observation, and whether each is currently active.

While routing is paused, `activeScenarios` is empty and every `isActive` is false. Trigger matches and manual selections are retained.

- **Parameters**: none
- **`data` JSON**:
  ```json
  {
    "routingPaused": false,
    "mode": "auto",
    "manualScenarioIds": [],
    "count": 1,
    "scenarios": [
      {
        "id": "sc_1234",
        "name": "Exclude Tailscale",
        "enabled": true,
        "priority": 10,
        "triggerType": "always",
        "triggerDetail": null,
        "vpnCondition": "connected",
        "vpnFilterMode": "exclude",
        "vpnFilterPackages": ["com.tailscale.ipn"],
        "bypassBaseRules": false,
        "overridesCount": 3,
        "matchesCurrentObservation": false,
        "isActive": false
      }
    ]
  }
  ```
  `triggerType` values: `always`, `ssid` (`triggerDetail.ssids`), `wifi_links` (`triggerDetail.min` / `max`), `cellular_only`, `manual`.

### `get_diagnostics`

Returns structured runtime diagnostics with zero secrets.

- **Parameters**: none
- **`data` JSON**:
  ```json
  {
    "rootAvailable": true,
    "routingPaused": false,
    "moduleState": {
      "status": "active",
      "isLoadedInSystemServer": true,
      "isFullyOperational": true,
      "beaconVersionCode": 10450,
      "beaconBuildId": "abc1234",
      "beaconStage": "ready",
      "beaconPid": 1234
    },
    "ipv6Capabilities": {
      "probed": true,
      "ip6Rule": true,
      "ip6RuleDport": true,
      "ip6tablesFilter": true,
      "ip6tablesMangle": true,
      "ip6tablesNat": false,
      "canDisableIpv6PerApp": true,
      "canIpv6DnsDnat": false,
      "primaryDnsMode": "filter_reject_l2"
    },
    "transparentProxy": {
      "hasActiveEvidence": false,
      "prefersMihomoFormat": false,
      "detectedProcesses": [],
      "cgroupStatus": "available",
      "singBoxHookCount": 0,
      "singBoxSocketProgramHeld": false,
      "socketStatus": "skipped_no_known_process",
      "establishedSockets": 0,
      "interfaces": [
        {
          "interfaceName": "wlan0",
          "checked": true,
          "singBoxLocalTcPresent": false,
          "unattributedBpfPresent": false,
          "platformBpfPresent": true
        }
      ]
    },
    "activeFailoverMap": {}
  }
  ```

### `probe_channel`

Runs reachability/RTT (`probeSingleChannelHealth`) and dual-stack IPv4/IPv6 public egress (`testSingleChannelEgress`) checks concurrently on one channel or all non-hotspot channels.

- **Parameters**:
  - `target` *(optional)*: channel `id` or kernel `interfaceName` (omit to probe all non-hotspot channels)
- **`data` JSON**:
  ```json
  {
    "count": 1,
    "results": [
      {
        "id": "wlan0",
        "interfaceName": "wlan0",
        "transportType": "WLAN",
        "reachable": true,
        "rttMs": 28,
        "hasLocalIpv6": true,
        "ipv4": {
          "ip": "203.0.113.10",
          "location": "Example",
          "asnOrg": "AS64500",
          "latencyMs": 140,
          "serverName": "Cloudflare Trace",
          "usedFallback": false
        },
        "ipv6": null,
        "ipv4Error": null,
        "ipv6Error": "Timeout"
      }
    ]
  }
  ```

### `reset_app`

Reset base routing, independent Internet blocks and IPv6 restrictions for one app or, with confirmation, all apps. Clear routing rules in the App routing menu removes base routes only. Both actions retain scenarios.

- **Parameters**:
  - Single app: `package` (or `rule_key`)
  - Clear all: `all=true` **and** `confirm=true` *(omitting `confirm=true` returns `code="confirm_required"`)*
- **`data` JSON** (single app):
  ```json
  {
    "ruleKey": "com.multiroute.probe",
    "target": "default",
    "ipv6Disabled": false
  }
  ```

### `get_app_traffic`

Reads kernel `MULTIROUTE_STATS` / `MULTIROUTE_STATS_IN` bidirectional counters for an app and verifies outbound traffic against its expected effective egress interface.

- **Parameters**:
  - `package` (or `rule_key`) *(required)*
- **`data` JSON**:
  ```json
  {
    "ruleKey": "com.multiroute.probe",
    "uid": 10301,
    "expectedInterface": "wlan0",
    "verification": "VERIFIED",
    "totalBytes": 4096,
    "txBytes": 1024,
    "rxBytes": 3072,
    "totalPackets": 12,
    "breakdown": [
      {
        "interfaceName": "wlan0",
        "bytes": 4096,
        "txBytes": 1024,
        "rxBytes": 3072,
        "packets": 12,
        "txPackets": 6,
        "rxPackets": 6,
        "sharePercent": 100
      }
    ]
  }
  ```
  `verification` values: `VERIFIED`, `MIXED`, `MISMATCH`, `NO_TRAFFIC`, `UNKNOWN`.

Bytes, packets and interface shares remain cumulative. Verification uses only packets sent since the current egress took effect. Syncing the same egress keeps the verification window. After a switch, `NO_TRAFFIC` means no new outbound packets. `UNKNOWN` means the route has not been confirmed since process startup, there is no verifiable egress, or the counters are inconsistent.

---

## 5. Error Codes

| `code` | Cause |
| :--- | :--- |
| `ok` | Command succeeded |
| `disabled` | Master switch is OFF in **Tools → Automation Control** |
| `invalid_token` | Missing or incorrect token (or Root/Shell exemption disabled) |
| `missing_command` | Empty command name |
| `unknown_command` | Unrecognized `cmd` / `method` |
| `missing_param` | Required parameter missing |
| `invalid_param` | Invalid boolean, mode, action, or port range |
| `ipv6_block_unverified` | Block saved, IPv6 blocking unavailable or unverified |
| `scan_failed` | Incomplete profile scan, retry later |
| `confirm_required` | `reset_app` called with `all=true` without `confirm=true` |
| `invalid_rule_key` | Malformed `package` / `rule_key` |
| `invalid_target` | Unsupported routing target or hotspot upstream |
| `app_not_found` | Package/clone UID could not be resolved (and no stored rule exists for `reset_app`) |
| `channel_not_found` | `probe_channel` `target` did not match any active non-hotspot channel |
| `scenario_not_found` | Scenario `id` or `name` did not match any profile |
| `ambiguous_scenario_name` | Multiple scenarios share the same `name`; pass `id` instead |
| `sync_failed` | Rule persistence succeeded, but kernel resynchronization returned failure |
| `hotspot_failed` | Tethering start/stop returned an error |
| `timeout` | Command exceeded `15s` (`30s` for `probe_channel`) |
| `no_context` | Provider context unavailable |

---

## 6. Recipes

### Tasker (Send Intent)

1. Action: `System → Send Intent`
2. Configure:
   - **Action**: `io.github.linoleic.multiroute.ACTION_AUTOMATION`
   - **Package**: `io.github.linoleic.multiroute`
   - **Class**: `com.multiroute.automation.AutomationReceiver`
   - **Target**: `Broadcast Receiver`
   - **Extra 1**: `cmd:set_app_route`
   - **Extra 2**: `token:<YOUR_TOKEN>`
   - **Extra 3**: `package:com.example.app`
   - **Extra 4**: `target:wifi_only`

### MacroDroid (Send Intent)

1. Action: `Connectivity / Device Actions → Send Intent`
2. **Target**: `Broadcast`
3. **Action**: `io.github.linoleic.multiroute.ACTION_AUTOMATION`
4. **Package**: `io.github.linoleic.multiroute`
5. **Class**: `com.multiroute.automation.AutomationReceiver`
6. Add String extras: `cmd`, `token`, plus command parameters.

### ADB / Termux (Root Shell)

```sh
# Query diagnostics
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method get_diagnostics"

# List all active channels
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method list_channels"

# Probe wlan0 egress & latency
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method probe_channel --extra target:s:wlan0"

# Inspect a single app's configured & effective rule
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method list_rules --extra package:s:com.multiroute.probe"

# Check kernel traffic verification for an app
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method get_app_traffic --extra package:s:com.multiroute.probe"

# Block and unblock the probe while preserving its route and IPv6 setting
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method set_app_block --extra package:s:com.multiroute.probe --extra blocked:b:true"
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method set_app_block --extra package:s:com.multiroute.probe --extra blocked:b:false"

# Clear ALL rules (explicit confirmation required)
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method reset_app --extra all:s:true --extra confirm:s:true"
```
