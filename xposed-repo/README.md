# MultiRoute

[![Release](https://img.shields.io/github/v/release/Xposed-Modules-Repo/io.github.linoleic.multiroute?label=release)](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/releases)
[![Android](https://img.shields.io/badge/Android-11%2B-green.svg)](https://developer.android.com)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://github.com/Xposed-Modules-Repo/io.github.linoleic.multiroute/blob/main/LICENSE)

MultiRoute 是一个 Android LSPosed 模块，提供分应用策略路由（支持主副 Wi-Fi、副卡数据、多 VPN 与以太网）、多 VPN 共存与零注入隐藏、个人热点与 VPN 共享管理、通道流量监控及无线调试辅助。分流基于 Linux 内核策略路由，不使用用户态 VPN 转发。

> 本仓库存放模块索引说明和发布资源。源码、完整文档与问题反馈请访问 [Linoleic/MultiRoute](https://github.com/Linoleic/MultiRoute)。

## 功能

- **分应用策略路由与快捷策略**：为每个应用、分身及工作资料独立指定主/副 Wi-Fi、指定 SIM 蜂窝、VPN 或以太网，支持「仅限 Wi-Fi」「仅限 VPN」「禁止联网」快捷策略与按应用禁用 IPv6，基于 Linux 内核策略路由且保留局域网直连。
- **多 VPN 共存、内网穿透与隐藏**：支持同用户下多个 VPN 应用并存，支持为副槽位 VPN 开启内网网段穿透，并可在系统层零注入为指定应用隐藏 VPN 状态与本地代理。
- **双 Wi-Fi 与副卡数据通道**：辅助建立并管理第二路 Wi-Fi 连接（支持自动、小米、AOSP 与 Root 方案），并在双卡设备上激活非默认数据卡用于按 SIM 分流。
- **个人热点与共享管理**：自定义热点上游出口、启停 Wi-Fi/USB 共享、配置频段/信道/IP 地址模式与扫码二维码，支持分设备限速监控、按 MAC 禁网/独立分流、共享 VPN 出口（含断线阻断）与客户端隔离。
- **场景方案与快捷控制**：按 Wi-Fi、双 Wi-Fi、蜂窝及 VPN 状态/应用条件自动切换并叠加方案，支持备用链路故障转移、离线断网保护及系统快捷设置磁贴。
- **监控、拓扑、统计与诊断**：提供通道列表、自适应网络拓扑与实时/30 天流量统计，支持双栈出口与多端连通探测、DNS 改写与泄漏核验、透明代理检测及脱敏日志导出。
- **自动化控制接口**：提供可选开启的本地外部控制接口与接口密钥，支持 Tasker、MacroDroid、Termux 与 ADB 调用，内置可视化命令生成器与本地测试。
- **主题配色与底栏定制**：支持动态取色、多套预设配色与调色风格、深色纯黑模式，以及全宽贴底/悬浮胶囊/极简底栏与底栏滑动切页。
- **无线调试与配置备份**：支持 TLS/TCP 双模式无线调试、信任 Wi-Fi 自动启停及分类预览导入导出配置（不含密码与密钥）。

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

- **Per-app policy routing & quick policies:** Assign primary/secondary Wi-Fi, per-SIM cellular, VPN, or Ethernet independently for each app, clone, and work profile via Linux kernel routing while keeping LAN reachable, with Wi-Fi-only, VPN-only, Block-internet quick policies and per-app IPv6 disable.
- **Multi-VPN coexistence, CIDR passthrough & hiding:** Run multiple VPN apps side by side under the same user, enable intranet CIDR passthrough for secondary VPNs, and mask VPN traits/local proxies for selected apps in `system_server` without target-app injection.
- **Dual Wi-Fi & secondary SIM channels:** Manage a secondary Wi-Fi connection (Auto, Xiaomi, AOSP, and Root schemes) and activate non-default data SIM channels on dual-SIM devices for SIM-pinned routing.
- **Hotspot & tethering management:** Redirect hotspot upstream, toggle Wi-Fi/USB tethering, edit band/channel/IP-mode settings with local QR codes, monitor and route/block clients by MAC, share an active VPN (with optional kill-switch), and enable client isolation.
- **Scenario plans & quick controls:** Automatically switch and stack plans by Wi-Fi, dual Wi-Fi, cellular, and VPN state/app conditions, with backup failover chains, fail-closed offline blocking, and Quick Settings tiles.
- **Monitoring, topology, stats & diagnostics:** View channel lists, auto-orienting topology, and realtime/30-day traffic stats, run dual-stack egress and connectivity probes, handle per-app DNS redirection/leak checks, detect transparent proxies, and export privacy-redacted logs.
- **Automation Control API:** Opt-in local control interface with API key and Root/ADB exemption for Tasker, MacroDroid, Termux, and ADB, complete with a visual command builder and local test runner.
- **Theme & customizable bottom bar:** Dynamic color, preset swatches, palette styles, dark-only true-black AMOLED mode, plus Docked / Floating / Compact bottom bars and swipe-to-switch-tab support.
- **Wireless debugging & backup:** Native TLS and custom-port TCP wireless ADB with trusted Wi-Fi automation, plus category-selectable config backup and restore (excluding passwords and secrets).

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
