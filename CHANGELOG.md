# Changelog

<!--
Release notes are generated from the matching `## vX.Y.Z` section, verbatim. Keep every section
bilingual, Chinese first: the release page is what most users read.
-->

## v1.21.2 - 2027-01-01

**中文**

### 新增

- 设置 → 网络新增「后台运行与省电策略」条目，支持检测电池优化与后台限制状态、Root 一键加入白名单，并提供 ColorOS / HyperOS / OriginOS 专属后台配置引导。
- 诊断报告新增后台省电策略、Doze 白名单及进程冻结状态采样，并在文档 FAQ 中补充强管控后台系统的配置说明。

### 修复

- 增强后台与冻结状态下的规则同步唤醒链路，新增多路径回退与解析诊断，修复 ColorOS 等系统上后台同步报未知权威并被冻结拦截的问题（[#18](https://github.com/Linoleic/MultiRoute/issues/18)）。
- 补全内部规则接口的调用方身份校验与系统权限保护。
- 放宽开机首次全量恢复的超时时间，并修复 VPN 后台同步超时或失败回退广播时误触发完整开机恢复流程的问题。

**English**

### Added

- Added a Background & battery policy entry under Settings → Network to inspect battery optimization and background restriction status, grant whitelist access via Root, and show OEM-specific guidance for ColorOS, HyperOS, and OriginOS.
- Added background power policy, Doze whitelist, and process cgroup sampling to diagnostic reports, along with FAQ guidance for aggressive background-freezing ROMs.

### Fixed

- Hardened background and frozen-state rule sync wakeups with multi-path fallbacks and resolution diagnostics to fix unknown-authority failures on ColorOS and similar ROMs ([#18](https://github.com/Linoleic/MultiRoute/issues/18)).
- Added strict caller UID and system permission checks across all internal routing provider methods.
- Relaxed the initial full boot-restore timeout and fixed VPN sync timeout or fallback broadcasts triggering a full boot-restore flow instead of a lightweight link resync.

## v1.21.2-beta.1 - 2026-12-31

**中文**

### 修复

- 增强后台与冻结状态下的规则同步唤醒链路，新增多路径回退与解析诊断，修复 ColorOS 等系统上后台同步报未知权威并被冻结拦截的问题（[#18](https://github.com/Linoleic/MultiRoute/issues/18)）。
- 补全内部规则接口的调用方身份校验与系统权限保护。
- 修复 VPN 后台同步超时或失败回退广播时误触发完整开机恢复流程的问题。

**English**

### Fixed

- Hardened background and frozen-state rule sync wakeups with multi-path fallbacks and resolution diagnostics to fix unknown-authority failures on ColorOS and similar ROMs ([#18](https://github.com/Linoleic/MultiRoute/issues/18)).
- Added strict caller UID and system permission checks across all internal routing provider methods.
- Fixed VPN sync timeout or fallback broadcasts triggering a full boot-restore flow instead of a lightweight link resync.

## v1.21.1 - 2026-12-31

**中文**

### 修复

- 修复副 VPN 重连或以同名接口重建后，CIDR 穿透规则仍指向旧路由表导致内网无法访问的问题（[#18](https://github.com/Linoleic/MultiRoute/issues/18)）。
- 修复热点共享 VPN 或热点内网穿透在 VPN 同名重建后未同步刷新路由表的问题。
- 修复后台网络同步完成后主界面通道状态未及时更新，以及单应用「仅限 VPN」规则下未监听 VPN 切换的问题。
- 修复后台恢复或同步任务异常挂起时可能阻断后续自动恢复的问题。

**English**

### Fixed

- Fixed secondary VPN CIDR passthrough rules remaining pointed at stale routing tables after reconnect or same-name interface rebuild ([#18](https://github.com/Linoleic/MultiRoute/issues/18)).
- Fixed hotspot VPN sharing and CIDR passthrough rules not refreshing when the upstream VPN rebuilds with the same interface name.
- Fixed the foreground channel list lagging after background route syncs and VPN changes not being watched for per-app "VPN Only" rules.
- Fixed stalled background restore or sync runs blocking subsequent automatic recoveries.

## v1.21.0 - 2026-12-29

**中文**

### 新增

- 新增独立禁网开关，支持批量操作和自动化控制，禁网时保留原分流目标（[#17](https://github.com/Linoleic/MultiRoute/issues/17)）。

### 变更

- 暂停分流、切换场景、恢复系统默认或清空基础分流规则时，独立禁网仍然生效，解除后按当前规则分流。
- 出口核验只统计当前路由生效后新增的出站数据包，保留累计收发流量。

### 修复

- 修复场景编辑器误报「仅限 Wi-Fi」或「仅限 VPN」离线，以及从拓扑查看出口时遗漏相关应用的问题。
- 修复多种阻断原因并存时，拓扑中的「查看已阻断应用」可能漏列或误列应用的问题。
- 修复自动化指令可能丢失执行结果、暂停分流后仍报告生效场景的问题。
- 修复自动化冷启动时读取热点状态不准确，以及热点或上游设置失败时仍提示成功的问题。
- 修复生成自动化指令时副卡热点上游目标无效、同名场景难以区分的问题。
- 修复导入旧版配置后动态配色设置可能改变的问题。

**English**

### Added

- Block or unblock apps without replacing saved routes, including through batch actions and automation ([#17](https://github.com/Linoleic/MultiRoute/issues/17)).

### Changed

- App blocks stay active across routing pauses, scenario changes and route resets until you unblock the app to resume routing under the current rules.
- Egress verification uses only new outbound packets since the current route took effect and preserves cumulative traffic totals.

### Fixed

- Fixed incorrect offline labels for Wi-Fi only and VPN only in the scenario editor and missing apps in topology egress filters.
- Fixed missing or unrelated apps in the topology’s blocked apps list when multiple blocking conditions applied.
- Fixed missing automation results and scenarios reported as active while routing was paused.
- Fixed inaccurate hotspot status on cold start and false success reports when automation failed to change the hotspot or its upstream.
- Fixed invalid secondary SIM hotspot targets and ambiguous scenario names in the automation command builder.
- Fixed dynamic color settings changing when importing older backups.

## v1.20.0 - 2026-12-27

**中文**

### 新增

- **单应用「仅限 VPN」策略**：VPN 断开时自动阻断不回退直连；分流页新增快捷策略筛选，拓扑新增「已阻断」节点。
- **自动化控制接口与命令生成器**：支持通过 Tasker、MacroDroid、Termux 与 ADB 控制分流及查询状态，内置可视化命令生成与本地测试。
- **主题与配色设置页**：支持动态取色、15 款预设配色、多种调色风格及深色纯黑模式，并支持随配置备份。
- **底部导航栏样式与滑动切页**：支持「全宽贴底」与「悬浮胶囊 / 极简模式」，支持在底栏左右拖动快速切换页面。

### 优化

- 优化深浅色主题切换流畅度，统一全应用分段切换按钮样式。
- 优化平板竖屏与宽屏页面的分栏排版。

### 修复

- 修复流量统计搜索栏收起跳变、主题页返回动画不完整及极简底栏边缘偶发裁切的问题。

**English**

### Added

- **Per-App "VPN Only" Policy**: Blocks traffic without falling back when VPN disconnects; added quick-policy filters in App Routing and a Blocked node in Topology.
- **Automation Control API & Command Builder**: Control routing and query status from Tasker, MacroDroid, Termux, or ADB, with an in-app command builder and local test runner.
- **Theme & Colors Page**: Added dynamic color, 15 presets, multiple palette styles, dark-only true-black AMOLED mode, and backup support.
- **Bottom Bar Styles & Swipe Switching**: Added Docked and Floating / Compact bottom bars with drag-to-switch-tab support.

### Improved

- Improved light/dark theme transition smoothness and unified segmented toggle styling across the app.
- Refined tablet portrait and wide-screen layouts.

### Fixed

- Fixed the Stats search bar collapse jump, incomplete Theme page back animation, and occasional pill clipping on the compact bottom bar.

## v1.19.2 - 2026-12-25

**中文**

### 新增

- **单应用一键禁网与仅限 Wi-Fi 快捷策略**：在单应用、批量分配和场景覆盖选择器中新增「仅限 Wi-Fi」（仅走在线 Wi-Fi，无 Wi-Fi 时自动阻断且不回退蜂窝）与「禁止联网」（内核级 IPv4/IPv6 `unreachable` + 绕过 VPN）；支持配置导入导出与拓扑/徽章状态展示。
- **场景触发支持指定或排除特定 VPN 应用**：场景的 VPN 开启/关闭条件新增「全部 VPN / 仅指定 / 排除指定」过滤范围（例如排除 Tailscale 等组网工具），支持配置导入导出。

### 优化

- **单应用分流设置面板与快捷策略卡片优化**：将快捷策略重构为双列 M3E 磁贴（支持红/蓝语义高亮与再次点击一键恢复系统默认），抽离通道内 VPN/HTTP 代理提示为独立紧凑提示条，精简「禁用 IPv6」图标文案并在「禁止联网」时自动置灰联动；单应用面板改为驻留式实时生效并在标题栏提供轻量关闭按钮（批量与场景选择器保持点击即关闭）。
- **流量统计横屏与平板宽屏布局适配**：针对横屏/平板优化顶栏紧凑排列、双栏总览与通道分布卡片、以及多列应用/进程网格。

### 修复

- **修复 Root `mihomo` 透明代理进程未检出问题（#16）**：支持识别 `uid < 10000` 运行的 `mihomo`/`sing-box`/`clash-meta` 透明代理进程并自动匹配默认模板格式；进入工具页或透明代理配置页时自动刷新诊断状态。

**English**

### Added

- **Per-App Block Internet & Wi-Fi-Only Quick Policies**: Added "Wi-Fi only" (routes over online Wi-Fi only and blocks fail-closed without falling back to cellular) and "Block internet" (kernel-level IPv4/IPv6 `unreachable` with VPN bypass) across single-app, batch assign, and scenario override pickers, complete with `ConfigTransfer` backup/restore, topology mapping, and badge display.
- **Include / Exclude VPN App Filters in Scenario Triggers**: Added "All VPNs / Only selected / Exclude selected" filtering for scenario VPN connected/disconnected triggers (e.g., excluding mesh tools such as Tailscale), with full `ConfigTransfer` round-trip support.

### Improved

- **Single-App Routing Sheet & Quick Policy Tiles Redesign**: Refactored quick policies into a 2-column M3E tile row (with blue/red semantic highlight and tap-again-to-reset-default), extracted VPN/HTTP proxy bypass notes into a compact banner below channel rows, updated the "Disable IPv6" icon and single-line copy with automatic dim/covered state when "Block internet" is active, and kept the single-app sheet open for live multi-option edits with a lightweight close button (batch and scenario pickers still dismiss on tap).
- **Landscape & Tablet Layout for Traffic Statistics**: Added a compact single-row header, dual-pane overview and channel distribution cards, and multi-column app/process grids for wide screens.

### Fixed

- **Fixed Root `mihomo` Transparent Proxy Detection (#16)**: Detected `mihomo`/`sing-box`/`clash-meta` transparent proxy processes running under `uid < 10000` with matching default template format, and automatically refreshed diagnostics when opening the Tools or Proxy Upstream screen.

## v1.19.1 - 2026-12-21

**中文**

### 优化

- **路由同步性能大幅优化**：在支持的设备上批量执行实时策略路由（`ip rule`）与作用域内 DNS 防火墙（`iptables-restore`）事务更新，缩短双卡查询并在排队同步间复用通道快照，流量统计规则改为增量对账以保留实时计数。

### 修复

- **修复副卡「自动」模式单向锁死、开机广播超时及动态首选 UID 残留（#15）**：副卡自动模式改为双向切换（请求方式连续失败 2 次或曾成功后连续失败 3 次才降级，兼容方式失败 1 次即切回请求方式并恢复属性）；链路与 VPN 断开重同步改为先同步路由再非阻塞检查副卡拉起；`service.d` 启动脚本改用 `setsid`/`nohup` 脱离会话并在应用启动时同步更新；首次开机同步前清理上次重启残留的本模块动态 `mobile_data_preferred_uids`（保留系统/第三方条目）；诊断日志补充副卡守护进程状态与开机日志分段，加载期间禁用导出/复制按钮。
- **优化开机及后台恢复唤醒机制以绕过应用冻结**：优先通过同步 `ContentProvider.call` 直连唤醒以自动解冻被 AOSP/OEM 墓碑冻结的进程并合并并发恢复请求，失败时降级为带 `FLAG_RECEIVER_FOREGROUND` 与临时白名单选项的前台广播并收紧接收器执行超时，消除 HyperOS 等系统下的冻结拦截与广播 ANR 警告。

**English**

### Performance

- **Major Route Sync Speedup**: Batched live policy rule (`ip rule`) updates and scoped DNS firewall (`iptables-restore`) transactions on supported devices, shortened dual-SIM inventory queries while sharing snapshots across queued syncs, and switched traffic accounting rules to incremental reconciliation to preserve live counters.

### Fixed

- **Fixed Secondary SIM Auto Mode Latching, Boot Broadcast Timeout & Stale Dynamic Preferred UIDs (#15)**: Made Auto mode bidirectional (downgrading from Request mode after 2 failures, or 3 failures after a prior success, and reverting from Compatibility mode back to Request mode after 1 failure while restoring the system property); made link-change and VPN-disconnect resyncs run route sync before non-blocking secondary SIM checks; hardened the `service.d` launcher with `setsid`/`nohup` and synced it on app startup; cleared stale dynamic `mobile_data_preferred_uids` from previous boots before the first sync (preserving foreign/system entries); added a secondary SIM daemon & boot log section to diagnostics and disabled export/copy actions while loading.
- **Improved Boot & Background Restore Wakeup Against App Freezing**: Switched primary wakeup to synchronous `ContentProvider.call` to thaw AOSP/OEM frozen processes and coalesce concurrent restore requests, upgraded the fallback broadcast with `FLAG_RECEIVER_FOREGROUND` and temporary allowlist options, and bounded receiver execution time to eliminate freeze denials and broadcast ANR warnings on HyperOS and similar ROMs.

## v1.19.1-beta.1 - 2026-12-21

**中文**

### 优化

- **路由同步性能大幅优化**：在支持的设备上批量执行实时策略路由（`ip rule`）与作用域内 DNS 防火墙（`iptables-restore`）事务更新，缩短双卡查询并在排队同步间复用通道快照，流量统计规则改为增量对账以保留实时计数。

### 修复

- **修复副卡「自动」模式单向锁死、开机广播超时及动态首选 UID 残留（#15）**：副卡自动模式改为双向切换（请求方式连续失败 2 次或曾成功后连续失败 3 次才降级，兼容方式失败 1 次即切回请求方式并恢复属性）；链路与 VPN 断开重同步改为先同步路由再非阻塞检查副卡拉起；`service.d` 启动脚本改用 `setsid`/`nohup` 脱离会话并在应用启动时同步更新；首次开机同步前清理上次重启残留的本模块动态 `mobile_data_preferred_uids`（保留系统/第三方条目）；诊断日志补充副卡守护进程状态与开机日志分段，加载期间禁用导出/复制按钮。
- **优化开机及后台恢复唤醒机制以绕过应用冻结**：优先通过同步 `ContentProvider.call` 直连唤醒以自动解冻被 AOSP/OEM 墓碑冻结的进程并合并并发恢复请求，失败时降级为带 `FLAG_RECEIVER_FOREGROUND` 与临时白名单选项的前台广播并收紧接收器执行超时，消除 HyperOS 等系统下的冻结拦截与广播 ANR 警告。

**English**

### Performance

- **Major Route Sync Speedup**: Batched live policy rule (`ip rule`) updates and scoped DNS firewall (`iptables-restore`) transactions on supported devices, shortened dual-SIM inventory queries while sharing snapshots across queued syncs, and switched traffic accounting rules to incremental reconciliation to preserve live counters.

### Fixed

- **Fixed Secondary SIM Auto Mode Latching, Boot Broadcast Timeout & Stale Dynamic Preferred UIDs (#15)**: Made Auto mode bidirectional (downgrading from Request mode after 2 failures, or 3 failures after a prior success, and reverting from Compatibility mode back to Request mode after 1 failure while restoring the system property); made link-change and VPN-disconnect resyncs run route sync before non-blocking secondary SIM checks; hardened the `service.d` launcher with `setsid`/`nohup` and synced it on app startup; cleared stale dynamic `mobile_data_preferred_uids` from previous boots before the first sync (preserving foreign/system entries); added a secondary SIM daemon & boot log section to diagnostics and disabled export/copy actions while loading.
- **Improved Boot & Background Restore Wakeup Against App Freezing**: Switched primary wakeup to synchronous `ContentProvider.call` to thaw AOSP/OEM frozen processes and coalesce concurrent restore requests, upgraded the fallback broadcast with `FLAG_RECEIVER_FOREGROUND` and temporary allowlist options, and bounded receiver execution time to eliminate freeze denials and broadcast ANR warnings on HyperOS and similar ROMs.

## v1.19.0 - 2026-12-21

**中文**

### 新增

- **热点下游 IP 模式与信道选择**：热点管理支持切换「双栈 / 仅 IPv4 / 仅 IPv6」三种下游 IP 模式，编辑配置支持按当前频段与国家码选择 SoftAP 信道，并在面板实时展示热点频段、信道与带宽信息；同步精简热点与副卡相关界面文案。
- **副卡自动激活模式**：副卡数据通道新增默认「自动」激活方式，优先使用请求方式并在建链失败时自动回退至兼容方式，展开详情同步显示当前生效方式。

### 修复

- **修复重启后副卡未在后台自启及关闭 Wi-Fi 无法恢复分流（#15）**：新增 `service.d` 副卡开机启动脚本，为后台恢复广播补齐 stopped 状态唤醒标志，并在链路切换重同步时按开关检查拉起副卡，消除仅动态规则场景下开机清理脚本的竞争问题。

**English**

### Added

- **Hotspot Downstream IP Mode & Channel Selection**: Added Dual-stack, IPv4 Only, and IPv6 Only downstream IP modes for hotspot tethering, added band- and country-aware SoftAP channel selection in hotspot configuration, and displayed live radio band, channel, and bandwidth on the hotspot panel; simplified cellular and hotspot UI copy.
- **Secondary SIM Auto Activation Mode**: Added a default Auto activation mode for the secondary cellular channel that tries Request mode first and falls back to Compatibility mode on failure, showing the active mode in expanded details.

### Fixed

- **Fixed Secondary SIM Background Boot Auto-Start & Post-Wi-Fi-Off Route Recovery (#15)**: Added a `service.d` boot launcher for the secondary SIM daemon, added stopped-package wakeup flags to restore broadcasts, checked secondary SIM auto-start during link-change resyncs, and removed the boot cleanup race when only dynamic rules are configured.

## v1.18.2 - 2026-12-21

**中文**

### 修复

- **修复重启后副卡自动启动与延迟上线未恢复分流（#15）**：开机恢复改为解锁感知并无条件响应解锁事件，后台链路监听由前缘节流改为尾缘防抖并精简并发广播；副卡在线校验增加 IP 与默认路由判定，延长漫游/eSIM 退避恢复窗口并在重装前加入释放沉淀与解锁自检，同时支持前台监听受限副卡网络。
- **修复应用分流出口监测误判与前台频繁重同步**：将双向流量统计 `CONNMARK` 迁移至带签名的隔离位段并采用稳定槽位分配，避免与系统/OEM 连接标记冲突；缺少出站发包证据的孤立入站计数不再触发逃逸告警；为前台网络回调增加粗粒度指纹去重，消除纯信号波动引发的重复全量同步。

**English**

### Fixed

- **Fixed Secondary SIM Boot Auto-Start & Late-Link Route Recovery (#15)**: Made boot restoration unlock-aware with unconditional unlock wakeups, switched background link monitoring from leading-edge throttling to trailing-edge debouncing with coalesced broadcasts, required IP and default-route readiness for secondary SIM detection with extended roaming/eSIM recovery backoff and teardown settle delay, and enabled foreground observation of restricted secondary cellular networks.
- **Fixed False-Positive Egress Escape Alerts & Foreground Resync Churn**: Relocated bidirectional traffic `CONNMARK` accounting to an isolated signed bitfield with stable slot allocation to avoid system/OEM mark collisions, stopped classifying zero-TX orphan RX counters as escapes, and added coarse link-fingerprint deduplication to foreground network callbacks.

## v1.18.1 - 2026-12-20

**中文**

### 变更

- **主页面切换体验与性能优化**：主标签页切换改用临界阻尼弹簧动效并优化页面保活与渲染隔离，离屏页面的实时轮询与动效按激活状态自动暂停，减少切页抖动与掉帧。
- **开关与设置页界面统一**：全应用开关统一为 Material 3 Expressive 样式（开启/关闭态内嵌图标、整行可点击热区与分段圆角列表），更换更贴合语义的设置项图标；「动态取色」「预测式返回动画」在不支持的系统版本上改为自动关闭置灰并标注原因；工具页「VPN 管理」图标改为垂直居中并精简为单行副标题。

### 修复

- **修复移动数据首选 UID 残留导致分流异常持久化（#15）**：修复多应用写入 `mobile_data_preferred_uids` 时的 Shell 引号转义、清空规则时未删除系统键值以及模块卸载后残留的问题，避免应用在取消分流或保留数据重刷后仍被系统持久绑定至移动数据而无法访问局域网。

**English**

### Changed

- **Main Tab Switching Performance & Motion**: Adopted a critically-damped spring transition with page keep-alive, render-layer isolation, and active-tab gating for off-screen polling and animations to keep tab switches smooth.
- **Unified M3 Expressive Switches & Settings Layout**: Standardized switches across the app with Material 3 Expressive check/close thumb icons, full-row tap targets, segmented rounded rows, and clearer semantic icons; replaced Android version suffixes on Dynamic Colour and Predictive Back with disabled unsupported states; vertically centered the Tools VPN row icon with a single-line summary.

### Fixed

- **Fixed Persistent Cellular Pinning via Stale `mobile_data_preferred_uids` (#15)**: Fixed shell quoting for multi-UID writes, deleted the setting key when empty, expanded cleanup on rule clear, and added uninstall cleanup so apps no longer stay pinned to cellular data (blocking LAN access) after clearing rules or dirty-flashing.

## v1.18.0 - 2026-12-18

**中文**

### 新增

- **实时双向流量与分流出口监测**：支持查看实时通道下的活跃应用及应用对应的出口通道拆分，并对非预期出口流量提供告警与计数重置。
- **自定义日期范围统计**：新增自定义日期范围选择与预设（昨天 / 上月 / 上个账期），按跨度切换小时、天或周粒度，并支持对应范围的 CSV 导出。
- **双卡独立账单起始日**：SIM 套餐配额用量独立于当前时间筛选范围，支持为各 SIM 卡单独设置账单起始日。

### 变更

- **流量图表与数值显示调整**：实时速率图与历史趋势图改为全宽带刻度上限布局与平滑曲线；滚动数字拆分为整数、小数点与小数位独立槽位。
- **按进程列表排版调整**：实时「按进程」列表改为双行结构（首行显示应用或进程名，次行显示精简通道标签与连接数），并缩短顶部筛选标签文案。

### 修复

- **修复规则同步期间的短暂漏流**：规则同步改为先写入临时规则再替换原规则，避免同步窗口内新建连接回退到默认网络。
- **修复分流出口监测误判**：统计链排除局域网直连、副 VPN 内网穿透、同链 IPv6 前缀及离线回退场景，并在切换分流目标或故障转移时重置旧计数。
- **修复热点通道详情与设备状态偏差**：热点通道详情改为展示在线热点设备列表并过滤离线 ARP 缓存，不再显示本地应用流量区块。
- **修复实时总览下拉卡片分离及自定义日期选择器窄屏换行问题**。

**English**

### Added

- **Realtime Bidirectional Traffic & Egress Monitoring**: Added live per-channel app breakdowns, per-app egress interface splits, unexpected-egress alerts, and counter reset.
- **Custom Date Range Statistics**: Added a custom date range picker with presets (Yesterday / Last Month / Last Cycle), span-based hourly/daily/weekly granularity, and matching CSV export.
- **Per-SIM Billing Cycle Start Days**: Decoupled SIM quota progress from the active chart time range and added independent billing start days per SIM.

### Changed

- **Traffic Charts & Rolling Digits**: Updated live speed and history trend charts to full-width layouts with stepped scale ceilings and smooth curves; split rolling metrics into separate integer, decimal-point, and fractional slots.
- **Compact Two-Line Process Rows**: Updated the live Processes list to two-line rows (name on line 1, compact channel badge and socket summary on line 2) with shorter filter pill labels.

### Fixed

- **Fixed Brief Traffic Leaks During Route Sync**: Switched policy-route updates to a make-before-break sequence so new connections do not fall back to the default network mid-sync.
- **Fixed False-Positive Egress Alerts**: Excluded LAN bypass, secondary VPN intranet passthrough, on-link IPv6 prefixes, and offline-fallback channels from escape accounting, and cleared stale counters on target or failover changes.
- **Fixed Hotspot Channel Details & Client Status**: Replaced local app lists on hotspot channels with online tethered clients, filtering out stale offline ARP entries.
- **Fixed card tearing when pulling down the live overview and header wrapping in the custom date range picker on narrow screens**.

## v1.17.0 - 2026-12-18

**中文**

### 新增

- **独立「流量统计」主导航页**：
  - 将流量统计升级为第 5 个主页面（总览 / 按通道 / 按应用 / 按进程），默认展示实时速率与排名，支持按活跃排序、暂停刷新与下拉刷新。
  - 提供实时、今日、近 7 天、本月四种统计视图，支持热点转发流量、已卸载应用历史流量、系统 UID 候选进程查看、按通道与按应用双向筛选、SIM 月度配额设置、CSV 导出及配置备份恢复。
- **双栈公网出口检测与连通探测**：
  - 公网出口检测新增 IPv4 / IPv6 双栈探测与结构化结果展示，统一管理直连、VPN 与连通探测节点并支持一键复制地址。
  - 新增多端点并发主动连通探测；设置页新增系统联网验证（Captive Portal）预设与自定义地址设置，支持检测当前系统默认地址。
- **网络拓扑自适应与诊断时间线**：
  - 网络拓扑支持随屏幕横竖屏自动调整流向（竖屏横向展开、横屏纵向展开），并优化节点排布以减少连线交叉。
  - 运行日志新增事件时间线视图，按时间顺序展示规则同步、通道切换、VPN 变化与模块状态事件。

### 变更

- **精简顶栏与界面交互**：主顶栏改为单行显示当前页标题（仅多选模式显示已选计数），移除工具与设置页内重复标题；适配窄屏手机以完整展示当前情景策略名称，并防止弹窗标题异常换行。
- **重构通道卡片与趋势图表**：精简网络通道卡片排版，将完整实时统计迁入流量统计页；重绘分时与 7 日趋势图并优化手势拖拽与切换动画。
- **提升模块配置读取效率**：减少系统进程对分流配置与启动状态的重复读取。

### 修复

- **修复软重启后按应用固定物理通道失效的问题**：确保在系统启动完成及配置更新后及时校准启动状态。
- **修复系统进程卡顿引发的异常软重启**：将网络状态监听与广播恢复处理迁至后台线程执行。
- **修复应用从后台恢复后规则同步偶发 30 秒超时的问题**：自动淘汰空闲过久的 Root 会话并在超时后自动重试。
- **修复系统 UID 流量归因偏差、VPN/SIM 通道分类错误以及热点 VPN 回退提示误标红的问题**。

**English**

### Added

- **Dedicated Traffic Statistics Tab**:
  - Promoted Traffic Statistics to a 5th main tab (Overview / Channels / Apps / Processes), defaulting to live speed and ranking views with active-first sorting, pause toggle, and pull-to-refresh.
  - Added Realtime, Today, 7 Days, and This Month views with hotspot tethering stats, uninstalled app history, system UID candidate process details, channel/app cross-filtering, SIM monthly quota alerts, CSV export, and backup/restore support.
- **Dual-Stack Egress Check & Connectivity Probing**:
  - Added IPv4/IPv6 dual-stack public egress checks and structured result cards, unifying Direct, VPN, and Connectivity test endpoints with one-tap URL copy.
  - Added concurrent multi-endpoint connectivity probing, plus system Captive Portal presets and custom URL configuration with current-default detection.
- **Auto-Orienting Topology & Event Timeline**:
  - Topology now adapts layout direction to screen orientation (horizontal in portrait, vertical in landscape) and reduces edge crossings.
  - Added an Event Timeline view in Runtime Logs summarizing route syncs, failovers, VPN transitions, and hook events chronologically.

### Changed

- **Streamlined Top Bar & UI Polish**: Switched the main top bar to a single-line current-tab title (keeping selection count in batch mode only), removed duplicate page headings in Tools and Settings, adapted narrow-screen layout to keep the active strategy name visible, and prevented awkward dialog title wrapping.
- **Refined Channel Cards & Trend Charts**: Simplified channel cards by moving full live telemetry into the Traffic tab; redesigned hourly and 7-day trend charts with smoother gestures and transitions.
- **Reduced Redundant Hook Reads**: Cached rule snapshot metadata and boot state in system hooks to avoid repeated disk reads.

### Fixed

- **Fixed per-app physical channel pinning failing after soft reboots** by revalidating boot state once startup completes or snapshots change.
- **Fixed soft reboots caused by system main-thread stalls** by moving broadcast and connectivity callbacks to a background thread.
- **Fixed occasional 30-second root sync timeouts after background freezing** by expiring idle root sessions and retrying once with a fresh session.
- **Fixed system UID traffic attribution mismatches, VPN/SIM channel misclassification, and red error tinting on normal hotspot VPN fallback notices**.

## v1.16.3 - 2026-12-15

**中文**

### 修复

- **修复 VPN UID 分流 Hook 导致的 `system_server` 锁序反转死锁与 Watchdog 重启（Issue #14）**：移除 `VpnUidRoutingHook` 持 `Vpn` 锁路径下对 `VpnManagerService.mVpns` 锁的反向获取，改为独立叶锁注册表 `ActiveVpnOwnerRegistry` 跟踪活跃 VPN 宿主 UID 并在对端状态变化时异步刷新，消除频繁切换 VPN / 代理 / 私有 DNS 时触发的 `Vpn ↔ mVpns` 循环死锁，同时完整保留单副 VPN 与主/副双 VPN 共存防环路行为。
- **修复切换系统默认上网数据卡后副卡通道卡在「等待网络建立」（Issue #13）**：修复 `DualSimDaemon` 在切卡过渡期因旧主卡网络尚未拆除而误判已在线并跳过重连的问题（切卡后 4 秒固定校验兜底），新增蜂窝网络被动拓扑监听与前台限频自愈重连。

**English**

### Fixed

- **Fixed `system_server` Watchdog Deadlock from `Vpn` ↔ `mVpns` Lock-Order Inversion (Issue #14)**: removes `synchronized(mVpns)` lookups from `Vpn`-locked paths in `VpnUidRoutingHook` and replaces them with a dedicated leaf-lock `ActiveVpnOwnerRegistry` that tracks active VPN owner UIDs and refreshes peers asynchronously, eliminating circular deadlocks during frequent VPN / proxy / Private DNS switches while preserving standalone secondary VPN and multi-VPN anti-loop behavior.
- **Fixed Secondary SIM Channel Stuck at "Waiting for Network" After Switching Default Data SIM (Issue #13)**: prevents `DualSimDaemon` from skipping recovery when an outgoing old primary network is still tearing down (4s post-handover check), and adds a passive cellular topology monitor plus rate-limited foreground recovery.

## v1.16.3-beta.1 - 2026-12-14

**中文**

### 修复

- **修复切换系统默认上网数据卡后副卡通道卡在「等待网络建立」（Issue #13）**：修复 `DualSimDaemon` 在切卡过渡期因旧主卡网络尚未拆除而误判已在线并跳过重连的问题，切卡后固定在 4 秒后触发校验兜底；新增覆盖蜂窝网络的被动拓扑监听以捕获系统默认数据卡变更与旧主网滞后拆除；同时在应用前台刷新双卡状态时增加限频自愈重连（30 秒冷却、单次离线最多 2 次，切卡或恢复在线后立即重置）。

**English**

### Fixed

- **Fixed Secondary SIM Channel Stuck at "Waiting for Network" After Switching Default Data SIM (Issue #13)**: prevents `DualSimDaemon` from skipping recovery when an outgoing old primary network is still tearing down during a DDS handover (scheduling a 4s post-handover check), adds a passive cellular topology monitor to catch default-SIM changes and delayed teardowns, and adds rate-limited foreground recovery (30s cooldown, max 2 attempts per offline episode, reset on DDS switch or recovery).

## v1.16.2 - 2026-12-13

**中文**

### 新增

- **关于卡片手动检查更新**：在设置「关于」卡片新增「检查更新」按钮，支持拉取最新版本清单并弹窗提示更新、跳转下载 APK 或打开 GitHub 渲染版更新日志，同时对超时、网络不可达与无效清单提供清晰的中英文错误提示。

### 变更

- **设置页「关于」与「配置备份」卡片视觉优化**：对齐 Material 3 按钮与徽章层级，关于卡片展示应用图标及版本 / `Android 11+` / `GPL-3.0` 徽章。

### 修复

- **修复容灾自定义 204 探测策略**：配置自定义 204 探测地址时不再被系统 `NET_CAPABILITY_VALIDATED` 快速短路，且严格要求返回 `HTTP 204`，避免 Captive Portal 的 `200 OK` 登录页被误判为外网畅通。
- **修复诊断日志脱敏边界问题**：按真实位序保留压缩 IPv6 前 32 位（修复 `2001::beef/128` 暴露后缀及末尾 `::` 漏脱敏）、提前处理 IPv4 映射/混合 IPv6 并保留紧邻冒号分隔符，并将重叠的 SSID、私有 DNS 与自定义探针 URL 合并为单次原子替换以防拆分或二次改写占位符。

**English**

### Added

- **Manual Update Checker in About Card**: adds a **Check for updates** button in Settings → About that fetches the latest manifest, shows an update dialog with APK download and rendered GitHub changelog links, and displays clear localized messages for timeout, network, HTTP, and manifest errors.

### Changed

- **About & Config Backup Card Visual Polish**: aligns Material 3 button and badge hierarchy across both cards and displays the app icon alongside version / `Android 11+` / `GPL-3.0` badges in About.

### Fixed

- **Fixed Custom Failover 204 Probe Policy**: skips the platform `NET_CAPABILITY_VALIDATED` shortcut whenever a custom probe URL is configured and strictly requires `HTTP 204` so captive-portal `200 OK` pages are not treated as online.
- **Fixed Diagnostic Log Redaction Edge Cases**: retains compressed IPv6 prefix bits by position (fixing suffix leaks like `2001::beef/128` and trailing `::` misses), redacts IPv4-mapped/mixed IPv6 literals while preserving adjacent colon delimiters, and atomically replaces overlapping SSIDs, private DNS hosts, and custom probe URLs in a single pass.

## v1.16.1 - 2026-12-09

**中文**

### 新增

- **诊断日志增强与隐私脱敏导出**：新增应用内运行事件环形缓冲与扩展 Logcat 采集，补充应用版本、活动通道联网验证（`VALIDATED`）、默认数据卡、Captive Portal、容灾配置与 Hook 运行时缓存快照；日志弹窗新增默认开启的隐私脱敏开关（隐藏 SSID、公网 IPv4/IPv6、MAC、私有 DNS 与自定义探针 URL）及刷新按钮。
- **系统联网验证展示与默认数据卡优先排序**：多卡蜂窝通道优先将默认数据卡排在前列，并在通道卡片与详情页展示系统联网验证状态。
- **自定义 204 连通性探测地址**：支持在设置中自定义容灾 204 探针 URL（同步纳入配置导入导出），默认探测改为多端点并发竞速以降低单一端点超时误判。

### 修复

- **修复 VPN 虚拟网卡重编号（如 `tun1 → tun2`）后 UID 分流丢失**：规则缓存新增 `#vpnpkg:` 宿主包名映射，Hook 按 VPN 宿主包名匹配并跟随新网卡，避免 VPN 热重建导致分流失效。
- **修复容灾联网检测与诊断日志采集问题**：204 探测忽略无 `INTERNET` 能力网络并优先使用已验证网络；修复诊断日志中离线阻断（`unreachable`）规则被误报为未生效、裸 `ip` 命令调用、策略路由截断及缺少 IPv6 / 非全局 VPN 子表路由的问题。

**English**

### Added

- **Enhanced Diagnostics & Privacy Redaction**: adds an in-app runtime event ring buffer and expanded Logcat capture, plus app version, active channel validation (`VALIDATED`), default data SIM, Captive Portal, failover config, and hook runtime cache snapshots; adds a default-on privacy redaction toggle (hiding SSIDs, public IPv4/IPv6, MACs, private DNS host, and custom probe URL) and refresh button to the log dialog.
- **System Validation Indicator & Default Data SIM Ordering**: sorts the default data SIM first among cellular channels and shows system `VALIDATED` status on channel cards and detail sheets.
- **Custom 204 Connectivity Probe URL**: allows configuring a custom failover 204 probe endpoint (included in config backup/restore) and races multiple built-in endpoints concurrently to reduce false positives.

### Fixed

- **Fixed VPN UID Routing Loss Across `tun` Renumbering (e.g., `tun1 → tun2`)**: publishes `#vpnpkg:` owner-package mappings in the rule cache so `VpnUidRoutingHook` tracks VPN hot-swaps by owner package instead of stale interface names.
- **Fixed Failover Probe Filtering & Diagnostics Collection Issues**: ignores non-`INTERNET` networks and prefers `VALIDATED` ones during failover checks; fixes offline-blocked (`unreachable`) rules being misreported as ineffective, bare `ip` calls, truncated policy rule dumps, and missing IPv6 / split-VPN routes in diagnostics.

## v1.16.0 - 2026-12-08

**中文**

### 新增

- **物理通道（Wi-Fi / 以太网）系统层 NetId 绑定**：将 `ConnectivityService` 按 UID 的 `NetId` 绑定从蜂窝扩展至主/副 Wi-Fi 与有线以太网，使分流至物理通道的应用在活跃 VPN 环境下可直接经由对应通道解析真实 DNS 并正常完成 STUN / ICE 建连。
- **单通道离线禁止回退（断网保护，Issue #11）**：在单通道「离线备用通道」中新增「禁止回退（离线断网）」，支持单通道直阻与多跳备用链末端阻断，通道离线时通过 `pref 14500` IPv4/IPv6 `unreachable` 阻断出站以防回退泄漏，并同步支持配置导入导出及横幅/详情/拓扑状态展示。
- **Wi-Fi 详情系统选网诊断标签**：在双 Wi-Fi 详情页展示自动连接、计费属性、用户手动首选与选网状态等诊断标签（兼容 Android 11+）。

### 变更

- **精简与规范中英文文案**：修正双 Wi-Fi 方案指引、信道标签、模块简介与诊断提示中的过时或冗余表述，清理未使用的遗留字符串。

**English**

### Added

- **Per-UID NetId Pinning for Wi-Fi & Ethernet**: extends `ConnectivityService` per-UID `NetId` binding beyond cellular to primary/secondary Wi-Fi and Ethernet so routed apps resolve real DNS over the bound physical link and complete STUN/ICE even while a VPN is active.
- **Per-Channel Offline Fallback Blocking / Fail-Closed (Issue #11)**: adds a **Block fallback (disconnect offline)** policy to each channel's backup picker (direct or end-of-chain), enforcing `pref 14500` IPv4/IPv6 `unreachable` rules when offline to prevent fallback IP leaks, with config backup/restore and banner/detail/topology indicators.
- **Wi-Fi Selection Diagnostic Tags**: shows auto-join, meteredness, user-preferred, and selection-status tags in the Wi-Fi detail sheet (Android 11+).

### Changed

- **Refined Bilingual Copy**: tightens verbose wording, updates outdated Dual Wi-Fi guidance, channel labels, module description, and diagnostics, and removes unused legacy strings.

## v1.15.1 - 2026-12-07

**中文**

### 新增

- **IPv6 内核能力探测、分应用禁用 IPv6 与三级 IPv6 DNS 回落**：启动及通道同步时探测设备 `ip -6 rule`、`ip6tables -t filter` 与 `ip6tables -t nat` 能力，支持在规则详情中按应用禁用 IPv6（`unreachable` 策略路由），并在缺少 `ip6tables -t nat` 的内核上自动通过 L2 `filter REJECT` 回落或 L3 `ip -6 rule` 阻断 IPv6 DNS。
- **每通道 DNS 出口与泄漏诊断**：支持按通道核验 DNS 出口并检测潜在 DNS 泄漏，详情同步展示于「模块运行状态」及诊断导出日志。

### 优化

- **双 Wi-Fi 管理界面 UI/UX 重构**：合并顶部卡片为统一的 Material 3 `surfaceContainerLow`/`surfaceContainerHigh` 总控卡片；附近可用 Wi-Fi 列表新增「全部 / 已保存 / 无频段冲突」筛选与 M3 Expressive 切换动效，已连接主 Wi-Fi 排在副 Wi-Fi 上方，密码弹窗支持显示/隐藏密码，并简化扫描按钮与展开后的诊断排版。
- **VPN Hook 状态收口至「模块运行状态」**：移除 VPN 管理页面常态下的「Hook 就绪」徽章及冗余前缀，改为仅在未就绪时提示「需重启」，并在「模块运行状态 → 展开诊断详情」中集中展示 `多 VPN 共存` 与 `VPN 隐藏` Hook 状态。

### 修复

- **修复第三方 / 类原生 ROM 硬件双 Wi-Fi 激活错误（Issue #10）**：解耦硬件品牌（`Build.MANUFACTURER` / `Build.BRAND`）与运行系统框架，改为运行时批量探测 `SlaveWifiService`、ROM 属性与实际安装的 Wi-Fi 资源包（兼容 `com.google.android.wifi.resources` 与 `com.android.wifi.resources`）；刷入 AOSP / LineageOS 等第三方 ROM 的小米/红米/POCO/三星设备将自动回退至 `AOSP_OVERLAY`，不再误调用 `SlaveWifiBridge` 或写入 MIUI 设置；缺少 `SlaveWifiService` 时提供明确切换引导，并在副 Wi-Fi 连接成功后自动清除残留错误提示。

**English**

### Added

- **IPv6 Kernel Capability Probing, Per-App IPv6 Disable & 3-Tier IPv6 DNS Fallback**: probes `ip -6 rule`, `ip6tables -t filter`, and `ip6tables -t nat` at runtime, adds per-app IPv6 disable (`unreachable` policy routing), and falls back cleanly via L2 `filter REJECT` or L3 `ip -6 rule` DNS blocking on kernels without `ip6tables -t nat`.
- **Per-Channel DNS Egress & Leak Diagnostics**: verifies per-channel DNS egress and detects potential DNS leaks in Module Running Status and exported diagnostics.

### Improved

- **Dual Wi-Fi Management UI/UX Redesign**: unifies top cards into a Material 3 `surfaceContainerLow`/`surfaceContainerHigh` overview card, adds All / Saved / No-Conflict scan filters with M3 Expressive motion, sorts connected Primary Wi-Fi above Secondary Wi-Fi, adds a password visibility toggle, simplifies the scan button, and compacts expanded diagnostics.
- **Consolidated VPN Hook Status in Module Running Status**: removes redundant "Hook Ready" badges from VPN Management (keeping on-demand "Reboot Needed" indicators when not ready) and displays `Multi-VPN` / `VPN Hide` hook readiness in **Module Running Status → Details**.

### Fixed

- **Fixed Dual Wi-Fi Activation on Custom/AOSP ROMs (Issue #10)**: decouples hardware OEM branding from the running OS framework by probing `SlaveWifiService`, ROM properties, and installed Wi-Fi resources packages (`com.google.android.wifi.resources` / `com.android.wifi.resources`) at runtime so Xiaomi/Redmi/POCO/Samsung devices on AOSP/LineageOS fall back cleanly to `AOSP_OVERLAY` without invoking `SlaveWifiBridge` or MIUI settings; adds an actionable missing-service error with a one-tap **Switch Scheme** button and clears stale error banners once secondary Wi-Fi connects.

## v1.15.1-beta.1 - 2026-12-07

**中文**

### 新增

- **IPv6 内核能力探测、分应用禁用 IPv6 与三级 IPv6 DNS 回落**：启动及通道同步时探测设备 `ip -6 rule`、`ip6tables -t filter` 与 `ip6tables -t nat` 能力，支持在规则详情中按应用禁用 IPv6（`unreachable` 策略路由），并在缺少 `ip6tables -t nat` 的内核上自动通过 L2 `filter REJECT` 回落或 L3 `ip -6 rule` 阻断 IPv6 DNS。
- **每通道 DNS 出口与泄漏诊断**：支持按通道核验 DNS 出口并检测潜在 DNS 泄漏，详情同步展示于「模块运行状态」及诊断导出日志。

### 优化

- **双 Wi-Fi 管理界面 UI/UX 重构**：合并顶部卡片为统一的 Material 3 `surfaceContainerLow`/`surfaceContainerHigh` 总控卡片；附近可用 Wi-Fi 列表新增「全部 / 已保存 / 无频段冲突」筛选与 M3 Expressive 切换动效，已连接主 Wi-Fi 排在副 Wi-Fi 上方，密码弹窗支持显示/隐藏密码，并简化扫描按钮与展开后的诊断排版。
- **VPN Hook 状态收口至「模块运行状态」**：移除 VPN 管理页面常态下的「Hook 就绪」徽章及冗余前缀，改为仅在未就绪时提示「需重启」，并在「模块运行状态 → 展开诊断详情」中集中展示 `多 VPN 共存` 与 `VPN 隐藏` Hook 状态。

### 修复

- **修复第三方 / 类原生 ROM 硬件双 Wi-Fi 激活错误（Issue #10）**：解耦硬件品牌（`Build.MANUFACTURER` / `Build.BRAND`）与运行系统框架，改为运行时批量探测 `SlaveWifiService`、ROM 属性与实际安装的 Wi-Fi 资源包（兼容 `com.google.android.wifi.resources` 与 `com.android.wifi.resources`）；刷入 AOSP / LineageOS 等第三方 ROM 的小米/红米/POCO/三星设备将自动回退至 `AOSP_OVERLAY`，不再误调用 `SlaveWifiBridge` 或写入 MIUI 设置；缺少 `SlaveWifiService` 时提供明确切换引导，并在副 Wi-Fi 连接成功后自动清除残留错误提示。

**English**

### Added

- **IPv6 Kernel Capability Probing, Per-App IPv6 Disable & 3-Tier IPv6 DNS Fallback**: probes `ip -6 rule`, `ip6tables -t filter`, and `ip6tables -t nat` at runtime, adds per-app IPv6 disable (`unreachable` policy routing), and falls back cleanly via L2 `filter REJECT` or L3 `ip -6 rule` DNS blocking on kernels without `ip6tables -t nat`.
- **Per-Channel DNS Egress & Leak Diagnostics**: verifies per-channel DNS egress and detects potential DNS leaks in Module Running Status and exported diagnostics.

### Improved

- **Dual Wi-Fi Management UI/UX Redesign**: unifies top cards into a Material 3 `surfaceContainerLow`/`surfaceContainerHigh` overview card, adds All / Saved / No-Conflict scan filters with M3 Expressive motion, sorts connected Primary Wi-Fi above Secondary Wi-Fi, adds a password visibility toggle, simplifies the scan button, and compacts expanded diagnostics.
- **Consolidated VPN Hook Status in Module Running Status**: removes redundant "Hook Ready" badges from VPN Management (keeping on-demand "Reboot Needed" indicators when not ready) and displays `Multi-VPN` / `VPN Hide` hook readiness in **Module Running Status → Details**.

### Fixed

- **Fixed Dual Wi-Fi Activation on Custom/AOSP ROMs (Issue #10)**: decouples hardware OEM branding from the running OS framework by probing `SlaveWifiService`, ROM properties, and installed Wi-Fi resources packages (`com.google.android.wifi.resources` / `com.android.wifi.resources`) at runtime so Xiaomi/Redmi/POCO/Samsung devices on AOSP/LineageOS fall back cleanly to `AOSP_OVERLAY` without invoking `SlaveWifiBridge` or MIUI settings; adds an actionable missing-service error with a one-tap **Switch Scheme** button and clears stale error banners once secondary Wi-Fi connects.

## v1.15.0 - 2026-12-07

**中文**

### 新增

- **副槽位 VPN 内网网段全局穿透（CIDR）**：为无默认路由的副槽位 VPN（如 Tailscale、WireGuard 等）按目标网段生成高优先级内核策略路由与本地 DNS 穿透规则，所有应用及热点共享设备均可同时使用主 VPN 出海与副 VPN 内网隧道；检测到全局默认路由（如 Exit Node）时自动暂停，支持自动避让本地局域网冲突网段、自定义额外/排除 CIDR（含 Tailscale `100.64.0.0/10` 快捷预设）、热点客户端 IPv4 CIDR 穿透开关，以及一键复制 Clash YAML / sing-box JSON 内网 DNS 分流配置片段；配置已纳入 v3 JSON 备份/恢复。
- **VPN 通道按包名持久化与按包名聚合流量统计**：将 VPN 分流规则、场景方案覆盖、故障转移与热点共享目标统一持久化为稳定包名标识（`vpn:<ownerPackage>`），在内核 `tun0`/`tun1`/`tun2` 编号动态漂移后无需重新分流（旧版 `tunX` 配置会自动静默迁移）；通道与分应用流量统计同样按 `vpn:<ownerPackage>` 跨重连聚合，避免跨 VPN 串统计。
- **全新「工具 → VPN 管理」控制台**：将「同用户多 VPN 共存」（含可折叠 CIDR 穿透列表）与「隐藏运行中的 VPN」从「设置 → 网络设置」迁入 **工具 → VPN 管理**，移除两项功能的「实验性」后缀并展示实时 Hook 状态徽章；支持从拓扑视图 VPN 操作栏与 VPN 通道详情页一键直达。

### 优化

- **网络拓扑全面重构与动效完善**：
  - 依据屏幕宽度自适应切换 **纵向 / 横向** 布局并支持右上角胶囊手动切换；新增多 VPN 主/副槽位徽章、CIDR 穿透青色虚线、故障转移告警线、物理健康点与 RTT，以及 VPN 隧道 IP / 实时速率 / 出口测速结果展示。
  - 纵向模式下同层多节点单行横向并列并在 3+ 节点时自动扩展画布，消除多代理/多出口时的连线遮挡与宽度挤压；跨层直连改为左右就近走廊 + `52dp` 层间空白带总线路由，选中路径中点标签绘制于前景浮层。
  - 补齐 M3 Expressive 动效：底部选中操作栏滑入展开与跨节点内容过渡、纵横向切换过渡、FAB 与双击画布的弹簧缩放/复位（手势零延迟打断）、节点卡片选中缩放与边框色过渡，以及连线线宽与中点胶囊弹出动画。

### 修复

- 加固 N 路并发多 VPN 的防回环互斥（在 `MultiVpnHook` 中同步排除副 VPN 分身空间所有者 UID，并在 UI 与内核同步层禁止将活跃 VPN 及其分身互相分流），新增 `vpn_cidr_watch` 实时监听 VPN 路由变更。

**English**

### Added

- **Secondary VPN Intranet CIDR Passthrough**: generates high-priority destination-prefix kernel rules and DNS passthrough for non-global secondary VPNs (e.g., Tailscale, WireGuard) so all apps and tethered hotspot clients can reach intranet CIDRs alongside the primary VPN; auto-pauses when a global default route (such as an Exit Node) is active, automatically avoids local LAN subnet conflicts, supports custom extra/exclude CIDR overrides (with a Tailscale `100.64.0.0/10` quick chip), optional hotspot tethered-client IPv4 CIDR forwarding, and one-tap Clash YAML / sing-box JSON intranet DNS snippet copy; included in v3 JSON backup/restore.
- **Persistent Package-Scoped VPN Identity & Aggregated Traffic Stats**: persists VPN routing targets, scenario overrides, failover backups, and hotspot share targets by `vpn:<ownerPackage>` so rules survive kernel `tunX` renumbering across reconnects (with automatic silent migration of legacy `tunX` targets), and aggregates VPN channel and per-app traffic statistics by owner package without cross-VPN bleed.
- **Dedicated Tools → VPN Management Console**: consolidates **Multi-VPN Coexistence** (with a collapsible CIDR passthrough list) and **Hide Active VPN** into **Tools → VPN Management**, removes the "Experimental" label from both features, displays live hook readiness badges, and adds direct shortcuts from the topology action bar and VPN channel details.

### Improved

- **Network Topology Redesign & Expressive Motion**:
  - Responsive **Vertical / Horizontal** layout with a manual orientation toggle, multi-VPN primary/secondary slot badges, cyan CIDR passthrough edges, failover indicators, physical health dot + RTT, and live VPN IP / throughput / egress test readouts.
  - Single-row horizontal layers in vertical mode with automatic canvas expansion for 3+ nodes, split left/right corridors + inter-layer bus routing for occlusion-free cross-layer edges, and a foreground overlay for midpoint edge pills.
  - Full M3 Expressive motion polish: animated bottom action bar entrance/exit and node crossfades, orientation crossfade, spring FAB zoom/reset and double-tap zoom/reset (with zero-latency gesture interruption), card selection micro-motion, and animated edge focus width and pill pop.

### Fixed

- Hardened N-concurrent multi-VPN loop exclusion (including clone-space owner UIDs in `MultiVpnHook` and mutual exclusion across active VPNs) and added `vpn_cidr_watch` for real-time VPN route-change monitoring.

## v1.14.0 - 2026-12-06

**中文**

### 新增

- 新增 **应用级隐藏运行中的 Android VPN（实验性，默认关闭）**：采用零进程注入的 `system_server` `ConnectivityService` Hook 方案（无需在 LSPosed 中勾选目标应用），在 **设置 → 网络设置** 中开启并按应用搜索勾选后，为指定应用遮蔽 `NetworkCapabilities`、`LinkProperties`、`NetworkCallback`、`NetworkInfo`、`getAllNetworks()` 与 `getProxyForNetwork()` 中的 VPN 特征及本地代理，同时保持真实流量路由不受影响；兼容同用户多 VPN 共存（主/副槽位 VPN 及物理直连均按各自实际通道精确过滤），并支持 v3 JSON 配置备份与状态信标 `vh`/`vpnhide` 检测（不隐藏 Java `NetworkInterface` 层的 `tun*` 网卡枚举）。
- **公网出口测试设置升级**：支持分别配置 **直连 / 物理通道** 与 **VPN 通道** 的独立出口测试节点（VPN 通道支持「自动推荐」「跟随直连」或单独指定预设/自定义节点），新增 **Cloudflare Trace**（`cp.cloudflare.com/cdn-cgi/trace`）与 **ipinfo.io** 预设，补充自定义 URL 严格校验与弹窗内一键 **「试测该节点」** 实测反馈；配置向后兼容并已纳入 v3 JSON 备份/恢复。
- **网络拓扑展示热点 VPN 共享链路**：开启热点整网 VPN 共享时，拓扑视图会准确连线呈现热点下行经由目标 VPN 再到物理出口的完整中继链路。

### 优化

- **统一热点上游选择器与一体化上游卡片**：将在线/已保存的 VPN 通道合并进统一的热点上游底部选择器（明确说明「系统默认」仅限物理网络、不含 VPN），合并热点管理页的物理上游与 VPN 共享为一体化卡片，并在上下文中就近展示防泄漏开关（Kill-Switch）与物理回退通道选择，同时修正热点关闭时的 VPN 状态提示文案。
- **交互与动效打磨**：出口测试节点选择器重构为 M3 Expressive 底部抽屉（支持直连 / VPN 分段切换）；优化全局尺寸展开/收起弹簧为无回弹曲线，并调整热点管理页各展开区块的间距与过渡，消除展开时的跳动；修正设置页出口测试按钮的文案标签。

**English**

### Added

- Added experimental **Per-App Active VPN Hiding** (opt-in, off by default under **Settings → Network Settings**): uses zero-injection `system_server` `ConnectivityService` hooks (no target-app LSPosed scope required) to mask VPN traits and local VPN HTTP proxies across `NetworkCapabilities`, `LinkProperties`, `NetworkCallback`, `NetworkInfo`, `getAllNetworks()`, and `getProxyForNetwork()` for selected apps while keeping real traffic routing untouched; works seamlessly with same-user multi-VPN coexistence (primary VPN, secondary VPN slots, and physical bypass) and integrates with v3 JSON backup/restore and the module status beacon (`vh`/`vpnhide`) (does not hide direct Java `NetworkInterface` `tun*` enumeration).
- Upgraded **Public Egress Test Settings**: added independent **Direct / Physical** and **VPN** test server configurations (with *Auto*, *Follow direct*, preset, or custom URL modes for VPN channels), added **Cloudflare Trace** (`cp.cloudflare.com/cdn-cgi/trace`) and **ipinfo.io** presets, added strict custom URL validation, and added an inline **Probe endpoint** check inside the picker sheet; backward-compatible and included in v3 JSON backup/restore.
- Added active **Hotspot VPN Share relay chain** rendering in the **Network Topology** view when hotspot-wide VPN sharing is enabled.

### Improved

- Merged VPN channels into the unified **Hotspot Upstream Picker** (clarifying that *System Default* targets physical links only), consolidated Hotspot Management's physical upstream and VPN share controls into a single unified **Hotspot Upstream Card** with contextual Kill-Switch and physical fallback controls, and fixed misleading VPN status copy while the hotspot is off.
- Redesigned the test server selector as an M3 Expressive bottom sheet with Direct/VPN segmented tabs, refined global expand/collapse spring motion (`DampingRatioNoBouncy`) and hotspot animated section spacing to remove layout pop, and fixed the Settings test-server button label.

## v1.13.2 - 2026-12-04

**中文**

### 新增

- 新增 **同用户多 VPN 共存（实验性，默认关闭）**：在 **设置 → 网络设置** 中开启并勾选副槽位 `VpnService` 应用（如 FlClash、ClashMeta、WireGuard 等）后，选中的应用将在独立副槽位（`VpnManagerService` / `Vpn`）运行而不抢占或踢掉主 VPN；副 VPN 初始不接管任何应用流量（仅处理 MultiRoute 显式分流给它的应用），主 VPN 会自动排除活跃副 VPN 的自身 UID（同时保留分身 / XSpace 范围），系统开启「始终开启 / 锁死 VPN」时副槽位会自动停用；配置已纳入 v3 JSON 备份/恢复，并在模块状态信标中上报 `mv`/`mvpn` 就绪状态。
- 支持 **多 VPN 通道应用名称标注**：在网络通道列表、分流选择器、详情弹窗与拓扑视图中按 `VPN · <应用名> (<接口>)` 区分多个并发 VPN 通道。

### 修复

- 修复主/副 Wi-Fi 接口识别依赖 `wlan0` / `wlan1` 硬编码的问题：改为优先依据系统 `ClientModeManager` 角色（`ROLE_CLIENT_PRIMARY` / `IsPrimary: 1`，并过滤 `ROLE_CLIENT_LOCAL_ONLY`）与当前默认 `wlan*` 链路动态判定，修复 Pixel 等多接口设备上主 Wi-Fi 位于 `wlan1` 时的识别异常与热点上游列表中多出幽灵 `主 Wi-Fi (wlan0)` 选项的问题。
- 修复 `dumpsys connectivity` 多 VPN 解析在并发 VPN 场景下的跨行误匹配问题，改用按 `NetworkAgentInfo` 单行解析并支持多 ID `UnderlyingNetworks` 与 `extra: VPN:<pkg>` 包名回退。

### 优化

- 统一 **热点上游选择器**：热点管理页复用网络通道页的底部 `HotspotUpstreamPicker`，并将已保存但当前离线的上游目标对齐为置灰选中态展示（同步为 `VpnUpstreamPicker` 补齐离线已保存上游显示）。
- 将热点通道详情页、热点上游弹窗及拓扑快捷栏中的 **「热点设置」** 按钮改为直接跳转至 MultiRoute 自身的 **「热点与共享管理」** 页面（返回时自动回到「网络通道」页）。

**English**

### Added

- Added experimental **Same-User Multi-VPN Coexistence** (opt-in, off by default under **Settings → Network Settings**): allowlisted `VpnService` apps (such as FlClash, ClashMeta, or WireGuard) run in dedicated secondary `VpnManagerService`/`Vpn` slots without revoking the primary VPN; secondary VPNs start with empty UID ranges (routing only apps explicitly assigned to them), the primary VPN automatically excludes active secondary VPN owner UIDs (preserving clone/XSpace ranges), and secondary slots automatically yield when Always-On / Lockdown VPN is active; included in v3 JSON backup/restore and the module readiness beacon (`mv`/`mvpn`).
- Added **app-labeled concurrent VPN channels** (`VPN · <App> (<iface>)`) across channel lists, pickers, detail sheets, and the network topology view.

### Fixed

- Fixed primary/secondary Wi-Fi interface detection relying on hardcoded `wlan0`/`wlan1` assumptions: now resolves interfaces from authoritative platform `ClientModeManager` roles (`ROLE_CLIENT_PRIMARY` / `IsPrimary: 1`, filtering `ROLE_CLIENT_LOCAL_ONLY`) and the active default `wlan*` link, fixing Pixel / multi-interface HAL devices where `wlan1` is primary and eliminating phantom `wlan0` hotspot upstream entries.
- Fixed `dumpsys connectivity` multi-VPN parsing across adjacent `NetworkAgentInfo` lines by switching to line-by-line parsing with multi-ID `UnderlyingNetworks` and `extra: VPN:<pkg>` fallback support.

### Improved

- Unified Hotspot Management's upstream picker to reuse the bottom-sheet `HotspotUpstreamPicker` with disabled-selected offline channel presentation (and added offline saved target display to `VpnUpstreamPicker`).
- Updated "Hotspot Settings" shortcuts in Hotspot Channel Details, the upstream picker, and the topology action bar to navigate directly to MultiRoute's in-app **Hotspot & Tethering Management** screen (returning to Channels on Back).

## v1.13.1 - 2026-12-04

**中文**

### 新增

- 热点 VPN 共享新增可选的 **「VPN 断开时阻断热点联网」防泄漏开关（Kill-Switch，默认关闭）**：开启后当目标 VPN 离线时通过 `MULTIROUTE_TETHER_KILL`（IPv4/IPv6 `FORWARD` 拒绝，同步绕过 eBPF 卸载）拦截热点直连流量，同时放行显式指定走物理通道的单设备；该配置已纳入 v3 JSON 备份与恢复。

### 修复

- 修复开启「开机自动开启副卡数据通道」重启后，副卡守护进程 `DualSimDaemon` 虽已启动但分流通道列表未能识别副卡网络的问题（#8）：新增订阅识别退避重试、离线自动重拉起（`rearm`）、`CARRIER_CONFIG_CHANGED` 离线补拉与控制通道原地重拉起，并在副卡网络尚未就绪时于卡片和网络工具列表准确显示「等待网络…」。
- 修复热点 VPN 共享下双栈客户端通过热点网关 IPv6 `53/853` 端口（`INPUT` 链）直连本机 `dnsmasq` 导致绕过 VPN DNS 的问题：新增 `MULTIROUTE_TETHER_DNS6`（IPv6 `INPUT` 快速拒绝 `53/853`），强制客户端立即回退 IPv4 DNS 并命中 `MULTIROUTE_TETHER_DNS` 转发至 VPN DNS（显式绕过 VPN 走物理通道的单设备按 MAC 放行）。
- 修复后台关闭/重连手机 VPN 时若无应用分流指向 VPN 可能未唤醒热点规则对账的问题：将热点 `vpnShareTarget` 与单设备分流目标同步写入 `CONFIGURED_ROUTE_INTERFACES`，并在 `HotspotBackgroundWatcher` 中补充 `TRANSPORT_VPN` 监听。

### 优化

- 精简与优化热点管理交互及文案：总流量改为不截断两列等宽展示，接口网关胶囊及设备详情页 IP/MAC 支持点击复制，单 VPN 场景改为一键开关，设备徽章与详情弹窗动态区分「共享 VPN」与「VPN 断开已阻断」，支持点击编辑离线设备策略并为「清空全部」增加二次确认，SoftAP 编辑弹窗补充 SSID（1–32 UTF-8 字节）/ 密码（8–63 位）/ 连接数 / 超时实时校验与密码显隐切换，二维码弹窗新增复制密码按钮。

**English**

### Added

- Added an optional **Hotspot VPN Kill-Switch** toggle (off by default): when enabled and the target VPN disconnects, installs `MULTIROUTE_TETHER_KILL` on IPv4/IPv6 `FORWARD` (with eBPF ingress offload bypassed) to block direct WAN leaks while preserving clients pinned to physical channels; persisted and included in v3 JSON backup/restore.

### Fixed

- Fixed secondary SIM boot auto-start sometimes leaving `DualSimDaemon` running without bringing up a usable cellular routing channel after reboot (#8): added bounded subscription refresh retries, offline request re-arming, `CARRIER_CONFIG_CHANGED` offline recovery, and control-socket `rearm`, and updated cellular status labels to show "Waiting for network…" until the interface is up.
- Fixed dual-stack hotspot clients bypassing VPN DNS via IPv6 queries to the hotspot gateway's local `dnsmasq` on `INPUT`: added `MULTIROUTE_TETHER_DNS6` to fast-reject IPv6 UDP/TCP `53`/`853` on tethered interfaces (with MAC `RETURN` for physical-bypass clients) so clients fall back to IPv4 DNS DNAT (`MULTIROUTE_TETHER_DNS`).
- Fixed background VPN disconnect/reconnect reconciliation when no app rule targets the VPN: included hotspot VPN and per-client targets in `CONFIGURED_ROUTE_INTERFACES` and added a `TRANSPORT_VPN` `NetworkCallback` to `HotspotBackgroundWatcher`.

### Improved

- Polished Hotspot Management UI/UX and wording: two-column non-truncating total traffic bar, tap-to-copy gateway IP and client IP/MAC chips, one-tap Switch for single-VPN sharing, accurate shared-VPN and kill-switch badges/labels, editable offline device policies with clear-all confirmation, real-time SoftAP SSID/passphrase/max-clients/timeout validation with passphrase visibility toggle, and a copy-password button in the QR dialog.

## v1.13.1-beta.1 - 2026-12-03

**中文**

### 修复

- 修复开启「开机自动开启副卡数据通道」重启后，副卡守护进程虽已启动但分流通道列表未能识别副卡网络的问题：`DualSimDaemon` 新增订阅识别失败退避重试、离线自动重拉起（`rearm`）、`CARRIER_CONFIG_CHANGED` 离线补拉及 `rearm` 控制命令（副卡已在线时保持零打扰）。
- `DualSimController.autoStartIfEnabled()` 在开机/解锁重试阶段会检测运行中的副卡守护进程是否实际拉起副卡网络，离线时自动触发原地重拉起并等待接口就绪后再触发 `BootCompletedReceiver` 路由规则重同步。
- 优化副卡数据通道卡片与网络工具列表状态显示：守护进程已运行但系统尚未拉起副卡网络接口时显示「等待网络…」，避免误显示为「已启用」。

**English**

### Fixed

- Fixed secondary SIM boot auto-start sometimes leaving `DualSimDaemon` running without bringing up a usable cellular routing channel after reboot: added bounded subscription refresh retries, offline request re-arming, `CARRIER_CONFIG_CHANGED` offline recovery, and a `rearm` control command (no-op when the secondary network is already online).
- Updated `DualSimController.autoStartIfEnabled()` to verify whether an already-running daemon has an active secondary cellular network during boot/unlock retries, re-arming offline daemons and waiting briefly for the interface before `BootCompletedReceiver` resyncs routing rules.
- Updated the secondary cellular card and network tools summary to show "Waiting for network…" instead of "Enabled" while the daemon is running without an active secondary cellular interface.

## v1.13.0 - 2026-12-02

**中文**

### 新增

- 新增**热点与共享管理**（`工具 → 热点与共享管理` 及网络通道页快捷入口）：
  - 支持在应用内启停 Wi-Fi 个人热点与 USB 网络共享、查看/复制热点密码、编辑 SoftAP 配置（SSID、加密方式、密码、频段、隐藏广播、最大连接数、自定义 1–1440 分钟无连接自动关闭超时及「保存后立即重启热点使其生效」），并支持纯本地生成标准 Wi-Fi 二维码扫码连接。
  - 自动发现 Wi-Fi 热点与 USB 共享（RNDIS/NCM）下的客户端，支持设置设备备注名、按 MAC 禁网（`MULTIROUTE_TETHER_BLOCK`）、按设备独立指定物理或 VPN 出口（`pref 14250/14300`、`MULTIROUTE_TETHER_FWD`/`NAT`）以及离线设备策略管理；启用策略时自动绕过对应下行接口的 eBPF 转发卸载以确保规则生效。
  - 新增整网与单设备**热点 VPN 共享**（`pref 14350`，自动 `MULTIROUTE_TETHER_DNS` DNS 转发与非 VPN IPv6 泄漏防护，单设备仍可指定物理通道绕过 VPN）、共享总流量与分设备上下行统计（`MULTIROUTE_TETHER_STATS`，支持清零）、**AP 客户端隔离**（`MULTIROUTE_TETHER_ISO` 转发隔离与桥接端口 `isolated`），并在内核支持 `iptables TTL` 目标时提供固定转发 TTL（64）选项。
  - 新增后台自动对账与联动恢复（`HotspotPolicyReconciler`、`HotspotBackgroundWatcher`、`BootRestoreWatchdog`、`BootCompletedReceiver` 与路由同步联动）；配置备份与恢复（v3 JSON）同步纳入热点设置与单设备策略（不导出热点密码）。

### 修复

- 为非 VPN 物理通道的应用分流规则补全 `ip -6 rule add unreachable uidrange <uid>-<uid> pref 14500` 防护，避免在 IPv4-only 或无 IPv6 默认路由的物理通道上泄漏回默认网络。
- 在局域网直连网段放行与子网采集阶段过滤 IPv6 链路本地前缀（`fe80::/10`），修复 `ModuleDiagnosticsCollector` 将 `unreachable` 规则行误解析为活跃路由表的问题，并在公网出口检测响应解析中补充纯 IPv6 字面量兜底提取。

**English**

### Added

- Added **Hotspot & Tethering Management** (`Tools → Hotspot & Tethering` and quick entry from Channels):
  - Toggle Wi-Fi hotspot and USB tethering in-app, view/copy SoftAP passphrase, edit SoftAP settings (SSID, security, password, band, hidden SSID, max clients, custom 1–1440 min idle auto-shutdown timeout, and optional immediate restart after saving), and generate local standard Wi-Fi QR codes.
  - Discover connected clients across Wi-Fi SoftAP and USB tethering (`RNDIS`/`NCM`), set device aliases, block clients by MAC (`MULTIROUTE_TETHER_BLOCK`), route individual clients to dedicated physical or VPN channels (`pref 14250/14300`, `MULTIROUTE_TETHER_FWD`/`NAT`), and manage saved offline policies; automatically bypasses downstream ingress eBPF offload when policies are active.
  - Added whole-hotspot and per-client **VPN sharing** (`pref 14350`, automatic `MULTIROUTE_TETHER_DNS` DNS DNAT and IPv6 leak guard, with per-client physical-channel bypass), total tethered and per-client RX/TX accounting (`MULTIROUTE_TETHER_STATS` with reset), **AP Client Isolation** (`MULTIROUTE_TETHER_ISO` forwarding isolation and bridge port `isolated` sysfs), and a kernel-capability-gated fixed forwarded TTL (`64`) toggle.
  - Added background policy reconciliation and wakeup recovery (`HotspotPolicyReconciler`, `HotspotBackgroundWatcher`, `BootRestoreWatchdog`, `BootCompletedReceiver`, and `RouteSyncCoordinator`), and included hotspot settings and per-client policies in v3 JSON backup/restore (excluding SoftAP passphrase).

### Fixed

- Added `ip -6 rule add unreachable uidrange <uid>-<uid> pref 14500` guards for non-VPN physical channel assignments to prevent IPv6 traffic from leaking back to the default network when the assigned interface lacks IPv6 default routing.
- Filtered IPv6 link-local prefixes (`fe80::/10`) from LAN bypass and connected-subnet collection, fixed `ModuleDiagnosticsCollector` treating `unreachable` rules as active routing tables, and added IPv6 literal fallback parsing for public egress checks.

## v1.12.1 - 2026-12-02

**中文**

### 修复

- 修复部分系统及 Connectivity Mainline 设备上 `VpnUidRoutingHook` 未能命中 `Vpn` 类的问题，并在 `VpnService` 构建 UID 范围时在线排除已显式指定到物理通道的应用；同步在模块信标与诊断信息中上报 `VpnUid` Hook 就绪状态，未就绪时在通道选择界面提示手动排除。
- 将通道 DNS 标记策略路由优先级从 `14450` 提升至 `12800`（高于系统 `EXPLICIT_NETWORK` 的 `13000`），清理旧版 `14450` 规则并将 `MULTIROUTE_DNS_MARK` 固定置顶至 `mangle OUTPUT` 首位，避免开启 VPN 时非 VPN 通道应用的 DNS 查询仍落入 VPN。
- 新增 Qualcomm / HyperOS `qcom_SLA` 旁路防护链 `MULTIROUTE_SLA_GUARD`：当存在活跃 VPN 且内核 `mangle OUTPUT` 存在 `qcom_SLM_wapper` 时（包括默认分流模式），自动在 `qcom_SLM_wapper` 之前放行 `-o <vpnIface>` 出站流量，并在 VPN 与链路拓扑变化时自动同步，避免双卡/多网加速将 VPN 流量劫持回物理蜂窝网；同步在诊断日志中输出防护状态。
- 优化后台场景链路监听：仅将真正依赖链路变化的启用方案与动态目标计入后台唤醒标记，并过滤 `onCapabilitiesChanged` / `onLinkPropertiesChanged` 中的信号强度、带宽估算与路由通告刷新抖动，减少不必要的后台唤醒。

### 变更

- 检测到活跃 VPN 附带系统本地 HTTP 代理（`LinkProperties.httpProxy`）时，在通道选择与通道详情中提示热切换后若仍走 VPN 可强行停止应用重开，并在 README FAQ 中补充 VPN 访问控制、分流排除与本地代理热切换说明。

**English**

### Fixed

- Fixed `VpnUidRoutingHook` class resolution on affected ROMs and Connectivity Mainline devices and excluded apps explicitly assigned to physical channels inline when `VpnService` builds UID ranges; added `VpnUid` hook readiness to module beacons/diagnostics with a manual-exclusion hint in channel pickers when inactive.
- Raised channel DNS mark policy routing priority from `14450` to `12800` (above Android's `EXPLICIT_NETWORK` at `13000`), cleaned up legacy `14450` rules, and pinned `MULTIROUTE_DNS_MARK` at position 1 in `mangle OUTPUT` so DNS queries for non-VPN apps no longer fall into an active VPN.
- Added the `MULTIROUTE_SLA_GUARD` bypass chain in `mangle OUTPUT` ahead of Qualcomm / HyperOS `qcom_SLM_wapper` when an active VPN is present (including default routing mode), keeping `-o <vpnIface>` egress out of `qcom_SLA` across VPN and link-topology changes and reporting guard status in diagnostic logs.
- Scoped background scenario link-change wakeups to enabled link/VPN-reactive plans and dynamic targets, and deduplicated RSSI, bandwidth-estimate, and link-property churn in `BootRestoreWatchdog`.

### Changed

- Added an in-app hint in channel selection and channel details when an active VPN exposes a system HTTP proxy (`LinkProperties.httpProxy`), and documented VPN access-control / bypass behavior and proxy hot-switching in the README FAQ.

## v1.12.0 - 2026-11-29

**中文**

### 新增

- 新增按应用分流核验与本地流量统计：
  - 在内核 `iptables` / `ip6tables` `mangle POSTROUTING` 新增 `MULTIROUTE_STATS` 链，按「分流 UID × 出站物理接口」记录 IPv4/IPv6 出站字节与包数；应用分流抽屉会显示当前核验状态（已核验 / 混合出口 / 路由异常 / 暂无流量）并支持清零计数器。
  - 在「网络通道」顶部切换到「统计」（或从「工具 → 流量统计与分流核验」进入），可按今日 / 近 7 天 / 近 30 天 / 全部查看各物理通道流量统计、近 7 天按日下载/上传柱状图，以及已分流应用的核验状态与统计记录。
  - 统计数据仅保存在应用私有目录 `noBackupFilesDir/traffic_history.json`（保留近 30 天），支持通过可选的 30 分钟本地 `JobScheduler` 后台快照任务与界面采样在接口重置或重启后累计数据，也可随时清空记录。
- 新增通道备用故障转移链与通道 RTT 延迟检测：
  - 在非热点通道的详情页中可按顺序指定备用通道（含环路校验，并纳入配置备份导出/导入）；当原通道不可用时按备用顺序切换并在「网络通道」顶部提示当前故障转移状态。
  - 新增基于 TCP 建连的双次采样最小 RTT 延迟检测（支持手动触发，并在设置中提供默认关闭的「通道页自动探测延迟」开关，开启后仅在停留在「网络通道」前台页面时运行）。
- 新增 2 个系统快捷设置磁贴（Quick Settings Tiles）：
  - 开关全局分流暂停状态并显示当前分流摘要。
  - 开关无线调试（按当前模式切换原生 TLS 或自定义 TCP）。
- 新增「开机自动启用副卡数据通道」开关（默认关闭，位于副卡管理面板并纳入配置备份），用于部分双卡设备开机后自动拉起副卡并发数据链路。
- 新增副 Wi-Fi 常见连接失败原因识别与连续失败保护：
  - 通过有界 `logcat` 日志分析区分 DHCP 获取 IP 超时、密码错误、热点连接数已满（`status=17`）、AP 拒绝连接（同频段限制或 MAC 限制）、未找到网络及对端断开等情况，在「正在获取 IP 地址 (DHCP)」阶段提供状态提示，并在错误卡片上提供「重试连接」与关闭按钮。
  - 当自动重连遇到不可重试错误或连续 3 次临时失败后，停止后台自动重连并发送状态通知。

### 变更

- 将「网络通道」顶部视图切换扩展为「列表 | 拓扑 | 统计」，并在「工具」页新增「流量统计与分流核验」入口。
- 改进公网出口检测执行方式：为单通道请求设置超时上限与受限超时的异步 DNS 解析，并按通道完成顺序逐条返回结果，避免离线或无网络通道阻塞其余通道的测试显示。
- 将构建工具链升级至 Android Gradle Plugin `9.4.1` 与 Gradle `9.6.0`。

### 修复

- 修复副 Wi-Fi 仅完成 L2 关联、尚未分配到 IP 地址时即被判定为已连接的问题，避免路由器或电脑热点 DHCP 异常时反复进入连接与重连循环。

**English**

### Added

- **Per-app split traffic verification and local traffic stats**:
  - Added an IPv4/IPv6 `mangle POSTROUTING` accounting chain (`MULTIROUTE_STATS`) keyed by `(routed UID, output interface)`. The per-app channel sheet now shows live verification status (`Verified` / `Mixed` / `Mismatch` / `No traffic`) and counter reset.
  - Added a **Stats** view under **Channels** (`List | Topology | Stats`) and **Tools → Traffic stats & split verification**, showing Today / 7d / 30d / All channel usage, a 7-day stacked download/upload bar chart, and per-app verification/history rows.
  - Usage history is stored locally in `noBackupFilesDir/traffic_history.json` (30-day retention) across interface resets and reboots via UI sampling and an optional 30-minute local `JobScheduler` snapshot job (no network requests), with manual history clear support.
- **Per-channel backup failover chains and TCP RTT checks**:
  - Added ordered backup channel assignment (with cycle checks and backup/restore support) for non-hotspot channels in Channel Details; active failovers are shown in the Channels tab.
  - Added TCP connection-based min-RTT checks (two-handshake sampling, manual trigger, and a default-OFF setting to auto-probe only while the Channels tab is visible in the foreground).
- **Two Quick Settings Tiles**:
  - Toggle global routing pause and view summary state.
  - Toggle Wireless ADB (Native TLS or Legacy TCP according to the selected mode).
- **Optional secondary SIM boot auto-start** (default OFF in the secondary SIM panel, included in backup/restore) for dual-SIM devices that do not bring up secondary mobile data automatically after boot.
- **Dual Wi-Fi failure classification and consecutive-failure stop**:
  - Added bounded `logcat` analysis to report DHCP IP timeout, wrong password, AP full (`status=17`), AP rejection (same-band conflict or MAC filtering), network not found, and peer disconnect, along with an `Obtaining IP address (DHCP)...` progress state and Retry/Dismiss actions on the error card.
  - Background auto-reconnect now stops after 3 consecutive transient failures (or immediately on non-retryable errors) and posts a notification.

### Changed

- Extended the Channels view switcher to **List | Topology | Stats** and added a **Traffic stats & split verification** entry under **Tools**.
- Improved multi-channel egress check execution with per-channel timeouts, bounded asynchronous DNS lookups, and per-channel incremental result updates so unreachable links do not block other channels.
- Upgraded build tooling to Android Gradle Plugin `9.4.1` and Gradle `9.6.0`.

### Fixed

- Fixed secondary Wi-Fi being marked connected as soon as L2 association completed before an IP address was assigned, which caused repeated reconnect loops when router or hotspot DHCP failed.

## v1.11.0 - 2026-11-27

**中文**

### 新增

- 场景方案新增可选「VPN 状态条件」（不限 / VPN 开启时 / VPN 关闭时）与「暂停全部基础分流规则」选项，支持与「仅蜂窝」「Wi-Fi 名称」「始终」等主条件组合使用；无论应用在前台或后台，开关 VPN 与网络变化时均会自动切换并同步规则，同时支持配置备份校验。
- 场景方案新增「停用场景」模式、全局「暂停全部分流」开关（位于「应用分流」右上角菜单与「设置 → 分流行为」，暂停时顶部横幅一键恢复）、拖拽手柄排序、单方案独立开关、删除二次确认、Wi-Fi 名称手动输入/已保存网络点选，以及完全独立于基础分流的全屏方案应用编辑器（保留离线通道、未安装应用与已保存 Wi-Fi 目标）。
- 双卡/eSIM 热点共享出口改用稳定的订阅 ID（`sub:<subId>`）绑定以防蜂窝接口名漂移，扩展蜂窝基带接口前缀识别（`seth`、`pdp`、`wwan`、`v4-rmnet`），并支持 Pixel 等 Google Connectivity Mainline APEX（`TetheringGoogle`）设备的热点上行 Hook。
- 应用分流列表新增下拉刷新，随时重新扫描已安装/分身应用并按最新规则重排。

### 变更

- 优化顶部栏场景方案按钮：去除冗余的「方案：」前缀，无命中方案时显示「基础分流」，全局暂停时直接高亮显示「已暂停分流」，同时命中多个方案时优先显示最高优先级方案并在右侧附带不截断的 `+N` 角标。
- 优化场景卡片为单行操作底栏与胶囊状态标签，打开「条件」「保存方案」或「编辑应用」时保持底层抽屉开启并配备平滑进退动画。

### 修复

- 修复 Pixel 等 Google Connectivity Mainline APEX（`TetheringGoogle`）设备上热点上行 Hook 无法加载的问题（支持 `android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor` 及 `TetheringService.makeTethering()` 兜底解析）。
- 修复「DNS 跟随通道」开启时 `MULTIROUTE_DNS` 误劫持活跃 VPN 宿主自身上游 DNS 及 `OUTPUT DNAT` 重路由丢失按 UID 出口的问题（跳过 VPN 宿主并配合 `mangle OUTPUT` fwmark、`pref 14450` 规则与 `POSTROUTING MASQUERADE` 保序）。
- 修复断开或关闭 WLAN 后 `NetworkUtils` 读取 `dumpsys wifi` 历史残留 SSID 的问题，并重构个人热点检测与排除逻辑（基于 nl80211 `type AP`、`dumpsys wifi`/`tethering` 与 `NET_CAPABILITY_LOCAL_NETWORK`），同时修复列表模式下活跃热点卡片偶发不显示的问题。
- 修复基础分流在应用卸载或重装更换 UID 后 `uid_<n>` 残留与孤儿 UID 问题（按持久化包名规则实时对账重建，分身扫描失败时安全保留分身 UID），并增强 eSIM 订阅跨用户发现与非地面卫星 eSIM 过滤。
- 修复带 VPN 状态条件的场景在前后台开关 VPN 时不会自动切换或后台标记文件权限受限的问题。

**English**

### Added

- Added an optional **VPN state condition** (`Any` / `When VPN is on` / `When VPN is off`) and a **Pause all base routing rules** option to scenario plans, combining with primary triggers (`Cellular only`, `Wi-Fi SSID`, `Always`, etc.), automatically re-evaluating and syncing rules on both foreground and background VPN/link changes, and including backup validation.
- Added a **Plans off** mode, a global **Pause all routing** toggle (in the App Rules overflow menu and **Settings → Routing behavior**, with a 1-tap Resume banner), drag-handle priority reordering, per-plan enable switches, delete confirmation, manual/saved Wi-Fi SSID selection, and a decoupled full-screen Scenario App Overrides editor (preserving offline channels, uninstalled apps, and saved Wi-Fi targets).
- Pinned dual-SIM/eSIM hotspot upstream selection by stable subscription ID (`sub:<subId>`) to avoid cellular interface drift, expanded modem interface prefix detection (`seth`, `pdp`, `wwan`, `v4-rmnet`), and added support for Google Connectivity Mainline APEX (`TetheringGoogle`) hotspot hooks on Pixel devices.
- Added pull-to-refresh to the App List to rescan installed/cloned apps and re-sort by current rules.

### Changed

- Streamlined the top-bar scenario button by dropping the redundant `Plan: ` prefix, showing `Base rules` when no plan is active, highlighting `Routing paused` when globally paused, and displaying the highest-priority active plan with a non-truncating `+N` badge when multiple plans match.
- Streamlined scenario plan cards with a single-row action bar and status pill badges, and kept the Scenario Plans sheet open with smooth slide+fade transitions when opening Details, Save, or Edit Apps.

### Fixed

- Fixed hotspot upstream hook loading on Pixel and other devices using Google Connectivity Mainline APEX (`TetheringGoogle`) by supporting `android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor` and adding a `TetheringService.makeTethering()` fallback resolver for future jarjar prefixes.
- Fixed `MULTIROUTE_DNS` hijacking active VPN clients' own upstream DNS queries and losing per-UID routing after `OUTPUT DNAT` rerouting (now excludes active VPN owner UIDs and preserves egress via `mangle OUTPUT` fwmark, `pref 14450` policy rules, and `POSTROUTING MASQUERADE`).
- Fixed `NetworkUtils` falling back to stale `dumpsys wifi` SSIDs after Wi-Fi disconnect/disable, refactored personal hotspot detection and exclusion to rely on nl80211 `type AP`, `dumpsys wifi`/`tethering`, and `NET_CAPABILITY_LOCAL_NETWORK`, and fixed active Hotspot cards occasionally missing in Channels List mode.
- Fixed stale and orphan `uid_<n>` kernel rules after uninstalls or UID-changing reinstalls by reconciling against durable package rules (safely preserving clone UIDs when secondary-user enumeration fails), hardened cross-user eSIM discovery, and filtered non-terrestrial satellite eSIMs.
- Fixed scenario plans with a VPN state condition not auto-switching on foreground/background VPN toggles or hitting restrictive marker permissions.

## v1.11.0-beta.4 - 2026-11-27

**中文**

### 变更

- 优化顶部栏场景方案按钮：去除冗余的「方案：」前缀，无命中方案时显示「基础分流」，全局暂停分流时直接高亮显示「已暂停分流」；同时命中多个方案时优先显示最高优先级方案并在右侧附带不截断的 `+N` 角标。

### 修复

- 修复 Pixel 等使用 Google Connectivity Mainline APEX（`TetheringGoogle`）的设备上热点上行 Hook 无法加载的问题：支持 `android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor` 类名，并通过 `TetheringService.makeTethering()` 增加后续 jarjar 前缀兜底解析。
- 修复配置「VPN 状态条件」的场景方案在开关 VPN 时不会自动切换与同步规则的问题：补全前台 VPN 连接监听触发的场景刷新与内核规则同步，加固 `system_server` 后台 VPN 监听的 `onAvailable` / `onLost` 唤醒及场景标记文件权限（`0644`）。

**English**

### Changed

- Streamlined the top-bar scenario button by dropping the redundant `Plan: ` prefix, showing `Base rules` when no plan is active, highlighting `Routing paused` when globally paused, and displaying the highest-priority active plan with a non-truncating `+N` badge when multiple plans match.

### Fixed

- Fixed hotspot upstream hook loading on Pixel and other devices using Google Connectivity Mainline APEX (`TetheringGoogle`) by supporting `android.net.connectivity.com.android.networkstack.tethering.UpstreamNetworkMonitor` and adding a `TetheringService.makeTethering()` fallback resolver for future jarjar prefixes.
- Fixed scenario plans with a VPN state condition not auto-switching or syncing rules when toggling VPN: wired foreground VPN availability/loss callbacks to refresh scenarios and resync kernel rules, and hardened `system_server` background VPN `onAvailable`/`onLost` wakeups and scenario marker permissions (`0644`).

## v1.11.0-beta.3 - 2026-11-27

**中文**

### 新增

- 场景方案新增「VPN 状态条件」（不限 / VPN 开启时 / VPN 关闭时），可与「仅蜂窝」「Wi-Fi 名称」「始终」等主条件组合使用（例如「仅蜂窝 + VPN 开启时 + 暂停全部分流」），并支持后台 VPN 上下线自动唤醒同步及配置备份校验。
- 场景方案列表新增左侧手柄拖拽排序、单方案独立启停开关、删除二次确认以及 Wi-Fi 名称手动输入/系统已保存网络点选。
- 重构「编辑应用」为完全独立于基础分流的全屏方案应用编辑器，复用分组列表、长按多选与悬浮批量工具栏及通道选择抽屉，完整保留离线通道与未安装应用，支持单/批量移出方案以及选择离线/已保存 Wi-Fi 作为目标通道。
- 双卡/eSIM 热点共享出口改用稳定的订阅 ID（`sub:<subId>`）绑定以防蜂窝接口名漂移，并扩展蜂窝基带接口前缀识别（`seth`、`pdp`、`wwan`、`v4-rmnet`）。

### 变更

- 优化场景卡片内部布局为单行操作底栏与胶囊状态标签，进入「条件」「保存方案」或「编辑应用」时保持底层抽屉开启并配备平滑进退动画，避免闪烁与重弹。

### 修复

- 修复基础分流在应用卸载或重装更换 UID 后 `uid_<n>` 残留与孤儿 UID 问题：同步与扫描应用时按持久化包名规则实时对账重建 UID 映射，保留包名配置以便重装恢复并在分身扫描失败时安全保留分身 UID。

**English**

### Added

- Added an optional VPN state constraint (`Any` / `When VPN is on` / `When VPN is off`) to scenario plans so it can combine with primary triggers (such as `Cellular only + When VPN is on + Pause all routing`), along with background VPN transition wakeup and backup validation.
- Added drag-handle priority reordering, per-plan enable switches, delete confirmation, and manual/saved Wi-Fi SSID selection to Scenario Plans.
- Replaced main-list edit hijacking with a decoupled full-screen Scenario App Overrides editor reusing segmented app rows, multi-select floating toolbar, and the channel picker sheet while preserving offline channels, uninstalled apps, and saved Wi-Fi targets.
- Pinned dual-SIM/eSIM hotspot upstream selection by stable subscription ID (`sub:<subId>`) to avoid cellular interface drift and expanded modem interface prefix detection (`seth`, `pdp`, `wwan`, `v4-rmnet`).

### Changed

- Streamlined scenario plan cards with a single-row action bar and status pill badges, and kept the Scenario Plans sheet open with smooth slide+fade transitions when opening Details, Save, or Edit Apps.

### Fixed

- Reconciled base `uid_<n>` kernel rules against durable package rules during rule sync and app scans, pruning uninstalled and orphan UIDs and refreshing changed UIDs on reinstall while preserving clone UIDs when secondary-user enumeration fails.

## v1.11.0-beta.2 - 2026-11-26

**中文**

### 修复

- 修复断开或关闭 WLAN 后 `NetworkUtils` 回退读取 `dumpsys wifi` 历史残留 SSID 的问题，并为场景自动评估增加活跃 Wi-Fi 链路数守卫（`wifiLinkCount > 0`），解决「连接指定 Wi-Fi 自动暂停分流」在断开 Wi-Fi 后无法自动恢复，以及双 Wi-Fi 管理/热点上游选择器残留旧 WLAN 的问题。
- 重构个人热点检测与排除逻辑：改用 nl80211 `type AP`、`dumpsys wifi` SoftAP 字段、`dumpsys tethering` 平台声明的 `tetherableWifiRegexs` 与 `NET_CAPABILITY_LOCAL_NETWORK` 共同判定，移除对端口名前缀的硬编码猜想以兼容各机型与双频并发热点桥接口。

**English**

### Fixed

- Fixed `NetworkUtils` falling back to stale `dumpsys wifi` SSIDs after Wi-Fi disconnect/disable and guarded scenario root SSID lookup on `wifiLinkCount > 0`, fixing both lingering WLAN display in Dual Wi-Fi Manager / Hotspot Upstream Picker and SSID-triggered pause scenarios failing to auto-resume on Wi-Fi disconnect.
- Refactored personal hotspot detection and exclusion to rely on nl80211 `type AP`, `dumpsys wifi` SoftAP fields, `dumpsys tethering` platform `tetherableWifiRegexs`, and `NET_CAPABILITY_LOCAL_NETWORK` instead of hardcoded interface-name prefixes, improving compatibility across devices and dual-band SoftAP bridges.

## v1.11.0-beta.1 - 2026-11-26

**中文**

### 新增

- 场景方案新增「暂停全部基础分流规则」选项，支持在连上指定 Wi-Fi 时自动暂停所有基础分流（不覆盖或丢失现有配置）。
- 场景模式新增「停用场景」选项（与自动/手动并列），并将全局「暂停全部分流」开关整合到「应用分流」右上角菜单与「设置 → 分流行为」，暂停时支持顶部横幅一键恢复。
- 应用分流列表新增下拉刷新，可随时重新扫描已安装/分身应用并按最新规则重排。

### 修复

- 增强 eSIM 订阅发现兼容性：支持跨用户订阅清单、完整活跃订阅列表与卡槽索引补充查询，自动过滤非地面卫星 eSIM，并在蜂窝控制卡片展开区展示清单读取错误。
- 修复列表模式下已开启的热点网络通道卡片偶发不显示的问题。
- 修复「DNS 跟随通道」开启时 `MULTIROUTE_DNS` 误劫持活跃 VPN 宿主自身上游 DNS，以及 `OUTPUT DNAT` 二次重路由丢失 UID 导致走偏到默认网口的问题（跳过 VPN 宿主并用 `mangle OUTPUT` fwmark 与 `POSTROUTING MASQUERADE` 保序）。

**English**

### Added

- Added a "Pause all base routing rules" option to scenario plans so all base rules can be suspended automatically when matching conditions (such as a specific Wi-Fi SSID) are active without losing saved rules.
- Added a "Plans off" mode alongside Automatic and Manual in the Scenario sheet, moved the global "Pause all routing" toggle to the App Rules overflow menu and Settings → Routing behavior (with a 1-tap Resume banner), and added pull-to-refresh to the App List to rescan and re-sort apps.

### Fixed

- Hardened eSIM discovery across user profiles (`createForAllUserProfiles`), complete active subscription lists, and per-slot fallback queries, filtered out non-terrestrial satellite eSIMs, and surfaced inventory read errors in the expanded Cellular Control card.
- Fixed an issue where an active Hotspot channel could be missing in Channels List mode.
- Fixed `MULTIROUTE_DNS` hijacking active VPN clients' own upstream DNS queries and losing per-UID routing after `OUTPUT DNAT` rerouting (now excludes active VPN owner UIDs and preserves egress via `mangle OUTPUT` fwmark, `pref 14450` policy rules, and `POSTROUTING MASQUERADE`).

## v1.10.0 - 2026-11-24

**中文**

### 新增

- 网络通道新增可交互拓扑视图，支持列表/拓扑平滑切换、连续缩放平移、链路聚焦、生效场景方案展示与实时流量高亮。
- 支持在网络通道直接更改 VPN 与个人热点上游（动态覆盖所有在线物理通道及未激活预设），将 Tethering Hook 状态移入模块运行状态诊断，并移除工具页与双 Wi-Fi 页重复入口。
- 新增透明代理上游（实验性）与代理网关导出能力：支持 Clash 兼容上游切换，为 sing-box、Mihomo 及兼容 Android VPN 客户端配置、预览与导出逐应用出口规则（支持出站校验、绑定参考片段与可用性提示）。
- 双 Wi-Fi 助手新增双 5G (HBS) 并发能力检测，对不支持机型上的同 5G 频段候选给出冲突提示。

### 变更

- 列表与拓扑视图共用顶栏出口汇总检测，新增 ip.sb 预设并在国内预设下为 VPN 通道自动切换海外节点。
- 简化通道卡片外部快捷控制，并在 VPN 通道详情中对照显示已配置与系统报告上游，标识 VPN 创建应用与回环限制。
- 更新应用图标、统一功能图标，并采用 Android 三格 Wi-Fi 信号指示。

### 修复

- 修复开启 VPN 时，显式指定物理通道的应用仍被 VPN 劫持 DNS/Fake-IP 导致断网的问题：LSPosed 模块自动将其从非锁定 VPN 接管 UID 范围中排除，并在模块未激活或系统开启 VPN 锁定时给出界面提示。
- 修复开机解锁后较晚连上信任 Wi-Fi 时无线调试未自动恢复的问题。
- 修复应用分身查询失败被误判为空列表而清除缓存的问题。
- 修复蜂窝清单读取超时时误撤除在线 SIM 分流规则的问题。
- 修复副 Wi-Fi 关联被拒或握手失败时未能及时捕获日志的问题。

**English**

### Added

- Added an interactive topology view in Network Channels with smooth list/topology switching, continuous zoom/pan, click-to-focus path tracing, active scenario display, and live traffic highlights.
- Added direct VPN and Hotspot upstream switching in Network Channels (dynamically covering all active physical channels and inactive presets), moved Tethering hook status into Module Diagnostics, and removed redundant Tools and Dual Wi-Fi panels.
- Added Transparent proxy upstream (Experimental) and proxy gateway export: Clash-compatible upstream switching plus per-app egress rule setup, preview, and export for sing-box, Mihomo, and compatible Android VPN clients (with outbound validation, binding reference snippets, and availability notices).
- Added dual-5G (HBS) concurrency detection in Dual Wi-Fi Manager to flag 5 GHz + 5 GHz band conflicts on unsupported devices.

### Changed

- Shared the top-bar egress check sheet across list and topology views, adding the ip.sb preset and automatic overseas endpoints for VPN channels when a domestic preset is active.
- Streamlined channel card quick controls, added configured vs. system-reported upstream comparison in VPN channel details, and highlighted VPN client apps and loop prevention.
- Updated the app icon, standardized in-app icons, and adopted Android's three-segment Wi-Fi indicator.

### Fixed

- Fixed apps explicitly routed to a physical channel failing to connect while a VPN is active due to VPN DNS/Fake-IP interception: the LSPosed module now automatically excludes them from non-lockdown VPN UID ranges, with UI hints when the module is inactive or VPN lockdown is enabled.
- Restored wireless debugging when a trusted Wi-Fi connects after post-boot unlock.
- Fixed failed clone-app queries clearing cached clone entries.
- Preserved active SIM routing when cellular inventory reads time out.
- Fixed secondary Wi-Fi association rejections and handshake failures not being captured promptly from logcat.

## v1.9.0 - 2026-11-19

**中文**

### 变更

- 界面升级至 Material 3 Expressive 风格，统一圆角、字体排版、弹性过渡动效与批量选择悬浮工具栏，并增强已分流应用的列表辨识度。
- 主界面支持左右滑动切换标签页，并与底部/侧边导航实时联动（在批量选择或窄屏工具子页内自动锁定）。
- 在**设置 → 外观与语言**中新增可切换的**预测式返回动画（Android 13+）**开关并支持配置备份导入导出，窄屏工具子页侧滑返回时可实时预览底层界面。
- 优化平板、大屏与横屏布局：应用分流支持按宽度自适应多列网格，网络通道与工具/设置支持比例化左右双栏（通道双栏左侧精简为行内速率、右侧常驻完整流量图与详情），并收窄小屏及矮横屏下的顶栏与通道底部测速栏。

**English**

### Changed

- Updated the UI to Material 3 Expressive with unified shapes, typography, spring motion, a floating batch-selection toolbar, and stronger visual distinction for routed apps.
- Added horizontal swipe switching between main tabs synced with navigation controls (automatically locked during batch selection and narrow-screen tool subpages).
- Added a toggleable **Predictive back gesture (Android 13+)** option under **Settings → Appearance & Language** (with configuration backup/restore support) and live underlying-screen preview when swiping back from narrow tool subpages.
- Improved tablet, large-screen, and landscape layouts with adaptive multi-column app grids, proportional dual-pane channel and tool/settings views (inline rate summaries on the left, full traffic charts and details on the right), and more compact top and channel-test bars on small or short screens.

## v1.8.2 - 2026-11-17

**中文**

### 变更

- 无线调试自动化支持独立开关**开机解锁恢复**、**连接指定 Wi-Fi 自动开启/切换**及**接管系统原生自启**，并支持配置多个信任 Wi-Fi（SSID 列表）。
- 无线调试触发改由 `system_server` 内 `BootRestoreWatchdog`（解锁事件与 Wi-Fi 网络回调）直接唤醒执行，移除 `02-multiroute-adb.sh` 与 `JobScheduler`，策略、状态快照与滚动日志统一保存在应用私有 `noBackupFilesDir`。
- 精简无线调试提示文案并去掉重复提示框与说明弹窗，连接状态改为按活跃连接数与去重对端 IP 展示。
- 收紧 `/data/adb/multiroute/`（`0700`）与 `last_boot_sync.log`（`0600`）权限，并在 `00-multiroute-restore.sh` 补充包卸载后的开机自清理逻辑。

### 修复

- 加固跨用户/应用分身包查询（完成哨兵与失败重试）及 VPN UID 范围排除策略，避免分身或次级用户规则同步异常。
- 解决 HyperOS 重启后无线调试恢复不触发问题，并在系统受信任 Wi-Fi（如 Android 17 自动启用 TLS）下明确区分触发来源与接管覆盖结果。
- 修复双 Wi-Fi 下按 `Network` 独立跟踪 SSID 跃迁时被重复配置同步触发反复唤醒的问题，并在开机脚本等待循环前后补全包卸载自清理检查。

**English**

### Changed

- Split wireless debugging automation into **post-boot/unlock recovery**, **trusted Wi-Fi auto-enable/switch** (multi-SSID list), and **system auto-start takeover**, replacing `02-multiroute-adb.sh` and `JobScheduler` with event-driven `BootRestoreWatchdog` triggers (`ACTION_USER_UNLOCKED` and Wi-Fi callbacks) and app-private `noBackupFilesDir` storage for status and rolling logs.
- Trimmed wireless ADB helper notices, removed the duplicate banner and info dialog, and updated connected-client status to show active connection counts alongside deduplicated peer IPs.
- Tightened `/data/adb/multiroute/` (`0700`) and `last_boot_sync.log` (`0600`) permissions and added post-boot package-uninstall self-cleanup to `00-multiroute-restore.sh`.

### Fixed

- Hardened secondary-user/clone listing with a completion sentinel and retry, along with VPN UID range policy checks.
- Fixed wireless ADB recovery being skipped on HyperOS reboots and clarified activation source vs. system trusted-network overrides on Android 17.
- Tracked Wi-Fi SSID transitions per `Network` without resetting on unchanged config syncs to eliminate dual-Wi-Fi RSSI wakeup loops, and rechecked package-uninstall cleanup across the boot script wait loop.

## v1.8.1 - 2026-11-14

**中文**

### 变更

- 场景方案显示应用数量、目标通道和匹配状态，自动与手动切换时说明影响。
- 优化矮横屏的导航布局，调整应用图标内图案的比例。
- 无线调试明确标注开机恢复网络，关闭开机恢复时隐藏该网络名称。

### 修复

- 改进应用分身的识别和独立分流，支持识别没有默认路由的分段路由 VPN。在兼容的系统上，显式指向 VPN 的分身可纳入系统 VPN。
- VPN 断开或重连后，在后台更新普通应用和场景方案的分流规则。

本版本已在 PixelOS 和 HyperOS 3/4 上验证，ColorOS 16 兼容性待确认。

**English**

### Changed

- Scenario cards show app counts, target channels, and match status. Mode switches explain which plans will apply.
- Improve navigation in short landscape windows and reduce the size of the launcher icon artwork.
- Clarify the saved wireless debugging boot restore network and hide it when boot restore is off.

### Fixed

- Improve cloned-app detection and per-user routing. Recognize split-route VPNs without a default route and let explicitly assigned clones join the system VPN on compatible devices.
- Refresh app and scenario routing rules in the background when a VPN disconnects or reconnects.

This release was tested on PixelOS and HyperOS 3/4. ColorOS 16 compatibility remains unverified.

## v1.8.1-beta.1 - 2026-11-11

**中文**

### 修复

- 切回分流页时刷新应用分身列表，并校验跨用户 UID。
- 识别没有默认路由的分段路由 VPN，避免局域网旁路规则抢占 VPN 流量。在兼容的系统上，显式指向 VPN 的分身可加入系统 VPN。

### 验证范围

- 已在 Android 17 验证分身经 VPN 联网、重连后恢复和规则撤销，并在 Android 16 验证双 Wi-Fi 分流。ColorOS 16 待验证。VPN 重连后，备用分流规则可能在切回应用时才更新。

**English**

### Fixed

- Refresh cloned apps when returning to the routing screen and validate cross-user UIDs.
- Recognize split-route VPNs without a default route and prevent LAN bypass rules from intercepting VPN traffic. On compatible systems, cloned apps explicitly assigned to a VPN can join the system VPN.

### Validation

- Verified cloned-app VPN connectivity, reconnect, and rule removal on Android 17, and dual Wi-Fi routing on Android 16. ColorOS 16 remains unverified. Fallback routing rules may update only after reopening the app following a VPN reconnect.

## v1.8.0 - 2026-11-09

**中文**

### 新增

- **通道实时速率监控与速率曲线**：在网络通道列表和通道详情弹窗新增按网卡采样的实时上下行速率显示与最近 30 秒流量曲线图，同时展示窗口峰值速率与开机以来累计流量。
- **Wi-Fi 协商速率展示**：在 WLAN 通道详情中补充展示底层链路的上/下行物理协商速率（Mbps）。

### 变更

- **通道速率术语区分**：将通道详情原“估算链路带宽”调整为“系统估算吞吐”，与底层物理“Wi-Fi 协商速率”明确区分。
- **Root 命令调度与多语言完善**：复用持久化 Root 终端池降低探测与同步开销；完善诊断报告与双 Wi-Fi 领域文案的双语本地化。
- **Wi-Fi 详情弹窗精简**：移除扫描结果详情中的双 Wi-Fi 并发评估详情行，保留扫描列表卡片的频段兼容性摘要标签。

### 修复

- **双 Wi-Fi 切换副网络误判**：修复双 Wi-Fi 已处于连接中或活跃状态时，切换其他附近网络误提示“请先启用双 Wi-Fi 并激活并发模式”的问题。
- **双 Wi-Fi 列表标签与排序同步**：修复切换或断开副 Wi-Fi 后，附近网络列表中的“副 Wi-Fi”状态徽章与置顶排序未立即更新的问题。

**English**

### Added

- **Per-channel live traffic meter & sparkline:** Display per-interface real-time download/upload throughput and a 30-second rolling traffic sparkline in the Channels list and channel details sheet, alongside window peak rates and total traffic since boot.
- **Wi-Fi link rate readout:** Show the negotiated physical-layer RX/TX Wi-Fi link speed (Mbps) in WLAN channel details.

### Changed

- **Channel bandwidth terminology:** Rename "Estimated link bandwidth" to "System-estimated throughput" in channel details to distinguish it cleanly from physical "Wi-Fi link rate".
- **Persistent root shell pooling & localization:** Reuse pooled persistent root shells to reduce probing and sync overhead, and complete bilingual localization for diagnostics and Dual Wi-Fi status strings.
- **Streamlined Wi-Fi details sheet:** Remove the redundant concurrency evaluation row from the Wi-Fi detail sheet while keeping summary compatibility badges on scan list cards.

### Fixed

- **Switching secondary Wi-Fi while active:** Fix a false "Enable Dual Wi-Fi and concurrency mode first" prompt when switching to another nearby network while Dual Wi-Fi is already active or connecting.
- **Dual Wi-Fi list badge & ordering sync:** Immediately refresh secondary Wi-Fi badges and top ordering in the nearby networks list after switching or disconnecting the secondary AP.

## v1.7.1 - 2026-11-08

**中文**

### 新增

- **无线调试双模式与端口自定义**：支持切换「原生 TLS 模式」（Android 11+ 随机端口）与「传统 TCP 模式」（支持 1024..65535 自定义端口），支持调试开启时热切换与开机恢复联动；模式选择器整合关闭选项。
- **已连接电脑识别与候选地址优化**：实时探查并显示已连接电脑的局域网 IP 与就绪状态；候选地址卡片紧凑化并高亮活跃连接，支持全局 IPv6 地址与窄屏展开/收起。

### 变更

- **开机恢复说明弹窗**：开机恢复条目精简为单行摘要，安全边界与约束说明移至信息弹窗。
- **副 Wi-Fi 连接超时放宽**：将连接轮询超时放宽至 20 秒，避免接口冷启动导致的假性超时。

### 修复

- **原生 TLS 模式启动时序**：修复从关闭状态或 TCP 模式切换至 TLS 模式时因 adbd 重启导致的启动竞争与状态误报。
- **窄屏标签排版**：修复窄屏下未展开候选条目时长 IP 挤压「已连接」标签换行的问题。

**English**

### Added

- **Dual-mode wireless debugging & custom port:** Switch between Native TLS (Android 11+ dynamic port) and Legacy TCP (custom port 1024..65535), with live hot-switching, boot recovery sync, and an integrated "Off" choice in the mode selector.
- **Workstation detection & candidate address UX:** Detect and display active computer IPs and ready status; redesign candidate addresses into compact tiles with active connection badges, supporting global IPv6 addresses and narrow-screen expand/collapse.

### Changed

- **Boot recovery info dialog:** Streamline boot recovery description to a single-line summary with security bounds moved into an info dialog.
- **Secondary Wi-Fi timeout:** Extend connection polling timeout to 20 seconds to prevent premature timeouts during interface cold-start.

### Fixed

- **Native TLS startup race condition:** Resolve an adbd restart race condition and false unknown status prompt when enabling Native TLS mode.
- **Narrow-screen label layout:** Fix long IP addresses squeezing the "Connected" badge into a multi-line wrap on narrow screens.

## v1.7.0 - 2026-11-07

**中文**

### 新增

- **无线调试辅助**：查看调试状态与连接地址，复制连接命令，打开开发者设置。
- **无线调试控制与开机恢复**：支持手动启停，并可在首次解锁后十分钟内，按指定主 Wi-Fi 尝试恢复。关闭调试时同时关闭开机恢复，相关设置不参与配置备份。

### 变更

- 无蜂窝数据能力的设备禁用蜂窝保活设置。

- **UI 优化**：调整导航与功能分组，改进横竖屏布局、状态提示和交互动效。

**English**

### Added

- **Wireless debugging helper:** View debugging status and connection addresses, copy connection commands and open developer settings.
- **Wireless debugging controls and boot recovery:** Enable or disable debugging manually, with optional recovery on the selected primary Wi-Fi within ten minutes after first unlock. Disabling debugging also disables boot recovery. These settings are excluded from configuration backups.

### Changed

- Disable cellular keepalive settings on devices without cellular data capability.

- **UI improvements:** Refine navigation and feature grouping, portrait and landscape layouts, status indicators and interaction animations.

## v1.6.0 - 2026-10-31

**中文**

### 新增

- **副卡数据通道入口**：在网络通道页启用、停用非默认数据卡通道，区分激活进程和网络实际状态，并提供请求与兼容两种方式。卡片沿用网络通道图标样式，摘要显示 SIM、副卡启用状态和当前操作；网络验证状态、SIM 详情、完整说明与激活方式可展开查看，滚动离屏后保留状态与展开设置。
- **按 SIM 保存分流目标**：可识别的 SIM 使用设备内稳定标识，网络重建后重新解析到当前接口；身份无法匹配时提示重新选择，保留旧接口规则兼容。
- **配置备份 v3**：保存 SIM 分流与场景目标，继续读取 v1/v2 备份；跨设备导入时提示无法匹配的 SIM。

### 修复

- **双 Wi-Fi 界面排版**：激活状态移至硬件支持卡片右下角；附近网络的频段、推荐/冲突和已保存标签可自适应换行，长 SSID 与连接按钮不再挤压标签。
- **双 Wi-Fi 英文显示**：补齐连接、诊断、状态、冲突、频段和信号等界面与运行时提示的英文文案。
- **双 Wi-Fi 控制与支持详情**：可完整停用并发模式、停止应用自动重连，保留已保存网络和原自动重连偏好；停用后刷新附近网络状态，避免断开的网络仍显示为副 Wi-Fi。热点仍使用副 Wi-Fi 时阻止停用。连接方式选择收纳在支持详情的“系统定制环境与方案”项中；支持状态默认简要显示，诊断状态标签位于对应说明下方。
- **多蜂窝网络分流**：系统默认网络与 DNS 使用当前生效的场景及在线通道配置；切换目标通道或同一接口的网络重建后刷新对应应用的网络选择。
- **蜂窝 IPv6 回退**：目标通道丢失 IPv6 路由时阻止流量静默转入另一张 SIM，恢复路由后可继续使用原通道。
- **副卡通道停用**：正常停用时先释放网络请求并恢复修改前的双卡状态，再退出后台进程。

**English**

### Added

- **Secondary cellular controls:** Enable or stop the non-default data SIM channel from the channels tab, distinguish process state from network availability, and choose request or compatibility mode. Reuse the network-card icon style; show the SIM, enabled state and current action in the summary; expand for network validation, SIM details and full notes. Preserve state and expanded settings after scrolling offscreen.
- **SIM routing targets:** Use device-scoped identities for identifiable SIMs and resolve the current interface after network recreation. Prompt for reselection when identity cannot be matched; retain legacy interface assignments.
- **Configuration backup v3:** Preserve SIM assignments and scenario targets while reading v1/v2 backups. Report unmatched SIMs when importing on another device.

### Fixed

- **Dual Wi-Fi layout:** Move readiness status to the bottom-right of the capability card. Let nearby-network band, recommendation/conflict and saved labels wrap; constrain long SSIDs and action labels so they do not crowd the tags.
- **Dual Wi-Fi English:** Complete English text for connection, diagnostics, status, conflicts, bands, signal and runtime messages.
- **Dual Wi-Fi controls and support details:** Add a full shutdown for concurrency mode and app auto-reconnect while keeping the saved network and auto-reconnect preference. Refresh nearby network state after shutdown so a disconnected network is no longer labeled as secondary Wi-Fi. Block shutdown while the hotspot still uses secondary Wi-Fi. Place connection method choices under System Environment and Scheme in support details; keep the summary compact by default and place diagnostic status tags below their descriptions.
- **Multiple cellular networks:** Use effective scenario and online-channel assignments for per-app default networks and DNS. Refresh selection when the target changes or its Network instance is replaced on the same interface.
- **Cellular IPv6 fallback:** Prevent traffic from silently using another SIM when the selected channel loses its IPv6 route. Resume using the selected channel when its route returns.
- **Secondary cellular shutdown:** Release network requests and restore the previous dual-SIM state before the background process exits during normal shutdown.

## v1.5.0 - 2026-10-27

**中文**

### 新增

- **个人热点出口选择**：可选择蜂窝网络、副 Wi-Fi 或系统默认网络作为热点上游；新增控制卡片，展示热点频段、实际出口和模块状态，并支持提前设置出口。
- **热点通道识别**：展示热点下行接口及其属性，并从应用分流和场景目标中排除这些接口。
- **VPN 通道详情**：展示 VPN 创建应用、隧道 IP 和底层承载网络。

### 变更

- **配置备份 v2**：支持导入预览和按类别恢复，覆盖应用分流、场景选择、网络策略、热点出口、双 Wi-Fi 偏好、外观和测速节点，兼容 v1 文件。
- **LSPosed 作用域**：除系统框架外，热点出口功能还需启用设备对应的 NetworkStack / Tethering 作用域。
- **双 Wi-Fi 状态概览**：主界面直接展示主、副 Wi-Fi 的网络名称与频段。
- **VPN 分流目标**：VPN 保留为可选目标；分应用选择器限制 VPN 所属应用及部分常见 VPN 客户端选择 VPN 通道，减少路由冲突。

### 修复

- **双 Wi-Fi 连接与断开**：修复取消或断开后仍自动连回、重复重连和旧通知干扰新连接的问题；连接失败或取消后清理未完成的副网连接。
- **小米副 Wi-Fi 重连**：修复重复请求导致连续断开、重连失败的问题。
- **双 Wi-Fi 服务稳定性**：修复断开连接后偶发的前台服务超时崩溃。
- **保存网络保护**：日常连接与断开不再删除系统保存网络；AOSP 方案只释放本模块登记的连接请求。
- **AOSP 连接入口**：已保存的加密网络无需在应用内提供密码；未保存网络可直接打开系统 Wi-Fi 设置。修复手动连接方案被覆盖和旧密码弹窗残留的问题。
- **双 Wi-Fi 状态显示**：连接、断开后的诊断信息及时反映当前链路状态。
- **配置导出与恢复**：导出不包含副 Wi-Fi 密码；完整恢复手动模式和所选场景。清空分流或分类导入保留其他设置；备份失败时停止导入，写入失败时尝试恢复原配置并报告错误。
- **开机规则恢复**：修复所有目标通道离线时修改或导入规则，导致下次启动仍恢复旧配置的问题。
- **热点出口切换与回退**：修复蜂窝出口误选、目标网络恢复后未重新选择，以及停止共享后未恢复原配置的问题。
- **Pixel 兼容性**：修复部分 Pixel / Google 网络组件下的网络选择和热点出口兼容问题。
- **热点状态与响应**：修复模块加载状态误报、实际出口显示滞后及操作卡顿；设置失败时显示读取到的实际值。
- **界面显示**：修复浅色主题状态栏图标对比不足、VPN 详情占位符和深色卡片边框问题，改善长网络名称的显示。

**English**

### Added

- **Hotspot upstream selection:** Choose Cellular, Secondary Wi-Fi or System Default. A new card displays the hotspot band, actual upstream and module status, and supports choosing an upstream before starting the hotspot.
- **Hotspot channel recognition:** Display hotspot downlinks and their properties, and exclude them from app routing and scenario targets.
- **VPN channel details:** Display the VPN creator app, tunnel IP and underlying networks.

### Changed

- **Configuration backup v2:** Preview imports and restore selected categories covering app routing, scenario selections, network policies, hotspot upstream, dual Wi-Fi preferences, appearance and test endpoints. Existing v1 files remain supported.
- **LSPosed scope:** Hotspot upstream selection also requires the NetworkStack / Tethering scopes available on the device, alongside the system framework.
- **Dual Wi-Fi overview:** Show the primary and secondary network names and bands on the main screen.
- **VPN routing targets:** VPN networks remain selectable. App assignment pickers restrict VPN owner apps and some recognized VPN clients from selecting VPN channels to reduce routing conflicts.

### Fixed

- **Dual Wi-Fi connection and disconnection:** Fix unwanted reconnection after cancellation or disconnect, overlapping retries and old notifications affecting new connections. Clean up unfinished secondary connections after failure or cancellation.
- **Xiaomi secondary Wi-Fi reconnection:** Fix duplicate requests causing repeated disconnects or failed reconnections.
- **Dual Wi-Fi service stability:** Fix an occasional foreground-service timeout crash after disconnecting.
- **Saved network protection:** Preserve system-saved networks during normal connections and disconnections. The AOSP scheme releases only connection requests recorded by this module.
- **AOSP connection entry:** Connect to saved encrypted networks without an in-app password and open system Wi-Fi settings for unsaved networks. Honor manually selected schemes and clear obsolete password dialogs.
- **Dual Wi-Fi status:** Keep diagnostics consistent with the current connection state after connecting or disconnecting.
- **Configuration export and restore:** Omit secondary Wi-Fi passwords from exports and restore manual mode and all selected plans. Preserve other settings when clearing routing or importing selected categories. Abort import if backup fails; attempt to restore the original configuration and report write failures.
- **Boot rule recovery:** Fix stale configuration being restored at the next boot after editing or importing rules while all target channels are offline.
- **Hotspot switching and fallback:** Fix incorrect cellular selection, missing reselection when a target returns and failure to restore the original configuration when sharing stops.
- **Pixel compatibility:** Fix network selection and hotspot upstream compatibility with some Pixel / Google network components.
- **Hotspot status and responsiveness:** Fix incorrect module status, stale upstream labels and unresponsive controls. Show the actual setting when an update fails.
- **UI display:** Fix low-contrast status bar icons in light mode, VPN detail placeholders and dark card borders. Improve long network-name display.

## v1.4.1

**中文**

- **热点与双 Wi-Fi 射频互斥与联动**：
  - 支持检测本机个人热点（SoftAP）状态与频段，避免副 Wi-Fi 与热点占用相同射频产生冲突。
  - 热点关闭后，若开启了自动重连，会自动尝试恢复连接副 Wi-Fi。
- **小米 / HyperOS 双 Wi-Fi 连接优化**：
  - 优化小米/HyperOS 机型连接副 Wi-Fi 的逻辑，协同系统 `SlaveWifiService`，避免发起连接时占用主 Wi-Fi 通道导致主连接断开或连接超时。
  - 修复小米设备上部分 Wi-Fi 扫描结果信号强度显示为 -99 dBm 的问题。
- **主副 Wi-Fi 防冲突与断开逻辑完善**：
  - 限制不能将当前已连的主 Wi-Fi 作为副 Wi-Fi 连接。
  - 优化副 Wi-Fi 断开流程，清理残留的网络请求与配置，避免偶发自动重连。
- **UI 与细节调整**：
  - 优化主界面 Wi-Fi 信号图标显示效果。
  - 修复热点提示卡片在深色模式下的边框颜色显示问题。

**English**

- **Personal Hotspot Compatibility:**
  - Detect active SoftAP hotspot state and frequency band to avoid concurrent radio conflicts on the secondary Wi-Fi.
  - Automatically reconnect secondary Wi-Fi after Hotspot is turned off (when auto-reconnect is enabled).
- **Xiaomi / HyperOS Compatibility:**
  - Improve secondary Wi-Fi connection flow on Xiaomi/HyperOS via `SlaveWifiService`, preventing primary Wi-Fi disconnections and connection timeouts.
  - Fix an issue where some Wi-Fi scan results showed -99 dBm on Xiaomi devices.
- **Connection & Teardown Improvements:**
  - Prevent connecting to the active primary Wi-Fi as secondary Wi-Fi.
  - Clean up residual requests and configurations when disconnecting secondary Wi-Fi to prevent unintended auto-reconnection.
- **UI Adjustments:**
  - Refine main screen Wi-Fi signal icon style.
  - Fix card border color in dark theme when hotspot is active.

## v1.4.0

**中文**

- **双 Wi-Fi 助手（STA + STA 并发管理）**：新增独立管理面板，支持副 Wi-Fi 的扫描、认证连接、状态诊断与断开全生命周期控制，实时检测双频硬件能力与网卡链路信息。
- **连接方案**：支持自动（AUTO）、小米/HyperOS 专用（XIAOMI_SLAVE）、AOSP/Pixel（AOSP_OVERLAY）与 Root 直连（ROOT_DIRECT）；通用模式通过 SYSTEM_UID 特权通道下发连接请求，无需配置 Overlay。
- **同名 Wi-Fi（SSID）区分**：分别显示 2.4G / 5G / 6G 同名 Wi-Fi 的信号与状态，支持选择频段发起连接。
- **可用 Wi-Fi 详情与连接诊断**：点击 Wi-Fi 卡片查看 BSSID、频段信道、信号强度、加密套件、凭据状态及并发评估；增加动态信号图标与列表排序。
- **运行诊断日志与导出分享**：新增双 Wi-Fi 并发能力与芯片参数、各通道 DNS、Private DNS 状态、接口默认网关与策略路由表，并增加 Wi-Fi 协议栈日志；支持导出文本文件或通过系统面板分享。
- **网络限制清理与界面调整**：新增网络临时限制清理操作；修复卡片背景透明度导致的灰色边框，调整手势层级与文本。

**English**

- **Dual Wi-Fi Manager (STA + STA Concurrency):** Added a dedicated manager for scanning, connecting, diagnosing, and disconnecting the secondary Wi-Fi, alongside real-time hardware concurrency and link status tracking.
- **Connection Schemes:** Introduced AUTO, XIAOMI_SLAVE, AOSP_OVERLAY and ROOT_DIRECT. The root scheme sends requests through a privileged SYSTEM_UID channel without configuring overlays.
- **Same-SSID Networks:** Display signal and connection states separately for same-SSID networks on 2.4G / 5G / 6G, and allow selecting a band for connection.
- **Wi-Fi Details & Diagnostics:** Display BSSID, band, channel, signal strength, security suites, credentials and concurrency readiness, with dynamic signal icons and list sorting.
- **Diagnostic Log, Export & Share:** Add concurrency and chipset information, per-channel DNS, Private DNS status, default gateways, routing tables and Wi-Fi stack logs. Support text export and system sharing.
- **Network Restriction Reset & UI Adjustments:** Add a temporary network-restriction reset. Fix grey card borders caused by background transparency and adjust gesture handling and text.

## v1.3.1-beta.1

**中文**

- **语言切换修复**：通过应用与 Activity 上下文配置，修复部分系统上语言切换无法生效或重启后失效的问题。
- **运行诊断日志增强**：在系统运行与诊断日志中输出设备的完整品牌、具体机型、Android 系统版本与构建版本号，便于排查特定机型的系统网络策略与兼容性问题。
- **发布脚本优化**：CI 发布工作流自动识别 Beta / RC / Preview 版本并标记为 Pre-release。

**English**

- **In-app language switching:** Configure application and activity contexts to fix language changes failing to apply or persist on some systems.
- **Diagnostic report enhancement:** The runtime diagnostic log now includes device manufacturer, model, Android OS version (release and API level), and display build ID for accurate environment diagnosis.
- **CI release workflow improvement:** Pre-release tags (beta, rc, preview) are now automatically tagged with the `--prerelease` flag on GitHub and repository releases.

## v1.3.0

**中文**

- **通道故障自动降级**：当被指派的网络通道离线、断开连接或丢失默认网关时，应用流量回退至系统默认网络。
- **外网连通性校验**：通道建立或恢复时，可选通过 HTTP 204 探针检查外网是否可达；纯内网环境可关闭。
- **网络恢复与切换延迟**：通道恢复和场景切换共用防抖时间设置（支持 1s / 2s / 3s / 5s / 8s，默认 3s），等待链路稳定，减少弱信号下的频繁切换。
- **安全加固 (Security Hardening)**：
  - 严格限制开机与动态恢复广播的接收权限（`signature` 签名级别防护），阻断未授权应用假借恢复之名滥发广播。
  - 收紧规则持久化缓存与诊断日志文件权限（仅属主读写 `0600` / 内部私有存储 `MODE_PRIVATE`）。
  - 设置页显式提供「DNS 随指派通道解析」启闭开关，便于与全局加密 DNS (DoT / DoH) 灵活共存。
- **设置页调整**：减少重复提示，将使用限制与功耗说明合并到对应设置描述中。

**English**

- **Auto Failover on Channel Outage:** Fall back to the system default network when an assigned channel disconnects, goes offline or loses its default route.
- **Internet Connectivity Validation:** Optionally check Internet access with an HTTP 204 probe when a channel connects or recovers. This can be disabled for local-only networks.
- **Network Recovery and Switching Delay:** Share a hold-off setting between channel recovery and scenario changes (1s / 2s / 3s / 5s / 8s, default 3s) to wait for stable links and reduce repeated switching on weak signals.
- **Security Hardening:**
  - Enforced `signature`-level permission guards on boot and dynamic restoration broadcast receivers to prevent unauthorized spoofing.
  - Hardened file permissions on rule cache and diagnostic logs (`0600` / `MODE_PRIVATE`).
  - Added toggle in Settings for transparent per-channel DNS redirection.
- **Settings UI:** Remove repeated hints and include usage limits and power information in the corresponding setting descriptions.

## v1.2.3

**中文**

- **场景方案在应用未运行时也生效**：模块在 `system_server` 侧监听链路变化，仅在存在方案时唤醒应用重新评估
  （没有方案就保持休眠）；应用进程被杀时同样会切换。
- 方案支持**编辑覆盖应用**（编辑态下的指派写入方案而不是默认方案）、**改名与触发条件**、**调整顺序**
  （顺序即判定优先级）。
- **配置导出与导入**：一份 JSON 文档携带分应用指派（含分身空间）、全部场景方案与相关设置；可写入
  `Download` 或复制到剪贴板，也能从两者导入。导入是整体替换，但会**先备份当前配置**并报告跳过了多少项，
  因此指向本机不存在应用或通道的条目不会静默改动任何东西。方案列表里每个方案各自一层容器；Wi-Fi 条件
  未选网络时会明确标注（这种方案不会自动命中）。
- **多个方案可同时生效**：命中多个方案时不再只取一个，而是按优先级依次叠加（后一个可改写前一个给某应用设的通道，
  也能用「系统默认」把应用移出分流）。同一个应用被多个方案设定时**优先级高的生效，被改写的那一个会在方案行上标出**。
- **策略绑定网络而不是网卡**：在方案里指派 Wi-Fi 链路时保存的是 `ssid:<名称>`，每次同步解析成当时的接口 ——
  哪张网卡是 `wlan0` 在运行中会变。网络不在线时保持原有指派，而不是指向一条不存在的链路。
- **手动模式**：抽屉里新增「自动 / 手动」两个模式。「手动」下**所有触发条件都不生效**，只应用手动开启的方案，
  且**可同时开启多个**（同样按优先级叠加）；点一个方案不会取消其它方案。
- 抽屉里应用/取消不再关闭抽屉，方便连续操作；配置备份卡片移到「模块与路由状态」之后，导入改为**系统文件选择器**
  （不必输入路径，也不需要 root）。

**English**

- **Scenario plans now apply while the app is not running.** The module watches link changes inside
  `system_server` and wakes the app to re-evaluate, but only while a plan exists - without one the app stays
  asleep. The app's own callback is no longer the only trigger.
- Plans can be **re-edited** (in edit mode assignments go into the plan instead of the default plan),
  **renamed**, have their **condition changed**, and be **reordered** - the stored order is the priority order.
- **Configuration export and import.** One JSON document carries the per-app assignments (including clone
  spaces), every plan and the routing settings; it can be written to `Download` or copied to the clipboard,
  and imported from either. Import replaces the configuration, but backs the current one up first and reports
  what it skipped, so entries pointing at apps or channels that are missing here cannot silently change
  anything. Each plan in the sheet now sits in its own surface, and a Wi-Fi condition with no network chosen
  says so, because such a plan can never match on its own.
- **Several plans can apply at once.** Matching plans now layer in priority order instead of only the first one
  winning: a later plan can re-route an app an earlier one set, or take it out of routing with `default`. When
  more than one active plan sets the same app the higher-priority one wins, and the overwritten plan is labelled
  on its row instead of being dropped silently.
- **A plan binds to the network, not to the interface.** Assigning a Wi-Fi link inside a plan stores
  `ssid:<name>`, resolved to whatever interface that network is on at sync time, because which interface is
  `wlan0` changes while the device runs. A network that is not up leaves the previous assignment alone.
- **Manual mode.** The sheet offers Automatic / Manual: in Manual no condition is evaluated at all, only the
  plans switched on by hand apply, and several can be on at once, layered by priority. Switching one plan on
  never cancels another.
- Applying or cancelling a plan no longer closes the sheet, the backup card moved below the module state card,
  and importing uses the system file picker instead of a typed path.

## v1.2.2

**中文**

- **场景方案**：给应用指派通道后，可以把它保存为一个方案（名称 + 触发条件）。命中时，方案只覆盖它涉及的应用，
  其余应用保持默认指派。触发条件支持 **Wi-Fi 名称**（从当前已连接的网络里直接点选）、**双 Wi-Fi 在线**、
  **仅蜂窝**、**始终**与**仅手动**；多个方案同时命中时按优先级取第一个，也可以在列表里**手动指定**方案
  （此时忽略条件）。方案还能把某个应用**移出分流**（覆盖为「系统默认」）。分流规则页顶栏显示当前生效方案，
  点击即可切换；诊断快照会写出当前方案与命中原因。

**English**

- **Scenario plans.** Once apps are assigned to channels, that assignment can be saved as a plan (a name plus a
  condition) which overrides the apps it mentions when the condition matches, while every other app keeps the
  default assignment. Conditions: a **Wi-Fi name** picked from the networks connected right now, **two Wi-Fi
  links**, **cellular only**, **always**, or **manual only**. When several plans match, the lowest priority
  wins, and a plan can also be pinned by hand (which ignores its condition). A plan may also put an app **back
  on the system default**. The routing screen shows the active plan in its top bar, and the diagnostic
  snapshot names the plan and why it matched.

## v1.2.1

**中文**

- **发版体积门禁**：APK 超过 20 MB 时发布直接失败。1.1.1 曾以 43 MB 发布出去 —— 原因是 R8 一直没启用，
  而 `minSdk` 升到 30 后 dex 不再被压缩；启用 R8 后约 3 MB，这道门禁可拦住同类回归。应用本身无功能变更。

**English**

- **A release now fails if the APK exceeds 20 MB.** The 1.1.1 release went out at 43 MB because R8 had
  never been enabled and `minSdk` 30 stopped the dex from being compressed; it is ~3 MB since. The guard
  makes a regression like that impossible to publish unnoticed. No functional change in the app itself.

## v1.2.0

**中文**

- **包名改为 `io.github.linoleic.multiroute`**：模块仓库只接受"作者能证明所有权"的包名命名空间，而
  `com.multiroute` 需要 `multiroute.com`。Android 会把它视为另一个应用，因此**安装本版前必须先卸载 1.1.x**
  （分流配置不会迁移），并在 LSPosed 管理器中启用**新包名**条目（它会作为新模块出现）。代码命名空间不变
  （hook 与模块元数据完全一致）；唤醒广播、应用内 hook 判定与镜像目标全部改为从构建取值，不再硬编码包名。

**English**

- **The application id changed** to `io.github.linoleic.multiroute`. The module repository only accepts a
  package namespace its author can prove ownership of, and `com.multiroute` would require
  `multiroute.com`. Android treats the new id as a different app, so **uninstall 1.1.x before installing
  this one** (assignments are not carried over) and enable the new package in LSPosed Manager, where it
  appears as a new module entry. The code namespace is unchanged, so the hooks and the module metadata
  are identical; the wake-up broadcast, the in-app hook check and the repository mirror all derive the id
  from the build now instead of hard-coding it.

## v1.1.1

**中文**

- **下载体积大幅缩小**：release 构建启用 R8，dex 由约 42 MB 降到约 2.4 MB，APK 由约 43 MB 降到约 3.2 MB。
  R8 此前一直未启用，只是被 APK 压缩掩盖了 —— 直到 `minSdk` 升到 30、dex 不再压缩，下载体积才翻了 3.5 倍。
  `proguard-rules.pro` 已保留 hook 入口、Provider、数据模型与 LibXposed；压缩后重新上机验证：两族 hook 均正常
  安装，应用无类错误。
- **Wi-Fi 频段与信道显示**：每个 Wi-Fi 通道显示频段与信道（如 `5 GHz · ch 36`），由连接频率推导 —— 因为
  哪张网卡落在哪个频段会在运行中变化。
- **最低版本明确为 Android 11**：模块所 hook 的接口（含 `getMobileDataPreferredUids`）自 Android 11 起才存在，
  因此 `minSdk` 提到 30，不再安装到注定无法工作的旧版本上。真机验证的是 Android 16 与 17。
- README 补充了管理器会读取的模块元数据（作用域、LibXposed API 范围）、干净的卸载方式，以及"已验证 / 未验证"
  的明确边界。

**English**

- **Much smaller download.** The release build is minified with R8 now: the dex drops from ~42 MB to
  ~2.4 MB and the APK from ~43 MB to ~3.2 MB. R8 had always been off, which APK compression used to
  hide — until `minSdk` reached 30, where the dex is stored uncompressed and the download tripled. The
  hook entry point, the provider, the models and LibXposed are kept by `proguard-rules.pro`, and the
  module was re-verified on device after minifying (both hook families install, no class errors).
- **Wi-Fi band and channel** are shown for every Wi-Fi channel (for example `5 GHz · ch 36`), derived
  from the connection frequency — useful because which interface sits on which band changes while the
  device is running.
- **Android 11 is now the stated minimum.** The interfaces the module hooks, `getMobileDataPreferredUids`
  among them, only exist from Android 11 on, so `minSdk` is 30: the APK no longer installs on releases
  where it could only ever fail. Android 16 and 17 are the versions verified on device.
- The README now documents the module metadata the manager reads (scope, LibXposed API range), how to
  uninstall cleanly, and exactly what has and has not been verified.

## v1.1.0

**中文**

- **分应用 DNS 随通道归属**：Android 是按**默认网络**选择解析器的，与内核把报文路由到哪里无关，因此被指派
  的应用可能去查只在另一条链路上可达的解析器，或继续查 VPN 隧道内的解析器。现在会把被指派 UID 的
  **UDP/TCP 53** 改写到该通道自己的解析器（`nat` 表专用链 `MULTIROUTE_DNS`）；**853（DoT）刻意不改写**，
  DoH 本身是普通 HTTPS、天然跟随路由。开机脚本只清链，应用运行后再用当前网络的解析器补上，避免旧地址弄坏解析。
- **外观与语言设置**：主题（跟随系统 / 浅色 / 深色，带渐变过渡）、Material You 动态取色，以及按应用语言
  （跟随系统 / 简体中文 / English）。界面已全量英文化。
- **小米双 Wi-Fi hook 改为按需安装**：息屏保活开关关闭时不再安装 hook，模块完全不碰 ROM 的 Wi-Fi 代码；
  打开开关会**即时安装**（无需重启）。开关已注明仅小米可用。
- **蜂窝首选 UID 记账**：取消指派或清空规则时，只回收本应用自己加进平台列表的 UID。
- **诊断快照**包含规则生效对照（配置了什么 vs 内核里实际有什么）与开机恢复日志，一键复制即可转交。
- 内部清理：通道标签与出口结果改为语言中立的值（图标与成败判断不再依赖显示文本），41 个单元测试覆盖纯逻辑。

**English**

- **Per-app DNS now follows the assigned channel.** Android picks the resolver from the default network
  regardless of where the kernel routes the packets, so an assigned app could query a resolver that was
  only reachable over a different link — or keep querying one inside a VPN tunnel. Queries of assigned
  UIDs are redirected to their own channel's resolver; the boot script flushes that chain and the app
  re-applies it with the resolvers of the current network, so a stale address can never break resolution.
- **Appearance and language settings.** Theme (follow system / light / dark) with a crossfade instead of a
  restart, a Material You toggle, and language selection (follow system / 简体中文 / English) through the
  platform per-app locale. The UI itself is now fully translated.
- **Xiaomi dual-Wi-Fi hooks are installed on demand.** They are no longer installed at boot unless the
  screen-off keep-alive is on, so the module stays out of the ROM's Wi-Fi code while the feature is unused;
  switching it on installs them immediately, without a reboot. The switch is labelled as Xiaomi-only.
- **Cellular preferred-UID bookkeeping.** Unassigning an app, or clearing every rule, now takes back only
  the UIDs this app added to the platform's preferred-mobile-data list.
- **Rule effectiveness and the boot-recovery log** are part of the copyable diagnostic snapshot, so a
  report shows what is configured, what the kernel actually holds, and what the boot script did.
- Internal clean-ups: channel labels and egress results are language-neutral values now (icons and
  success/failure no longer depend on display text), with 41 unit tests covering the pure logic.

## v1.0.0

**中文**

- **分应用网络通道**：在内核层用策略路由（`ip rule`，IPv4 与 IPv6）落实，每个应用走被指派的链路。
- **分身独立配置**：厂商分身空间（如小米 XSpace，用户 999）与工作资料作为独立条目列出，分身与主安装可走不同通道。
- **接口动态发现**：不写死网卡名；主 Wi-Fi、副 Wi-Fi（双 WLAN）、蜂窝与以太网均支持。
- **按通道的局域网直连放行**：由各链路自身的直连前缀生成，被指派到其他通道的应用仍可访问内网设备。
- **开机自动恢复**：生成的 `service.d` 脚本、模块的唤醒广播、应用自身的网络回调三重互补；重启后设备仍处于
  锁屏状态时，root 脚本是唯一能恢复规则的路径。
- **`system_server` 内的 hook**：让应用可见的网络状态与指派保持一致，并在小米 ROM 上让副 WLAN 链路在息屏后保持在线。
- **模块状态**：区分「已激活 / hook 缺失 / `system_server` 是旧构建（需重启）/ 状态记录过期」。
- **出口诊断**：按通道做公网出口 IP 探测，内置 HTTPS 预设并支持自定义地址。
- 首次发布。

**English**

- **Per-app network channels**, enforced in the kernel with policy routing (`ip rule`, IPv4 and IPv6).
- **Independent configuration for cloned apps** — OEM clone spaces (e.g. Xiaomi XSpace, user 999) and work
  profiles are listed separately, so a clone and its primary install can use different channels.
- **Dynamic interface discovery** — no hard-coded interface names; primary Wi-Fi, secondary Wi-Fi
  (dual Wi-Fi), cellular and Ethernet are all supported.
- **Per-channel LAN bypass**, generated from each link's own on-link prefixes, so intranet devices stay
  reachable from apps assigned elsewhere.
- **Automatic boot recovery** — a generated `service.d` script, a wake-up broadcast from the module and the
  app's own network callback cover each other; the root script is what restores rules on a device that is
  still locked.
- **Hooks inside `system_server`** keep the app-visible network state consistent with the assignment, and
  keep the secondary Wi-Fi link alive across screen-off on Xiaomi ROMs.
- **Module status** — reports activated / hooks missing / outdated `system_server` build (needs a
  reboot) / stale record instead of a single vague flag.
- **Egress diagnostics** — per-channel public-IP probe with HTTPS presets or a custom endpoint.
- Initial release.
