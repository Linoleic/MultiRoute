# MultiRoute

[![Release](https://img.shields.io/github/v/release/Xposed-Modules-Repo/io.github.linoleic.multiroute?label=release)](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/releases)
[![Android](https://img.shields.io/badge/Android-11%2B-green.svg)](https://developer.android.com)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/blob/main/LICENSE)

MultiRoute 是一个 Android LSPosed 模块，提供分应用策略路由（支持主副 Wi-Fi、副卡数据、多 VPN 与以太网）、多 VPN 共存与零注入隐藏、个人热点与 VPN 共享管理、通道流量监控及无线调试辅助。分流基于 Linux 内核策略路由，不使用用户态 VPN 转发。

> 本仓库存放模块索引说明和发布资源。源码、完整文档与问题反馈请访问 [Linoleic/MultiRoute](https://github.com/Linoleic/MultiRoute)。

## 功能

- **分应用策略路由与快捷策略**：为每个应用独立指定主 Wi-Fi、副 Wi-Fi、蜂窝移动数据（双卡支持按 SIM 指定，且默认数据卡优先排序）、VPN（按包名持久化 `vpn:<包名>`，跨 `tunX` 编号变更自动跟随）、以太网或系统默认网络，支持应用分身与工作资料独立分流；新增双列 **仅限 Wi-Fi**（无 Wi-Fi 自动阻断不回退蜂窝）与 **禁止联网**（内核级 IPv4/IPv6 `unreachable` 并绕过 VPN）快捷策略磁贴与驻留式单应用策略面板；在系统层为物理通道提供按 UID 的 `NetId` 绑定，基于 Linux 内核策略路由实现，不走用户态 VPN，局域网直连网段保持放行，并支持按应用禁用 IPv6（`unreachable`）。
- **VPN 管理（多 VPN 共存、CIDR 穿透与隐藏）**：支持同用户下多个 `VpnService` 应用在主/副槽位共存（自动防回环互排，兼容分身空间，系统「始终开启/锁死」时自动停用）；支持为无默认路由的副槽位 VPN（如 Tailscale / WireGuard）开启内网 CIDR 全局穿透（自动避让本地局域网冲突、自定义增删网段、热点客户端穿透及一键复制 Clash/sing-box 内网 DNS 片段）；支持在 `system_server` 内零进程注入地为指定应用隐藏 VPN 特征与本地代理（不隐藏底层 `tun*` 网卡枚举）。
- **副 Wi-Fi 与副卡数据通道**：提供自动、小米专用、AOSP 与 Root 直连方案辅助连接副 Wi-Fi（自动探测 `SlaveWifiService` 与实际 Wi-Fi 资源包以适配第三方 ROM），按 BSSID 与频段区分同名接入点并展示频段并发及系统选网诊断标签；在双卡设备上激活非默认数据卡通道（支持双向自适应自动模式与切卡后自愈重连），按稳定 SIM 标识绑定应用与场景分流。
- **个人热点上游与共享管理**：将个人热点出口重定向至系统默认、当前在线物理通道（主/副 Wi-Fi、以太网、指定 SIM 蜂窝）或按需启用默认数据卡；支持 Wi-Fi/USB 共享启停、SoftAP 配置（含频段与信道选择、IPv4+IPv6 / 仅 IPv4 / 仅 IPv6 地址模式、自定义无连接自动关闭超时与本地扫码二维码）、已连设备与分设备流量监控、按 MAC 禁网/独立分流、共享活跃 VPN 出口（含 DNS 转发、IPv6 防泄漏与可选断线阻断）、AP 客户端隔离及可选固定 TTL。
- **场景方案与快捷控制**：支持按网络条件（指定 Wi-Fi、双 Wi-Fi 在线、仅蜂窝、始终、仅手动）、可选 VPN 状态条件（不限 / VPN 开启时 / VPN 关闭时）及 VPN 应用过滤范围（全部 VPN / 仅指定 / 排除指定）自动切换与优先级叠加，后台网络/VPN 变化自动唤醒评估（支持批量事务同步与绕过冻结唤醒）；支持通道备用故障转移链（含单通道「禁止回退 / 离线断网」保护、多端点并发与自定义 HTTP 204 探测地址）、暂停基础分流/全局暂停，以及系统快捷设置磁贴（全局暂停分流与无线调试）。
- **通道监控、DNS 改写与诊断**：提供通道列表、按横竖屏自动切换流向的网络拓扑（展示主/副 VPN、CIDR 穿透、故障转移、离线阻断与实时速率/健康度）与独立「统计」主视图（适配横屏/平板双栏与多列布局，含实时逐位滚动速率、今日/7 日/本月账期配额、按通道/按应用/按进程交叉查询及系统 UID 候选进程归因），展示系统联网验证状态（`VALIDATED` / `未验证`），支持双栈 IPv4/IPv6 公网出口与多端连通探测（统一节点管理与网址复制）、TCP RTT、每通道 DNS 出口/泄漏核验及系统 Captive Portal 204 预设与自定义；支持自动检出 Root/低 UID 运行的 `mihomo`/`sing-box`/`clash-meta` 透明代理进程；将被指派应用的 IPv4 53 端口改写至通道解析器并提供三级 IPv6 DNS 治理，同时提供交互式运行事件时间线、默认脱敏的诊断日志导出及关于页手动检查更新。
- **无线调试辅助**：提供原生 TLS（Android 11+）与传统 TCP 自定义端口（`1024..65535`）双模式控制、活跃连接与对端 IP 感知、`adb connect` 命令复制、信任 Wi-Fi 自动启停及安全开机恢复。
- **配置备份与恢复**：支持导入预览、按类别恢复（含多 VPN 副槽位、CIDR 穿透与自定义网段、VPN 隐藏名单、独立 VPN 测速节点、热点客户端策略、VPN 共享/断线阻断、客户端隔离与 TTL 等）及旧版配置迁移；导出不含 Wi-Fi 密码与无线调试开机设置。

## 运行环境

| 项目 | 要求 |
| :-- | :-- |
| Root | KernelSU / Magisk / APatch |
| Xposed 框架 | LSPosed，或实现 LibXposed API 101+ 的兼容框架 |
| Android | Android 11 及以上（已在 Android 16 / 17 Pixel 与 HyperOS 上验证）；AOSP Multi-Internet 方案要求 Android 13 及以上 |
| 模块作用域 | 系统框架；热点功能还需设备对应的 NetworkStack / Tethering 包 |

NetworkStack / Tethering 包包括 `com.android.networkstack`、`com.android.networkstack.tethering`、`com.google.android.networkstack` 和 `com.google.android.networkstack.tethering`，仅启用设备中存在的对应作用域。

## 使用说明与限制

1. 在 LSPosed 中启用模块及所需作用域，然后重启设备。更新模块 APK 后也需重启以加载新代码；修改应用分流规则无需重启。
2. AOSP / 通用 Multi-Internet 方案仅连接系统已保存的网络；首次连接前，请先在系统 Wi-Fi 设置中保存。
3. 双 Wi-Fi 与热点并发取决于硬件、固件和 ROM。Root 不会增加硬件并发能力，息屏连接也受系统策略影响。
4. 副卡数据通道与双数据并发取决于芯片平台、Modem 固件与运营商网络支持（DSDA 双卡双通）。
5. 热点上游由 Android 异步重选；转发、NAT、IPv6 和硬件卸载由系统管理，实际行为受设备和运营商策略影响。
6. 应用分流在 IPv4 53 端口直接改写 DNS，IPv6 DNS 则根据内核探测能力提供三级治理（`ip6tables -t nat` / `filter` / `ip -6 rule`）与可选分应用禁用 IPv6，Private DNS（DoT）与 DoH 不作改写；VPN 下的流量与 DNS 路径取决于 VPN 模式和策略。热点共享 VPN 出口时会自动启用 IPv6 DNS 防泄漏拦截，并可选开启 VPN 断开阻断。
7. 开机恢复用于重建路由规则，不会建立副 Wi-Fi 连接；恢复时间取决于网络是否就绪。无线调试开机恢复受限于首次解锁保护与指定 Wi-Fi 环境，且不参与配置备份。

## 相关链接

- [下载与版本发布](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/releases)
- [完整中文说明](https://github.com/Linoleic/MultiRoute/blob/master/README_CN.md)
- [Full English Documentation](https://github.com/Linoleic/MultiRoute/blob/master/README.md)
- [版本更新日志](https://github.com/Linoleic/MultiRoute/blob/master/CHANGELOG.md)
- [问题反馈](https://github.com/Linoleic/MultiRoute/issues)
- [LSPosed 模块索引](https://modules.lsposed.org/module/io.github.linoleic.multiroute)

---

## English

MultiRoute is an Android LSPosed module for per-app policy routing (dual Wi-Fi, dual SIM, multi-VPN, and Ethernet), multi-VPN coexistence and zero-injection VPN hiding, personal hotspot & VPN tethering management, traffic monitoring, and wireless ADB assistance. Routing uses Linux kernel policy rules rather than user-space VPN forwarding.

> This repository hosts module index information and releases. Visit [Linoleic/MultiRoute](https://github.com/Linoleic/MultiRoute) for source code, full documentation and issue reports.

### Features

- **Per-app policy routing & quick policies:** Assign primary Wi-Fi, secondary Wi-Fi, cellular (per-SIM on dual-SIM devices with default data SIM sorted first), VPN (persisted by package `vpn:<package>` across `tunX` renumbering), Ethernet, or system default for each app, including clones and work profiles; features 2-column **Wi-Fi only** (fail-closed without cellular fallback) and **Block internet** (kernel IPv4/IPv6 `unreachable` with VPN bypass) quick policy tiles and a live-staying single-app routing panel; supports system-level per-UID `NetId` pinning for physical channels (Wi-Fi / Ethernet / cellular), Linux kernel policy routing without user-space VPN forwarding while keeping on-link LAN subnets reachable, and optional per-app IPv6 disable (`unreachable`).
- **VPN management (multi-VPN, CIDR passthrough & hiding):** Run allowlisted `VpnService` apps in isolated secondary slots alongside the primary VPN (with mutual loop exclusion, clone-space awareness, and automatic yield under Always-On / Lockdown); enable high-priority intranet CIDR passthrough for non-global secondary VPNs such as Tailscale or WireGuard (with local LAN conflict avoidance, custom extra/exclude CIDRs, optional hotspot client forwarding, and Clash/sing-box intranet DNS snippets); mask VPN traits and local proxies for selected apps inside `system_server` without target-app injection (raw `tun*` interface enumeration is not hidden).
- **Secondary Wi-Fi & secondary SIM channels:** Provide Auto, Xiaomi, AOSP, and Root Direct schemes for secondary Wi-Fi (probing `SlaveWifiService` and Wi-Fi resource packages at runtime for custom ROM compatibility), distinguish same-SSID APs by BSSID and band with concurrency hints and Wi-Fi selection diagnostic tags, and activate non-default data SIM channels on dual-SIM devices (with bidirectional Auto mode and self-healing across default-SIM handovers) to bind app or scenario routes by stable in-device SIM identity.
- **Personal hotspot upstream & tethering management:** Redirect hotspot upstream to system default, active physical channels (primary/secondary Wi-Fi, Ethernet, specific SIM cellular), or default mobile data on demand; toggle Wi-Fi/USB tethering, edit SoftAP settings (band & Wi-Fi channel selection, IPv4+IPv6 / IPv4-only / IPv6-only address modes, custom idle timeout, save-and-restart, local Wi-Fi QR code), inspect connected clients and per-client traffic, block or route individual clients by MAC, share an active VPN over hotspot (with DNS DNAT, IPv6 DNS leak guard, and optional kill-switch), and enable AP client isolation or optional fixed TTL.
- **Scenario plans & quick controls:** Switch and layer routing plans by network triggers (Wi-Fi SSID, dual Wi-Fi, cellular only, always, manual) with optional VPN state conditions (any / VPN on / VPN off), VPN app include/exclude filters (e.g., excluding Tailscale), and automatic background re-evaluation (with batched rule sync and freeze-bypass wakeup); support backup failover chains (including per-channel fail-closed offline blocking, multi-endpoint concurrent 204 racing, and custom 204 probe URLs), pause base routing / global pause, and Quick Settings tiles for global routing pause and wireless debugging.
- **Channel monitoring, DNS redirection & diagnostics:** Switch between Channel List, auto-orienting Topology (showing primary/secondary VPNs, CIDR passthrough, failover, offline blocking, and live rate/health), and a dedicated Traffic Stats tab (with landscape/tablet dual-pane & multi-column layouts, 1Hz rolling realtime counters, Today/7d/This-month billing-cycle quotas, Channel/App/Process cross-query sheets, and system UID attribution), inspect system `VALIDATED` / `Unvalidated` status, run dual-stack IPv4/IPv6 egress and active multi-endpoint connectivity probes (unified endpoint picker with URL copy), TCP RTT, per-channel DNS egress/leak checks, and system Captive Portal presets; detect root/low-UID `mihomo`/`sing-box`/`clash-meta` transparent proxy processes automatically; redirect assigned apps' IPv4 port 53 traffic with 3-tier kernel-probed IPv6 DNS handling, inspect the interactive event timeline and default-on privacy-redacted diagnostics, and manually check for updates in About.
- **Wireless debugging helper:** Provide Native TLS (Android 11+) and Legacy TCP (custom port `1024..65535`) dual-mode controls, active peer IP detection, `adb connect` command copy, trusted Wi-Fi automation, and secure boot recovery.
- **Configuration backup & restore:** Preview imports, restore by category (including multi-VPN slots, CIDR passthrough/overrides, VPN hide list, independent VPN probe servers, hotspot client policies, VPN sharing/kill-switch, client isolation, and TTL), and migrate older configs; exported files omit Wi-Fi passwords and wireless debugging boot settings.

### Requirements

| Item | Requirement |
| :-- | :-- |
| Root | KernelSU / Magisk / APatch |
| Xposed framework | LSPosed, or a compatible framework implementing LibXposed API 101+ |
| Android | Android 11 or later (verified on Android 16 / 17 Pixel & HyperOS); the AOSP Multi-Internet scheme requires Android 13 or later |
| Module scope | System framework; hotspot features also require the device's NetworkStack / Tethering packages |

NetworkStack / Tethering packages include `com.android.networkstack`, `com.android.networkstack.tethering`, `com.google.android.networkstack` and `com.google.android.networkstack.tethering`. Enable the corresponding scopes that exist on the device.

### Usage and Limitations

1. Enable the module and required scopes in LSPosed, then reboot. Reboot after updating the module APK to load new code; changing app routing rules does not require a reboot.
2. AOSP / generic Multi-Internet schemes connect only to system-saved networks. Save a new network in system Wi-Fi settings first.
3. Dual Wi-Fi and hotspot concurrency depend on hardware, firmware and ROM. Root cannot add hardware concurrency, and screen-off connections remain subject to system policy.
4. Secondary SIM data channels and dual-data concurrency depend on SoC, modem firmware, and carrier network capabilities (DSDA).
5. Android reselects the hotspot upstream asynchronously and manages forwarding, NAT, IPv6 and hardware offload. Results depend on device and carrier policy.
6. App routing redirects IPv4 port 53 DNS and uses kernel-probed 3-tier IPv6 DNS handling (`ip6tables -t nat` / `filter` / `ip -6 rule`) plus optional per-app IPv6 disable, leaving Private DNS (DoT) and DoH untouched; traffic and DNS paths with a VPN depend on its mode and policy. Hotspot VPN sharing includes an IPv6 DNS leak guard and an optional VPN disconnect kill-switch.
7. Boot recovery rebuilds routing rules without establishing secondary Wi-Fi connections; timing depends on network availability. Wireless debugging boot recovery is subject to first-unlock protection and designated Wi-Fi networks, and is excluded from configuration backups.

### Links

- [Downloads and Releases](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/releases)
- [Full English Documentation](https://github.com/Linoleic/MultiRoute/blob/master/README.md)
- [完整中文说明](https://github.com/Linoleic/MultiRoute/blob/master/README_CN.md)
- [Changelog](https://github.com/Linoleic/MultiRoute/blob/master/CHANGELOG.md)
- [Issue Reports](https://github.com/Linoleic/MultiRoute/issues)
- [LSPosed Module Index](https://modules.lsposed.org/module/io.github.linoleic.multiroute)

## License

[GNU General Public License v3.0](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/blob/main/LICENSE)
