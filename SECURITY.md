[中文](#安全策略) | [English](#security-policy)

## 安全策略

### 支持版本

| 版本 | 安全支持 |
| --- | --- |
| 最新正式版 (`v1.15.x`) | ✅ |
| 活跃预发布版 (`1.15.x-beta`) | ✅ |
| 更早历史版本 | ❌ |

### 关注范围

MultiRoute 涉及以下高权限 Android 组件与敏感信息处理：

- Root Shell 命令执行（`ip`、`iptables`、`ip6tables`、`service`、`cmd wifi`）
- `system_server` 与 `com.android.networkstack.tethering` 中的 Xposed Hook
- 敏感配置与凭据保护（Wi-Fi 密码、VPN 密钥、代理上游地址）
- 无线调试（Wireless ADB）与热点共享网络隔离

### 漏洞报告方式

请**不要**在公开的 GitHub Issue 中披露可被利用的安全漏洞（例如 Root 命令注入、越权提权或凭据泄露）。

- **推荐方式**：在仓库 **Security** 标签页中通过 GitHub **Private vulnerability reporting**（`Report a vulnerability`）私密提交。
- **响应说明**：我们会在收到报告后尽快确认，并在公开披露前协同完成修复与发布。

---

## Security Policy

### Supported Versions

| Version | Supported |
| --- | --- |
| Latest stable release (`v1.15.x`) | ✅ |
| Active pre-release (`1.15.x-beta`) | ✅ |
| Older releases | ❌ |

### Scope

MultiRoute involves privileged Android components and sensitive configuration handling:

- Root shell command execution (`ip`, `iptables`, `ip6tables`, `service`, `cmd wifi`)
- Xposed hooks inside `system_server` and `com.android.networkstack.tethering`
- Protection of sensitive credentials (Wi-Fi passphrases, VPN secrets, proxy upstream URLs)
- Wireless ADB and hotspot tethering network isolation

### Reporting a Vulnerability

Please **do not** report exploitable security vulnerabilities (such as Root command injection, privilege escalation, or credential exposure) in public GitHub Issues.

- **Preferred method**: Submit privately via GitHub **Private vulnerability reporting** (`Report a vulnerability`) under the repository **Security** tab.
- **Response**: We will acknowledge your report as soon as possible and coordinate a fix prior to public disclosure.
