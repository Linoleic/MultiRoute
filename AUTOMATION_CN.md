# MultiRoute 自动化控制接口文档

[English](AUTOMATION.md) | [简体中文](AUTOMATION_CN.md)

MultiRoute 提供默认关闭、本地鉴权的自动化控制接口，供 **Tasker**、**MacroDroid**、**Automate**、**Termux** 与 **ADB** 脚本控制分流策略、场景方案、热点与无线调试，并获取结构化诊断与回归测试数据。

---

## 1. 安全模型

- **默认关闭**：在 **工具 → 自动化控制** 打开总开关前，所有请求均返回 `code="disabled"`。
- **凭据隔离**：总开关、Root/Shell 免 Token 开关、API Token 与审计日志保存在独立的 `multiroute_automation` SharedPreferences 中，**不会**随配置备份导出或恢复。
- **Token 校验**：使用 `SecureRandom` 生成 32 位随机 Token，并以常量时间比较（`MessageDigest.isEqual`）；可在 UI 中显示、复制或重置。
- **Root / Shell 免 Token（仅限 `ContentProvider`）**：开启「允许 Root / Shell 免 Token 调用」后，UID `0`（Root）或 UID `2000`（ADB Shell）调用 `AutomationProvider` 无需传入 `token`；其他普通应用 UID 仍必须提供有效 `token`。
- **Broadcast 始终强制校验 Token**：由于 Android 无法可靠认证广播发送方 UID，`AutomationReceiver` 绝不豁免 Token。
- **调用审计**：最近 30 条请求（来源、命令、结果、错误码、时间）记录在本地环形缓冲中，绝不落盘 Token。
- **墓碑冻结穿透**：在 HyperOS 等激进冻结后台的 ROM 上，`ContentProvider.call` 可由系统直接解冻并同步唤醒 MultiRoute，无需保持界面在前台。
- **隐私保护**：所有查询与诊断命令均不会返回 Wi-Fi 密码、VPN 密钥/代理凭据或 API Token。

---

## 2. 调用方式

### A. ContentProvider（同步返回 — 推荐 Root / ADB / Termux 使用）

- **URI**：`content://io.github.linoleic.multiroute.automation`
- **Authority**：`io.github.linoleic.multiroute.automation`
- **Method**：`<cmd>`
- **命令格式**：
  ```sh
  content call --uri content://io.github.linoleic.multiroute.automation --method <cmd> [--extra <key>:s:<value> ...]
  ```
- **超时时间**：常规命令 `15s`，`probe_channel` 为 `30s`。
- **返回结构**（同步 `Bundle`）：

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `ok` | `Boolean` | `true` 表示成功，`false` 表示鉴权/参数/执行失败 |
| `code` | `String` | `"ok"` 或错误码（见 [错误码表](#5-错误码)） |
| `message` | `String` | 可读摘要信息 |
| `data` | `String`（可选） | 查询、探测与重置命令返回的 JSON 字符串 |

### B. BroadcastReceiver（Tasker / MacroDroid / Automate）

- **Action**：`io.github.linoleic.multiroute.ACTION_AUTOMATION`
- **Package**：`io.github.linoleic.multiroute`
- **Class**：`com.multiroute.automation.AutomationReceiver`
- **必传 Extra**：
  - `cmd`（`String`）：命令名称
  - `token`（`String`）：在 **工具 → 自动化控制** 中获取的 API Token
- **可选 Extra**：各命令参数（布尔值不区分大小写，支持 `true/false`、`1/0`、`on/off`、`yes/no`）。

需要回执时，请向上述组件发送有序广播。成功返回 `Activity.RESULT_OK`，失败返回 `Activity.RESULT_CANCELED`，可从 `resultData` 读取 JSON 结果。普通广播不返回结果。

---

## 3. 控制与分流命令（10 条）

| 命令 (`cmd`) | 参数 | 说明 |
| :--- | :--- | :--- |
| `set_pause` | `paused=<bool>` **或** `toggle=<bool>` | 全局暂停/恢复分流并同步内核规则。 |
| `set_scenario` | `mode=auto\|manual\|disabled`，可选 `id=<id>` 或 `name=<name>`，可选 `action=replace\|add\|remove\|toggle`（默认 `replace`） | 切换场景模式或手动应用/叠加/取消场景方案。仅传 `id`/`name` 时默认 `mode=manual`。 |
| `set_app_route` | `package`（或 `rule_key`），`target=<target>` | 为应用（或分身 `pkg@999`）设置分流目标/快捷策略并重同步。 |
| `set_app_block` | `package`（或 `rule_key`），`blocked=<bool>` | 独立启用或解除应用禁网并重同步。 |
| `set_app_ipv6` | `package`（或 `rule_key`），`disabled=<bool>` | 开关单应用禁用 IPv6（`unreachable`）并重同步。 |
| `sync_rules` | *（无）* | 触发一次完整内核策略路由重同步。 |
| `set_wireless_adb` | `enabled=<bool>`，可选 `mode=tls\|tcp`，可选 `port=1024..65535` | 启停无线调试（关闭时不会关闭自动化接口）。 |
| `set_hotspot` | `enabled=<bool>`，可选 `type=wifi\|usb`（默认 `wifi`） | 后台无界面启停 Wi-Fi 热点或 USB 共享。 |
| `set_hotspot_upstream` | `target=<target>`，可选 `vpn_kill_switch=<bool>` | 设置热点上游（`default`、`cellular`、`sub:<id>`、网卡名或 VPN ID/网卡）。 |
| `get_status` | *（无）* | 返回当前运行状态摘要 JSON。 |

### 分流目标与独立禁网

| 别名 | 规范值 | 含义 |
| :--- | :--- | :--- |
| `default` | `default` | 跟随系统默认 |
| `block` | `policy:block` | 启用独立禁网。缺少 `ip -6 rule` 时仅阻断 IPv4。 |
| `wifi_only` / `wifi-only` | `policy:wifi_only` | 仅限 Wi-Fi（无 Wi-Fi 时阻断，不回退蜂窝） |
| `vpn_only` / `vpn-only` | `policy:vpn_only` | 仅限 VPN（无可用 VPN 时阻断防泄露） |
| `<channelId>` / `<iface>` | *（原样）* | 指定通道 ID（如 `vpn:com.example.vpn`、`wlan0`、`sim:<key>`） |

> **应用分身 / 工作资料**：`rule_key`（或 `package`）支持 `<包名>@<userId>` 格式，例如 `com.tencent.mm@999`。

`set_app_route` 使用非 `block` 目标时只修改分流目标，并保留当前独立禁网状态。旧行为中 `set_app_route target=default` 会同时解除禁网，现在不会。使用 `set_app_block` 的 `blocked=false` 解除禁网。

`set_hotspot` 需要桥接回执和系统共享状态双重确认。`set_hotspot_upstream` 返回 `hotspot_upstream_failed` 表示物理上游写入未确认，VPN 共享设置保持不变。`hotspot_settings_failed` 表示 VPN 共享设置保存失败。`hotspot_policy_failed` 表示目标已保存，但策略应用失败。

### `get_status` 返回示例（`data` JSON）

`hotspotActive` 表示查询时的 Wi-Fi 热点状态。`hotspotUpstream` 表示保存的物理上游目标，可能与实际出口不同。无法读取时，对应字段为 `null`。

```json
{
  "routingPaused": false,
  "scenarioMode": "auto",
  "manualScenarioIds": [],
  "activeScenarios": ["办公室 Wi-Fi"],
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

## 4. 开发、诊断与回归测试命令（7 条）

以下接口面向开发调试、自动化回归测试与脚本巡检，**不会**展开到 App 内置模板按钮中，以保持界面简洁。

### `list_channels`

返回全部在线通道详情（Wi-Fi、蜂窝、VPN、以太网与热点下行）。

- **参数**：无
- **`data` JSON**：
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

查询基础分流规则、场景叠加后的最终生效目标（可选）、UID 与 `ipv6Disabled` 状态。

- **参数**：
  - `package` / `rule_key`（可选）：仅查询单个应用或分身
  - `effective`（可选布尔，默认 `true`）：是否叠加当前场景与暂停状态计算生效目标
- **`data` JSON**：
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

列出全部场景方案、VPN 条件与过滤范围、是否命中当前网络状态，以及当前是否生效。

全局暂停时，`activeScenarios` 为空，所有方案的 `isActive` 均为 `false`。条件匹配结果和手动选择仍会保留。

- **参数**：无
- **`data` JSON**：
  ```json
  {
    "routingPaused": false,
    "mode": "auto",
    "manualScenarioIds": [],
    "count": 1,
    "scenarios": [
      {
        "id": "sc_1234",
        "name": "排除 Tailscale",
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
  `triggerType` 取值：`always`、`ssid`（`triggerDetail.ssids`）、`wifi_links`（`triggerDetail.min` / `max`）、`cellular_only`、`manual`。

### `get_diagnostics`

返回无敏感信息的结构化运行诊断。

- **参数**：无
- **`data` JSON**：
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

对指定通道（或全部非热点通道）并发执行连通延迟探测（`probeSingleChannelHealth`）与双栈 IPv4/IPv6 公网出口探测（`testSingleChannelEgress`）。

- **参数**：
  - `target`（可选）：通道 `id` 或网卡名 `interfaceName`（省略则探测全部非热点通道）
- **`data` JSON**：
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

重置指定应用的基础分流、独立禁网和 IPv6 限制。确认后可重置所有应用。分流规则页右上角菜单中的「清空分流规则」只清空基础分流。两者均保留场景。

- **参数**：
  - 单应用：`package`（或 `rule_key`）
  - 清空全部：`all=true` **且必须同时传** `confirm=true`（缺少确认返回 `code="confirm_required"`）
- **`data` JSON**（单应用）：
  ```json
  {
    "ruleKey": "com.multiroute.probe",
    "target": "default",
    "ipv6Disabled": false
  }
  ```

### `get_app_traffic`

读取内核 `MULTIROUTE_STATS` / `MULTIROUTE_STATS_IN` 分网卡双向流量计数，并与当前生效预期出口比对校验。

- **参数**：
  - `package`（或 `rule_key`）（必传）
- **`data` JSON**：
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
  `verification` 取值：`VERIFIED`、`MIXED`、`MISMATCH`、`NO_TRAFFIC`、`UNKNOWN`。

累计字节数、包数和接口占比保留历史流量。核验只看当前出口生效后的新增发送包。同一出口重复同步保留核验结果。切换出口后没有新增发送包时返回 `NO_TRAFFIC`。进程重启后尚未同步、没有可核验的出口或计数异常时返回 `UNKNOWN`。

---

## 5. 错误码

| `code` | 原因 |
| :--- | :--- |
| `ok` | 执行成功 |
| `disabled` | **工具 → 自动化控制** 总开关处于关闭状态 |
| `invalid_token` | Token 缺失或错误（或未开启 Root/Shell 免 Token） |
| `missing_command` | 未提供命令名 |
| `unknown_command` | 未知的 `cmd` / `method` |
| `missing_param` | 缺少必填参数 |
| `invalid_param` | 布尔值、模式、动作或端口范围非法 |
| `ipv6_block_unverified` | 禁网已保存，IPv6 阻断不可用或未验证 |
| `scan_failed` | 用户资料扫描不完整，请重试 |
| `confirm_required` | `reset_app` 传入 `all=true` 但缺少 `confirm=true` |
| `invalid_rule_key` | `package` / `rule_key` 格式非法 |
| `invalid_target` | 不支持的分流目标或热点上游 |
| `app_not_found` | 无法解析该包名/分身的 UID（且 `reset_app` 时无已保存规则） |
| `channel_not_found` | `probe_channel` 的 `target` 未匹配到在线非热点通道 |
| `scenario_not_found` | 未找到对应的场景 `id` 或 `name` |
| `ambiguous_scenario_name` | 存在多个同名场景，请改传 `id` |
| `sync_failed` | 配置已写入，但内核规则重同步失败 |
| `hotspot_failed` | 热点或共享启停失败 |
| `timeout` | 执行超时（常规 `15s`，`probe_channel` 为 `30s`） |
| `no_context` | Provider 上下文不可用 |

---

## 6. 常用示例

### Tasker（发送 Intent）

1. 添加动作：`系统 → 发送 Intent`
2. 填写：
   - **Action**：`io.github.linoleic.multiroute.ACTION_AUTOMATION`
   - **Package**：`io.github.linoleic.multiroute`
   - **Class**：`com.multiroute.automation.AutomationReceiver`
   - **Target**：`Broadcast Receiver`
   - **Extra 1**：`cmd:set_app_route`
   - **Extra 2**：`token:<你的 Token>`
   - **Extra 3**：`package:com.example.app`
   - **Extra 4**：`target:wifi_only`

### MacroDroid（发送 Intent）

1. 添加动作：`连接/设备操作 → 发送 Intent`
2. **Target**：`Broadcast`
3. **Action**：`io.github.linoleic.multiroute.ACTION_AUTOMATION`
4. **Package**：`io.github.linoleic.multiroute`
5. **Class**：`com.multiroute.automation.AutomationReceiver`
6. 添加字符串 Extra：`cmd`、`token` 及对应命令参数。

### ADB / Termux（Root Shell）

```sh
# 获取结构化诊断
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method get_diagnostics"

# 列出全部在线通道
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method list_channels"

# 探测 wlan0 延迟与双栈公网出口
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method probe_channel --extra target:s:wlan0"

# 查看单应用基础规则与场景叠加后生效目标
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method list_rules --extra package:s:com.multiroute.probe"

# 读取内核分应用流量与出口校验
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method get_app_traffic --extra package:s:com.multiroute.probe"

# 禁止探针联网，再解除禁网，保留原有分流和 IPv6 设置
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method set_app_block --extra package:s:com.multiroute.probe --extra blocked:b:true"
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method set_app_block --extra package:s:com.multiroute.probe --extra blocked:b:false"

# 清空全部规则（必须显式传 confirm=true）
su -c "content call --uri content://io.github.linoleic.multiroute.automation --method reset_app --extra all:s:true --extra confirm:s:true"
```
