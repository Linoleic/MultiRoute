# MultiRoute

[English](README.md) | [简体中文](README_CN.md)<br>
[技术架构与原理](ARCHITECTURE_CN.md) · [编译与发布](BUILDING_CN.md) · [自动化控制接口](AUTOMATION_CN.md) · [更新日志](CHANGELOG.md)

> 可从 [GitHub Releases](https://github.com/Linoleic/MultiRoute/releases) 下载安装包，或在 **LSPosed 管理器** 的[模块仓库](https://modules.lsposed.org/module/io.github.linoleic.multiroute)直接下载与更新。

[![build](https://github.com/Linoleic/MultiRoute/actions/workflows/build.yml/badge.svg)](https://github.com/Linoleic/MultiRoute/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Linoleic/MultiRoute?label=release)](https://github.com/Linoleic/MultiRoute/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B%20%28%E5%B7%B2%E9%AA%8C%E8%AF%81%2016%20%2F%2017%29-green.svg)](https://developer.android.com)
[![LSPosed](https://img.shields.io/badge/LSPosed-module%20page-orange.svg)](https://modules.lsposed.org/module/io.github.linoleic.multiroute)
[![LibXposed API](https://img.shields.io/badge/LibXposed-min%20101%20%C2%B7%20target%20102-orange.svg)](https://github.com/libxposed)

MultiRoute 是一个 Android LSPosed 模块，提供分应用策略路由（含副卡通道控制与按 SIM 分流）、副 Wi-Fi 连接管理、个人热点与共享管理、通道速率监控及无线调试辅助。不同功能对设备与 ROM 的支持情况有所差异。

> **运行前提**：需要 **Root**（`KernelSU` / `Magisk` / `APatch`）与 **LSPosed**（LibXposed API 101+），作用域需包含**系统框架**（`system`）及 **NetworkStack Tethering** 组件。

---

## 功能简介

- **分应用策略路由与快捷策略**：通过 Linux 内核策略路由为应用分别指定 **主 Wi-Fi**、**副 Wi-Fi**、**移动蜂窝**（双卡支持按 SIM 指定）、**VPN**（按包名持久化并跨 `tunX` 编号变更自动跟随）、**以太网**、**系统默认网络**，或快捷策略（**仅限 Wi-Fi**：无 Wi-Fi 时自动阻断且不回退蜂窝；**禁止联网**：内核级 IPv4/IPv6 `unreachable` 并绕过 VPN），不使用用户态 VPN；物理通道（Wi-Fi / 以太网 / 蜂窝）在系统层支持按 UID 绑定 `NetId`，同时各网卡直连网段保留放行，局域网设备（如 NAS、打印机、投屏）可正常访问，并支持按应用禁用 IPv6（`unreachable`）。
- **分身独立指派与场景方案**：应用分身（如小米 XSpace `(999)`）与工作资料会作为独立条目列出。可将当前分配保存为带主条件（指定 Wi-Fi、双 Wi-Fi 在线、仅蜂窝、始终、仅手动）、可选 **VPN 状态条件**（不限 / VPN 开启时 / VPN 关闭时）及 **VPN 应用范围过滤**（全部 VPN / 仅指定 / 排除指定，例如排除 Tailscale）的场景方案，支持**暂停全部基础分流**、**停用场景 / 全局暂停分流**、拖拽排序与独立全屏方案应用编辑器；命中方案按优先级叠加，网络或 VPN 变化时由系统唤醒（支持 `ContentProvider.call` 直连解冻与前台广播降级）自动重新评估。
- **双 Wi-Fi 管理 (`STA + STA`)**：在主 Wi-Fi 之外建立并切换第二路 Wi-Fi 连接，按 BSSID 与频段区分同名接入点，并显示频段并发提示标签。
- **个人热点上游选择与共享管理**：直接在网络通道中选择个人热点上游（**系统默认**、当前在线物理通道如 **主/副 Wi-Fi**、**以太网**、具体 **SIM 蜂窝**，或按需启用 **默认数据卡**），并在 **工具 → 热点与共享管理** 中启停 Wi-Fi/USB 共享、编辑 SoftAP 配置（含频段与信道选择、IPv4+IPv6 / 仅 IPv4 / 仅 IPv6 地址模式、自定义无连接自动关闭超时、保存后重启与本地扫码二维码）、查看已连设备与分设备流量、按 MAC 禁网/独立分流、共享 VPN 出口（含 DNS 转发、IPv6 防泄漏与可选断线阻断开关）以及开启 AP 客户端隔离与可选固定 TTL。
- **通道监控、拓扑、流量统计与出口探测**：支持列表、自适应纵/横向拓扑与本地 30 天及实时流量统计主视图（适配横屏与平板宽屏双栏/多列布局），查看各网卡实时速率、分时/近 7 天/本月趋势与累计流量，通过 `MULTIROUTE_STATS` 核验应用分流出口，并支持配置通道备用故障转移链、TCP RTT 延迟检测及双栈公网出口与多端连通探测。
- **无线调试辅助与快捷磁贴**：支持 Android 11+ 原生 TLS 模式与传统 TCP 自定义端口模式（`1024..65535`），查看当前活跃调试连接与对端 IP、生成 `adb connect` 连接命令，支持按信任 Wi-Fi 列表自动启停/恢复，并提供系统快捷设置磁贴开关全局分流暂停与无线调试。

---

## 运行环境与兼容性

| 项目 | 要求 |
| :--- | :--- |
| **Root** | KernelSU / Magisk / APatch（策略路由表与底层命令需要 Root） |
| **Xposed 框架** | LSPosed 或实现 LibXposed API 101+ 的兼容框架 |
| **模块作用域** | **系统框架**（`system` / `system_server`）及 **NetworkStack Tethering** 组件 |
| **Android 版本** | Android **11**（`minSdk 30`）及以上 |

| 已验证环境 | 状态 |
| :--- | :--- |
| **Android 17 / Pixel（Google Mainline）** | 已验证热点上行 Hook（`TetheringGoogle` Connectivity APEX）、热点共享管理（Wi-Fi 启停、配置/自定义超时、按设备禁网/分流、VPN 共享、客户端隔离）、场景 VPN 状态条件、应用分流与规则恢复 |
| **Android 17 / HyperOS（手机）** | 已验证双 Wi-Fi、副卡启停与按 SIM 分流、热点共享管理（Wi-Fi/USB `rndis0` 共享、按设备禁网/分流、VPN 共享与断线阻断、流量统计、客户端隔离）、应用与分身分流及规则恢复 |
| **Android 16 / HyperOS（平板）** | 已验证双 Wi-Fi、应用与分身分流、IPv4/IPv6 路由、DNS 改写及规则恢复（无蜂窝硬件） |
| **Android 16 / AOSP** | 已验证已保存副 Wi-Fi 的连接、断开与 IPv4 联网；其余功能未作全面验证 |
| **Android 11 – 15** | ⚠️ 未验证 |
| **Android 7 – 10** | ❌ 不支持（APK 最低要求 Android 11 / SDK 30） |

> 硬件、固件与 ROM 对功能有直接影响：双 Wi-Fi 射频组合、双卡并发数据与热点上游行为不能仅凭 Android 版本判断兼容性。

---

## 安装与使用准备

1. **安装 APK**：从 [Releases](https://github.com/Linoleic/MultiRoute/releases) 下载 `MultiRoute-<VersionCode>-<VersionName>.apk`，或直接在 LSPosed 管理器的仓库列表（`io.github.linoleic.multiroute`）中安装；两者均通过 [`xposed_update.json`](xposed_update.json) 提供更新检查。
2. **启用模块与作用域**：进入 **LSPosed 管理器 → 模块 → MultiRoute**，启用模块并核对作用域（`system` 与 NetworkStack Tethering 包）。APK 内已包含 `scope.list`，支持的管理器通常会自动勾选。
3. **重启系统**：重启设备，或重启系统服务（`su -c 'setprop ctl.restart zygote'`）。
4. **确认激活状态**：打开 MultiRoute 并授予 Root 权限，点击顶栏**模块状态图标**，确认显示为 **「已激活（hook 就绪）」**。
   - 若需要在连接 Wi-Fi 时同时让部分应用走移动数据，请在开发者选项中开启**「移动数据始终保持连接」**。

<details>
<summary>从 1.1.x 升级说明（包名变更）</summary>

自 v1.2 起，模块包名由 `com.multiroute` 改为 `io.github.linoleic.multiroute` 以符合模块仓库包名校验要求：
1. 先卸载旧版 `1.1.x`（原有指派规则不会自动迁移）。
2. 安装新版 APK 后，在 LSPosed 管理器中启用新条目并检查作用域，再删除已卸载的旧条目。

</details>

<details>
<summary>卸载与清理</summary>

1. 先在应用内将热点上游切回**「系统默认」**，关闭热点 VPN 共享并清空热点客户端策略，断开由应用连接的副 Wi-Fi，再执行 **分流规则 → 右上角菜单 → 清空所有应用分流规则**。
2. 若启用过双 Wi-Fi，按需要恢复系统并发设置/Overlay，并删除 `/data/adb/service.d/01-multiroute-dualwifi.sh`（若存在）。
3. 在 LSPosed 管理器中停用模块、卸载应用并重启。
- 若卸载前应用已无法运行，可参考 [手工清理命令](ARCHITECTURE_CN.md#5-手工清理命令)。

</details>

---

## 使用说明

应用包含 **分流规则**、**网络通道**、**统计**、**工具** 和 **设置** 五个页面；窄屏使用底部导航，宽屏使用侧边导航栏与双栏视图：

### 1. 分流规则（App Routing）
- **单应用策略面板与快捷策略**：点击任意应用（分身如 `微信 (999)` 会单独列出）打开实时生效的驻留式策略面板（切换通道、快捷策略、禁用 IPv6 或代理出口时不会自动收起，右上角提供轻量关闭按钮）。除目标通道外，可通过双列 **快捷策略** 磁贴一键设置 **仅限 Wi-Fi**（无 Wi-Fi 时自动阻断不回退蜂窝）或 **禁止联网**（内核级 IPv4/IPv6 `unreachable` 并绕过 VPN），再次点击已选磁贴即可恢复系统默认；列表支持下拉刷新重新扫描已安装/分身应用并按最新规则重排。
- **批量指派**：长按列表项进入多选模式，可同时修改或清除多个应用的配置（含快捷策略）。
- **场景方案**：保存带有主条件（*指定 Wi-Fi*、*双 Wi-Fi 在线*、*仅蜂窝*、*始终* 或 *仅手动*）、可选 **VPN 状态条件**（不限 / VPN 开启时 / VPN 关闭时）及 **VPN 应用范围过滤**（全部 VPN / 仅指定 / 排除指定，例如排除 Tailscale）的分配组合，并支持勾选「暂停全部基础分流规则」（命中时自动回落系统默认，同时保留原基础规则）。方案列表支持手柄拖拽排序、单方案独立开关、停用场景模式以及独立全屏「编辑应用」编辑器；顶栏以精简标签与 `+N` 角标提示当前生效方案。无论应用在前台还是后台划掉，网络或 VPN 切换时均会自动重算（批量事务更新 `ip rule` / `iptables-restore` 并绕过墓碑冻结唤醒）。
- **规则操作**：右上角菜单提供「暂停全部分流」全局临时开关（暂停时顶部横幅支持一键恢复）、「重新应用规则」与「清空所有应用分流规则」。

### 2. 网络通道（Channels）
- **通道列表**：查看当前链路（主 Wi-Fi、副 Wi-Fi、蜂窝、VPN 含应用名标注 `VPN · <应用名> (<接口>)`、热点下行、以太网等）、实时下载/上传速率与通道概要状态；多卡设备自动将默认数据卡排在前列并在卡片与详情页展示系统联网验证状态（`VALIDATED` / `未验证`）。
- **网络拓扑视图**：在顶部切换「列表 / 拓扑」，在「拓扑」下以三层有向流图展示来源（跟随系统、已生效场景方案、指定分流、代理出口草稿、热点下行）、中继（主/副槽位 VPN、CIDR 内网穿透、热点 VPN 共享、透明代理网关）与物理出口及实时流量、健康与延迟；支持按屏幕横竖屏自动切换 **横向 / 纵向** 布局（亦可手动切换）、层内交叉最小化重排、双击与弹簧缩放复位，以及单击节点聚焦上下游链路并直达对应操作。
- **通道细节、备用链、离线断网与延迟检测**：点击通道卡片可查看接口名、IP 地址、网关、DNS、MTU、计费标识、**系统估算吞吐**、**Wi-Fi 协商速率**及频段信道，并可为通道配置备用故障转移链路（含单通道「禁止回退 / 离线断网」保护）或运行 TCP 1-RTT 延迟检测与每通道 DNS 出口/泄漏核验。
- **出口检测与连通探测**：网络通道页顶栏提供多通道并发出口检测入口，支持 **IPv4 / IPv6 双栈公网出口**探测，向内置 HTTPS 预设（含 **Cloudflare Trace**、**ipinfo.io** 与 `ip.sb`）或严格校验的自定义地址请求公网 IP、归属地与响应延迟并按完成顺序逐条显示；**直连 / 物理通道**、**VPN 通道** 与 **连通探测** 节点统一收口到测速节点选择器，支持一键复制节点地址与抽屉内试测。
- **VPN 与个人热点上游**：直接在网络通道卡片、通道详情或拓扑视图中更改 **VPN 上游** 与 **个人热点上游**（统一热点上游选择器同时包含在线物理通道与 VPN 通道，支持未开启热点时预设与按需启用默认数据卡；热点转发、NAT、IPv6 与卸载仍由 Android Tethering 管理，Tethering 上行 Hook 状态可在模块运行状态中查看）。
- **副卡通道与未激活通道**：双卡设备上的非默认数据卡（支持双向自适应的「自动」模式与副卡面板可选的**开机自动启用**）、副 Wi-Fi 及未开启的个人热点提供快捷管理入口，可在网络通道页直接启停或预设。

### 3. 流量统计（Stats）
- **四维视图与实时流控**：独立「统计」主页面提供 **实时**（默认，1Hz 逐位滚动速率动效、活跃排序与暂停按钮）/ **今日** / **近 7 天** / **本月** 切换及下拉刷新，支持「总览」「按通道」「按应用」「按进程」四类视角与双向交叉查询抽屉，并针对横屏与平板宽屏提供单行顶栏、双栏总览/通道卡片及多列网格。
- **融合计数与进程归因**：融合 `NetworkStatsManager` 与内核 `CONNMARK` 双向计数，覆盖热点转发与已卸载应用 UID，提供系统 UID 目录与候选进程详情弹窗，支持配置 SIM 月度账期配额、导出 CSV 与开关 30 分钟本地快照任务（数据仅保存在应用本地 `noBackupFilesDir`）。

### 4. 工具（Tools）
- **热点与共享管理**：在应用内启停 Wi-Fi 热点与 USB 共享、编辑 SoftAP 参数（SSID / 加密 / 频段 / 信道选择 / IPv4+IPv6、仅 IPv4 或仅 IPv6 地址模式 / 最大连接数 / 自定义 1–1440 分钟空闲自动关闭超时 / 保存后立即重启）并本地生成扫码二维码；实时查看已连设备与分设备流量，支持备注名、按 MAC 禁网、单设备物理/VPN 独立分流与离线策略管理；支持整网共享任意已注册的系统 VPN（自动转发 IPv4 DNS 与拦截 IPv6 DNS 泄漏，并提供可选「VPN 断开时阻断热点联网」防泄漏开关）、AP 客户端隔离与内核门控的固定转发 TTL。
- **双 Wi-Fi 管理**：
  - 连接方案默认为**自动 (`AUTO`)**：运行时自动探测 `SlaveWifiService`、ROM 属性与 Wi-Fi 资源包（`com.google.android.wifi.resources` / `com.android.wifi.resources`），小米 / HyperOS 原厂系统使用 `SlaveWifiService` 协同与保活 hook，而刷入类原生或第三方 ROM 的 OEM 硬件会自动回退到 Overlay / Root 路径。
  - 系统 Multi-Internet 方案仅连接已在系统 Wi-Fi 设置中保存的网络，MultiRoute 不在这些请求中发送密码。同名 SSID 会按 BSSID 与频段分条显示，并自动检测双 5G (HBS) 并发能力，在不支持双 5G 的机型上提示仅支持 2.4G + 5G 并发；Wi-Fi 详情页支持展示自动连接、计费属性、用户手动首选与系统选网诊断标签。
- **VPN 管理**：集中管理 **同用户多 VPN 共存**（勾选副槽位 `VpnService` 应用使其在独立通道运行而不抢占主 VPN，自动排除活跃副 VPN 所有者及分身 UID，系统开启「始终开启 / 锁死 VPN」时自动停用）、**副 VPN 内网网段全局穿透（CIDR）**（按目标网段生成高优先级穿透规则，支持全局默认路由自动暂停、本地 LAN 冲突避让、自定义网段覆盖、热点客户端穿透及一键复制 Clash/sing-box 内网 DNS 配置片段）以及 **隐藏运行中的 VPN**（在 `system_server` 内零注入为指定应用遮蔽 VPN 特征与本地代理）。
- **透明代理上游（实验性）**：配置 Clash 兼容本机控制器实时切换上游，或为应用配置、校验并导出 sing-box / Mihomo 代理出口规则及绑定参考片段（自动识别 Root/低 UID 运行的 `mihomo`、`sing-box`、`clash-meta` 透明代理进程并在进入页面时自动刷新诊断状态；详见下方 FAQ）。
- **无线调试辅助**：在**原生 TLS 模式**（系统随机端口与配对）和**传统 TCP 模式**（自定义端口 `1024..65535`，默认 `5555`）间切换，查看活跃连接数、对端 IP 与 `adb connect` 命令，并可维护信任 Wi-Fi 列表以分别控制开机解锁后恢复、连接指定 Wi-Fi 时自动开启/切换（由 `system_server` 事件回调唤醒）以及接管系统原生自启。
- **自动化控制接口**：默认关闭的本地 `ContentProvider`（`content call`）与 `BroadcastReceiver` 接口（独立 32 位 Token、Provider 支持 Root/Shell 免 Token 豁免及 30 条调用审计日志），支持 Tasker、MacroDroid、Termux 与 ADB 脚本调用，详见 [自动化控制接口文档](AUTOMATION_CN.md)。
- **运行日志与模块状态**：顶栏状态图标用于检查 hook 就绪与版本一致性；**工具 → 运行日志** 集成交互式**事件时间线**、应用内运行事件环形缓冲与扩展 Logcat 采集，展示各 UID 规则生效对照、系统默认网络/联网验证/Captive Portal、容灾与 Hook 缓存、开机恢复日志及无线调试自动触发日志，并默认开启隐私脱敏（自动隐藏 SSID、公网 IPv4/IPv6、MAC、私有 DNS 与自定义探针 URL）以便安全导出或分享。

### 5. 设置与备份（Settings）
- 配置**自动容灾回退**（目标链路断开时回退默认网络，可选开启多端点并发连通探测并支持自定义探测地址）、**系统联网验证地址（Captive Portal）**预设与自定义网址（含当前默认地址检测）、**分应用 DNS 改写**、**暂停全部分流**（位于 **设置 → 分流行为**）、防抖间隔、**主题 / 动态取色**、**应用语言**（跟随系统 / 简体中文 / English），以及在「关于」卡片中手动**检查更新**。
- **配置备份与恢复（v3 JSON）**：支持导出与导入预览及分类勾选恢复（包含应用分流、SIM 目标、场景方案、网络策略、热点偏好及单设备策略、双 Wi-Fi 非敏感设置、SIM 账期配额、外观与出口检测地址），兼容 v1/v2 文件；不包含 Wi-Fi/热点密码、UID 缓存、运行日志与无线调试自动触发设置。

---

## 常见问题（FAQ）

<details>
<summary><strong>模块状态显示「未激活」或更新后显示「已加载旧版本」</strong></summary>

- **未激活**：确认已在 LSPosed 管理器中启用 MultiRoute 并勾选**系统框架 (`system`)** 与 **NetworkStack Tethering** 作用域，然后重启设备。
- **已加载旧版本**：系统框架进程 `system_server` 在应用更新后无法热重载。重启设备或执行 `su -c 'setprop ctl.restart zygote'` 后再重新查看状态图标。

</details>

<details>
<summary><strong>指派规则后看起来没有生效</strong></summary>

1. 打开 **工具 → 运行日志**，检查 **「规则生效对照」** 一节，确认目标 UID 显示为**已生效**或查看被跳过的具体原因（例如接口当时没有默认路由）。
2. 连着 Wi-Fi 使用蜂窝分流时，需在开发者选项中开启**「移动数据始终保持连接」**。
3. 若同时开启了 **VPN**，LSPosed 模块激活时会自动将显式路由到物理通道的应用从非锁定 VPN 接管范围中排除；若模块未激活或系统开启了 VPN 锁定模式，实际路径仍可能受 VPN 自身规则影响，可参考下方 DNS 与 VPN 说明。

</details>

<details>
<summary><strong>重启手机后分流规则丢失</strong></summary>

在 **工具 → 运行日志** 中查看第 3 节（`/data/adb/multiroute/last_boot_sync.log`），并确认所用 Root 管理器（`KernelSU` / `Magisk` / `APatch`）会在该 ROM 上执行 `/data/adb/service.d/` 脚本。开机脚本只恢复路由规则，不会自动连接副 Wi-Fi。

</details>

<details>
<summary><strong>看不到副 Wi-Fi 通道或连接失败</strong></summary>

1. 在 **工具 → 双 Wi-Fi 激活与管理** 中查看检测到的能力，连接方案通常保持**自动**（AOSP Multi-Internet 方案要求 Android 13+）。若硬件或固件不支持双 STA，Root 权限无法强制开启并发。
2. 首次作为副 Wi-Fi 连接前，先在系统 Wi-Fi 设置中连接并保存该网络。
3. 若当前芯片不支持两个同频段热点同时连接，可换用互补频段的热点（例如 2.4 GHz + 5 GHz）。

</details>

<details>
<summary><strong>DNS 行为不符合预期或受 VPN 影响</strong></summary>

MultiRoute 会将 **IPv4 UDP/TCP 53 端口** 重定向到所选通道的 DNS，并依据内核能力探测结果（`ip -6 rule`、`ip6tables -t filter`、`ip6tables -t nat`）提供三级 IPv6 DNS 治理（`ip6tables -t nat` DNAT / `filter` REJECT / `ip -6 rule` 阻断）与可选分应用禁用 IPv6，同时支持每通道 DNS 出口与泄漏诊断；**Private DNS（DoT，853 端口）** 与 **DoH** 不作改写。存在活跃 VPN（`tun0`）时：
- **VPN 访问控制 / 分流规则**：启用 LSPosed 模块后，已显式指定到物理通道的应用会自动从非锁定 `VpnService` 的接管 UID 范围中排除，其效果与在 VPN 客户端内将对应应用加入分流排除列表一致，可避免被 VPN 劫持 DNS/Fake-IP 导致断网（模块未激活或系统开启 VPN 锁定时界面会给出对应提示）。若在 VPN 客户端内将主力应用排除在 VPN 之外，请勿在 MultiRoute 中再将其指定为 `tun0`；同时应用内选择器会限制 VPN 所属 UID 及常见 VPN 客户端选入 VPN 通道，以降低回环风险。
- **本地 HTTP 代理与 Fake-IP 热切换**：部分 VPN（如 Clash/FlClash 类应用）会向系统下发本地 HTTP 代理（如 `127.0.0.1:7890`）。已打开的浏览器或应用热切换到物理通道后，可能因仍复用原本地代理连接或缓存了 VPN 的 Fake-IP（`198.18.0.0/16`）而短暂走 VPN 或首连失败；若出现该情况，强行停止应用后重开即可恢复直连物理通道（界面在检测到活跃 VPN 附带本地 HTTP 代理时也会给出提示）。

</details>

<details>
<summary><strong>热点共享 VPN 客户端不通畅、图片加载慢或切节点未跟进</strong></summary>

- **支持的 VPN 类型**：热点 VPN 共享按 Android `ConnectivityManager` 动态适配系统注册的 VPN 接口（如 `tun*`、`wg*`、`ppp*` 等，不限于 `tun0`）。纯 Root `TPROXY` 透明代理模块本身直接在 `PREROUTING` 接管流量，不走此接口共享。
- **DNS 污染与图片加载失败**：MultiRoute 会将热点 IPv4 53 端口 DNAT 至目标 VPN DNS，并快速拒绝热点接口的 IPv6 `53/853` 端口查询以防绕过。若手机侧 VPN 客户端（如 Clash/FlClash）配置为 `redir-host` + 明文 UDP 海外 DNS，下游仍可能收到污染 IP 导致部分图片/资源加载失败；建议在 VPN 客户端开启 **`fake-ip`** 模式（或将海外 DNS 改为加密 DoH/DoT 并开启域名嗅探 Sniffer）。
- **切换代理节点未跟进**：切换节点后，下游已建立的 TCP / HTTP2 / QUIC 长连接可能会继续复用旧节点；建议在 VPN 客户端中开启「切换节点自动断开旧连接」或手动清理连接。
- **VPN 断开后的行为**：默认会自动清理共享规则并回退热点默认上游；如需防止断线暴露直连，可在热点管理中开启 **「VPN 断开时阻断热点联网」**（已显式指定走物理通道的单设备不受影响）。

</details>

<details>
<summary><strong>同时使用 eBPF 透明代理</strong></summary>

为应用指定物理通道后，MultiRoute 会让内核优先从对应网卡发送流量。如果透明代理只在其他接口接管流量，应用可能仍能联网，但实际走的是直连。可在顶栏的运行诊断中查看接口接管和 cgroup 挂载，再用目标应用发起新连接验证。

要使用 Clash 兼容控制器实时切换出站，打开 **工具 → 透明代理上游**，展开 **实时切换代理上游**。输入本机控制器端口和密钥，选择实际处理流量的手动选择组，再将通道映射到组内的出站。之后可在 **网络通道 → 透明代理上游** 切换该组共用的出站。密钥默认仅在当前会话使用，也可在本机加密保存。

要为应用指定代理出口，在 **分流规则 → 应用的通道选择器 → 代理出口规则** 中选择通道。首次使用该通道时，可在选择器里直接填写代理出站的名称。出站需已在代理中定义并绑定到目标网卡。也可在 **工具 → 透明代理上游 → 多通道网关** 中统一管理映射。

已经指定物理通道的应用可以先保存代理出口草稿。物理分流继续生效。要让草稿纳入导出，请将应用设为跟随系统路由并确认场景没有覆盖此规则。

保存代理出口后，可在通道选择器中打开 **查看导出预览**，优先检查当前应用。在网关中也可选择 **sing-box JSON** 或 **Mihomo YAML**，点击 **预览导出规则**。检查将导出的应用、通道和出站，以及跳过的原因，再保存文件。把 `route.rules` 或 `rules` 合入代理配置，保留 DNS、直连和拦截规则的优先级，并将 UID 规则放在通用兜底规则之前。加载配置后，用目标应用发起新连接验证接管和出口。配置和导出均无需 Clash 控制器。应用分流、UID、接口或出站映射变化后需重新导出。

NetProxy 的本机 `socket_assign` 跟随当前默认出口，直接指派到其他网卡的应用可能绕过代理。这类物理通道指派可尝试使用 NetProxy 的**本机** `cgroup` 模式，共享网络设置可独立选择。 [NetProxy 透明代理指南](https://netproxy.store/guide/transparent-proxy)

</details>

<details>
<summary><strong>在 Android VPN 中按应用选择 Wi-Fi 出口</strong></summary>

**客户端要求。** 客户端需要实现按 Android 网络绑定代理出站，并在应用清单中声明 `io.github.linoleic.multiroute.vpn_gateway_version=1`。经过验证的是带适配的 FlClash 0.9.4 本地开发构建（`2026110401`）。该测试 APK 未公开发布，FlClash 官方安装包及其他客户端的兼容性尚未验证。[FlClash 上游源码基线](https://github.com/chen08209/FlClash/commit/afe7136002271fd64f098b154e7fff40be721eb8)

**验证范围。** 已在 Android 16（HyperOS 3）上验证两个应用经不同 Wi-Fi 出口发起 IPv4 HTTPS 连接。此导出格式目前仅支持 Wi-Fi 出口。IPv6、UDP、其他系统版本和设备组合尚未验证。

连接支持逐应用出口的 Mihomo VPN 客户端后，网关工具会显示 **Mihomo（Android VPN）**。先在 VPN 客户端的应用列表中包含目标应用，再在 MultiRoute 中为应用选择**代理出口规则**。应用通道可跟随系统或指向该 VPN。

预览只纳入确认在当前 VPN 接管范围内、且没有冲突的物理路由的应用。每条 Wi-Fi 使用一个独立的出站名称。按导出文件中的注释为已有出站配置 `interface-name: android-vpn:<网卡>`，再将 UID 规则合入客户端配置。

</details>

<details>
<summary><strong>Wi-Fi 频段不显示或公网出口测试超时</strong></summary>

- **频段不显示**：系统接口和 `dumpsys` 均未返回该接口的频点信息。
- **测试超时**：该通道可能无外网连接或无法访问当前预设节点，可在**设置**中更换可达的测试服务器。

</details>

<details>
<summary><strong>已知限制有哪些？</strong></summary>

- 在内核层处理 IPv4/IPv6 双栈策略路由且不经过用户态 VPN；IPv4 53 端口直接改写至通道解析器，IPv6 DNS 则根据内核探测能力提供三级治理（`ip6tables -t nat` / `filter` / `ip -6 rule`）与分应用禁用 IPv6，Private DNS（DoT）与 DoH 不作改写。
- 分身应用列表依赖 Root 查询包列表，界面显示数字空间号（如 `(999)`），仅覆盖以真实 Android 多用户实现分身的 ROM。
- 副卡通道控制要求系统存在两张已激活 SIM，仅控制非默认数据卡且不会修改默认数据卡；「开机自动启用」默认关闭，可在副卡面板按需开启；实际并发能力取决于硬件与运营商，按 SIM 分流依赖 ROM 对 `mobile_data_preferred_uids` 的支持。
- 除受支持的小米专项 hook 外，其余系统的副 Wi-Fi 息屏重连依赖前台服务监控，硬件或系统 Doze 策略仍可能断开副路连接。

</details>

---

## 相关文档

- [技术架构与原理](ARCHITECTURE_CN.md)（[English](ARCHITECTURE.md)）
- [编译与发布指南](BUILDING_CN.md)（[English](BUILDING.md)）
- [更新日志](CHANGELOG.md)

## 免责声明

这是一个 **root** 网络模块，会修改内核路由规则并注入系统框架，请自行评估使用风险。通过蜂窝网络传输或热点分享数据可能产生运营商流量费用，或与运营商服务条款存在冲突，后果由使用者自行承担。测试前请保留恢复方式（如进入恢复模式或停用模块）。

## 隐私

- **无统计收集**：不包含统计、埋点、崩溃上报或广告后端，不需要账号登录。
- **本地存储与应用列表**：配置保存在应用私有目录（导出备份不包含 Wi-Fi 密码、运行日志与无线调试自动触发设置，无线调试状态与滚动日志亦保存于应用不备份私有目录 `noBackupFilesDir`）；`QUERY_ALL_PACKAGES` 仅用于在本地列出已安装应用与分身条目以便指派。
- **可控的对外请求**：公网出口与手动 RTT 探测仅在用户触发时请求目标服务器；「关于」卡片的手动检查更新仅在用户点击「检查更新」时请求 GitHub 上的 `xposed_update.json`；自动容灾回退的可选「外网连通性校验」仅在通道连接或恢复时发送单次 HTTP 204 请求（无持续后台轮询，不携带设备标识、应用列表或规则），关闭后不会发起这些请求；可选的「通道页自动探测延迟」**默认关闭**，开启后仅在「网络通道」页面处于前台可见时发送 0 字节 HTTP 204 请求，关闭后不发起自动请求。
- **Root 权限用途**：`su` 仅用于安装路由/DNS 规则、生成开机脚本、控制双 Wi-Fi / 热点 / 无线调试、读取接口流量统计及采集系统诊断信息（详见[技术架构与原理](ARCHITECTURE_CN.md#隐私与数据流向)）。

## 开源协议与致谢

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 开源。依赖 [LibXposed API](https://github.com/libxposed)、[LSPosed](https://github.com/LSPosed/LSPosed)、Jetpack Compose 与 Material 3。
