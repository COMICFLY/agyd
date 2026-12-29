<div align="center">

<img src="assets/icon.svg" width="104" height="104" alt="agyd icon" />

# agyd

**专为已 Root Android 设备打造的脱机 Antigravity CLI 客户端与跨端 Rust 守护进程**

*Unofficial Root-only Android client & Rust daemon for hosting and driving the unmodified official Antigravity CLI (`agy acp --stdio`) on-device and across PCs.*

`v1.1.1` · `GPL-3.0-only` · `Android 12+ (arm64-v8a)` · `Rust edition 2024` · `agy >= 1.5.25`

</div>

---

> **非官方免责声明 / Unofficial Disclaimer**
>
> 本项目与 Google LLC 或 Antigravity 官方无任何关联、背书、授权或赞助关系。所有官方名称与商标均归其各自所有者所有。
> 本项目所说的“脱机”指**脱离电脑、VPS 或远程开发机即可在手机本机独立运行 `agy` 守护进程**；模型推理与云端工具能力仍需联网调用官方云端链路。
>
> This project is NOT affiliated with, endorsed by, or sponsored by Google LLC or Antigravity. "Standalone / off-host" means running the CLI daemon locally on your phone without a PC or remote server; model inference still connects to official cloud endpoints.

---

## 核心特性 / Highlights

### 三模一体工作流（本机 · 远程 PC · 官方远程）
- **本机脱机模式（On-Device）**：手机本机以 UID 0 运行静态编译的 Rust 守护进程 `agyd serve`，在单次 `pre_exec` 闭包中降权启动未修改的官方 `agy acp --stdio`，并原生提供 Root 设备操控与 MCP 桥接。
- **远程 PC 守护模式（Remote PC）**：支持在 Windows 11 桌面端原生运行 `agyd.exe`，内置系统托盘、本地 `127.0.0.1` 管理 WebUI、开机自启开关与二维码一键配对，手机端可直连 PC 工作区、查询桌面端订阅额度并同步会话。
- **官方远程控制模式（Official Remote）**：同一界面无缝切换至桌面端 Antigravity Remote Control 会话，无需来回切 App。

### 移动端 Agent Harness 体验
- **清晰的时间线分层**：区分中间进度旁白与最终结论，折叠块直出真实命令摘要与语义图标，文件修改自动聚合为紧凑 Diff 卡片与单轮变更总览。
- **精确用量与跨端热力图**：严格区分当前上下文窗口占用、单轮用量与会话累计 Token（以 `transcript_full.jsonl` 为单一事实源），并内置支持**本机 + 远程 PC 跨端去重**的 Token 活跃热力图与合规额度查询（`agy usage --json`）。
- **Miuix 原生质感 + 局部液态玻璃**：基于 Kotlin + Jetpack Compose + [`compose-miuix-ui/miuix`](https://github.com/compose-miuix-ui/miuix) 构建，仅在前景胶囊等局部控件按需叠加 [`Kyant0/AndroidLiquidGlass`](https://github.com/Kyant0/AndroidLiquidGlass) Backdrop，严禁双重背景模糊与列表实时折射，兼顾流畅度与续航。
- **内置更新中心**：同时检测 `agyd`（正式版 / 测试版双通道，含 GitHub API 403/429 自动回退机制）与官方 `agy` Android 构建并强制校验哈希。

### 默认安全闭合（Fail-Closed）
- **双通道隔离**：`agyd mcp` 经 Unix Socket + 内核 `SO_PEERCRED` 校验 UID 白名单；App 经本机随机端口 WebSocket + 256-bit Bearer Token + `Origin` 校验通信。
- **高危操作拦截**：默认 `Ask` 审批模式，银行/支付/密码管理器/Root 管理器等敏感包名与危险 Shell 指令一律在守护进程层挂起等待人工确认；`TMPDIR` 与 `work_dir` 强制隔离，绝不透传 Termux `LD_LIBRARY_PATH`。

---

## 定位与环境要求 / Requirements

- **仅限已 Root 设备（Root-Only）**：支持 Magisk、KernelSU、APatch 等标准 Root 管理器；**不提供且不接受**免 Root、PRoot 容器或 Shizuku 兼容层。
- **Android 端**：仅支持 `arm64-v8a`，Android 12+（`minSdk 31` / `targetSdk 36`）。
- **官方 CLI 依赖**：要求用户自行安装未修改的官方 `agy` **1.5.25 及以上版本**（应用内引导从官方发布清单拉取并校验官方哈希，或指向本机已有路径）。本仓库**严禁打包、镜像或分发**闭源 `agy` 二进制。
- **远程 PC 端（可选）**：Windows 11 x64，本机已安装官方 `agy` CLI。

---

## 方案对照 / Comparison

| 维度 / Dimension | `agyd` (Native Root + Rust musl) | PRoot / Termux 容器方案 | 官方 Remote Control |
| :--- | :--- | :--- | :--- |
| 运行位置 / Host | 手机本机独立运行，亦可直连自托管 PC 守护进程 | 手机本机运行（用户态容器） | 依赖电脑或远程主机常驻 |
| 权限与隔离 / Isolation | UID 0 守护 + `pre_exec` 降权运行 `agy`；`SO_PEERCRED` + 随机端口 WS + 256-bit Token | 受限于 PRoot ptrace/syscall 开销与权限模拟 | 依赖远端主机权限与网络隧道 |
| 性能与体积 / Footprint | 静态编译 Rust `aarch64-unknown-linux-musl` 单二进制，零容器额外损耗 | PRoot 文件系统重定向与进程创建开销高 | 本地仅轻量前端，但强依赖远端在线 |
| 本机操控 / On-Device Control | 原生 Root 驱动 CLI 执行器与 `app_process` (`helper.dex`)，内置 Fail-Closed 拦截 | 缺乏本机系统级 UI / 输入控制能力 | 操作目标为远端主机而非手机本身 |
| 适用人群 / Target Users | 拥有已 Root `arm64-v8a` 设备的进阶用户 | 未 Root 设备用户 | 已有常驻 PC / 服务器的桌面用户 |

---

## 快速开始 / Quick Start

1. 前往本仓库 **Releases** 页面下载对应版本的 `agyd` APK（支持正式版与共存版）并校验 `SHA256SUMS.txt`。
2. 安装后授予 Root 权限，在引导页拉取或指定已安装的官方 `agy`（`>= 1.5.25`）并完成官方登录。
3. **（可选）启用远程 PC 模式**：在 Windows PC 上编译或运行 `agyd.exe serve`，通过系统托盘打开本地管理 WebUI，在 Android 端扫码即可配对连接。

---

## Monorepo 目录结构 / Repository Structure

```text
agyd/
├── daemon/                 # Rust (edition 2024) 守护进程、MCP 桥接与 Windows 托盘/WebUI
├── app/                    # Android 原生客户端 (Kotlin + Jetpack Compose + Miuix)
├── helper/                 # 二期纯 Java app_process 辅助执行器 (helper.dex)
├── protocol/               # daemon IPC 与 MCP 工具 JSON Schema (独立 MIT 许可)
├── module/                 # 可选 Magisk / KernelSU / APatch 开机自启模块模板
├── assets/                 # 品牌图标与项目视觉素材 (受 ASSETS.md 独立版权保护)
├── .github/                # CI 与自动发布 Release 工作流
├── ASSETS.md               # 品牌名称、图标与定制视觉素材版权声明
├── CONTRIBUTING.md         # 贡献规范与明确拒收的 PR 红线
├── SECURITY.md             # 漏洞上报指南、UID 0 安全边界与日志脱敏规范
├── THIRD_PARTY_NOTICES.md  # 第三方开源组件与许可声明清单
└── justfile                # 本地开发与构建快捷命令
```

---

## 隐私与官方 CLI 数据收集提醒 / Privacy Notice

1. **`agyd` 本体零遥测**：`agyd` 守护进程与 Android 客户端不收集、不上传任何用户对话、设备信息、崩溃报告或使用统计；所有会话历史与 Token 统计以本机 `agy` 原生落盘记录为单一事实源。
2. **官方 `agy` CLI 数据链路**：`agyd` 仅在本地托管并转发您与未修改官方 `agy` CLI 的交互。官方 `agy` 属于闭源软件，其账号登录、云端推理、日志及遥测行为均受 Google / Antigravity 官方条款与隐私政策约束。
3. **调试抓包与日志脱敏**：原始协议抓包日志（`acp_wire.log`）默认关闭；如开启调试，请务必在分享或提交 Issue 前彻底清除 Token、`runtime.json`、敏感路径与个人隐私内容（详见 [SECURITY.md](SECURITY.md)）。

---

## 许可证 / Licensing

- **主仓库代码**：[GPL-3.0-only](LICENSE)
- **协议定义（`protocol/`）**：[MIT License](protocol/LICENSE)
- **品牌名称与视觉素材**：受 [ASSETS.md](ASSETS.md) 独立保留版权
- **第三方组件声明**：见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
