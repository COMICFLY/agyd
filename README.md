# agyd

> **中文简介** | **English Overview**
>
> `agyd` 是一款**仅限已 Root Android 设备（`arm64-v8a`、Android 12+）**的非官方第三方脱机客户端与本地守护进程，用于在手机本机托管并驱动**未修改的官方 Antigravity CLI（`agy acp --stdio`）**。
>
> `agyd` is an unofficial, **Root-only (`arm64-v8a`, Android 12+)** standalone Android client and Rust daemon that hosts and drives the **unmodified official Antigravity CLI (`agy acp --stdio`)** directly on-device.

---

> **非官方免责声明 / Unofficial Disclaimer**
>
> 本项目与 Google LLC 或 Antigravity 官方无任何关联、背书、授权或赞助关系。所有官方名称与商标均归其各自所有者所有。
> 本项目所说的“脱机”指**脱离电脑、VPS 或远程开发机即可在手机本机独立运行 CLI 守护进程**；模型推理与云端工具能力仍需联网调用官方云端链路。
>
> This project is NOT affiliated with, endorsed by, or sponsored by Google LLC or Antigravity. "Standalone / off-host" means running the CLI daemon locally on your phone without a PC or remote server; model inference still connects to official cloud endpoints.

---

## 定位与要求 / Positioning & Requirements

- **仅限已 Root 设备（Root-Only）**：支持 Magisk、KernelSU、APatch 等标准 Root 管理器；**不提供且不接受**免 Root、PRoot 容器或 Shizuku 兼容层。
- **架构与系统**：仅支持 `arm64-v8a`，Android 12+（`minSdk 31` / `targetSdk 36`）。
- **官方 CLI 依赖**：要求用户自行安装未修改的官方 `agy` **1.5.25 及以上版本**（引导从官方发布清单拉取 Android `arm64` 构建并强制校验官方哈希，或指向本机已有路径）。本仓库**严禁打包、镜像或分发**闭源 `agy` 二进制。
- **本地与远程双模式**：除本机独立运行 `agy` 外，亦支持在统一界面内原生切换并连接桌面端 Antigravity 远程控制会话。

---

## 方案对照 / Comparison

| 维度 / Dimension | `agyd` (Native Root + Rust musl) | PRoot / Termux 容器方案 | 官方 Remote Control |
| :--- | :--- | :--- | :--- |
| 运行位置 / Host | 手机本机独立运行，无需电脑或服务器 | 手机本机运行（用户态容器） | 依赖电脑或远程主机常驻 |
| 权限与隔离 / Privilege & Isolation | `agyd serve` 运行于 UID 0，`agy` 通过 `pre_exec` 降权运行（`shell` 或动态 `stat` Termux 属主）；`SO_PEERCRED` + 本地随机端口 WS + 256-bit Token | 受限于 PRoot ptrace/syscall 开销与文件权限模拟 | 依赖远端主机权限与网络隧道 |
| 性能与体积 / Footprint | 静态编译 Rust `aarch64-unknown-linux-musl` 单二进制，无容器额外 syscall 损耗 | PRoot 文件系统重定向与进程创建开销高 | 本地仅轻量前端，但强依赖远端机器在线 |
| 本机设备操控 / On-Device Control | 原生 Root 驱动一期 CLI 执行器与二期 `app_process` (`helper.dex`)，内置 Fail-Closed 高危拦截 | 缺乏本机系统级 UI/输入控制能力 | 操作目标为远端主机而非手机本身 |
| 适用人群 / Target Users | 拥有已 Root `arm64-v8a` 设备的进阶用户 | 未 Root 设备用户 | 已有常驻 PC / 服务器的桌面工作流用户 |

---

## 设计与界面特性 / UI & Visual Features

- **Miuix 原生质感**：Android 客户端基于 Kotlin + Jetpack Compose，使用 [`compose-miuix-ui/miuix`](https://github.com/compose-miuix-ui/miuix)（`miuix-ui`、`miuix-glass`、`miuix-blur`、`miuix-preference`、`miuix-icons-symbol`、`miuix-nav`），呈现清晰克制的移动端原生交互。
- **局部液态玻璃（Liquid Glass）**：按需在前景交互控件（如底部输入胶囊、悬浮审批条）局部叠加 [`Kyant0/AndroidLiquidGlass`](https://github.com/Kyant0/AndroidLiquidGlass) Backdrop，并提供可调玻璃档位。
- **性能纪律**：严格禁止在同一视觉区域叠加两层背景模糊，严禁给长列表项或折叠卡片套用实时折射着色器，兼顾帧率与续航。

---

## Monorepo 目录结构 / Repository Structure

```text
agyd/
├── daemon/                 # Rust (edition 2024) 静态 musl 单二进制守护进程与 MCP 桥接
├── app/                    # Android 原生客户端 (Kotlin + Jetpack Compose + Miuix)
├── helper/                 # 二期纯 Java app_process 辅助执行器 (helper.dex，占位)
├── protocol/               # daemon IPC 与 MCP 工具 JSON Schema (独立 MIT 许可)
├── module/                 # 可选 Magisk / KernelSU / APatch 开机自启模块模板
├── .github/                # Release CI 工作流与脱敏 Bug 报告模板
├── ASSETS.md               # 品牌名称、图标与定制视觉素材版权声明
├── CONTRIBUTING.md         # 贡献规范与明确拒收的 PR 红线
├── SECURITY.md             # 漏洞上报指南、UID 0 安全边界与日志脱敏规范
├── THIRD_PARTY_NOTICES.md  # 第三方开源组件与许可声明清单
└── justfile                # 本地开发与构建快捷命令
```

---

## 隐私与官方 CLI 数据收集提醒 / Privacy & Official CLI Telemetry Notice

1. **`agyd` 本体零遥测**：`agyd` 守护进程与 Android 客户端不收集、不上传任何用户对话、设备信息、崩溃报告或使用统计；所有会话历史以本机 `agy` 原生落盘记录为单一事实源。
2. **官方 `agy` CLI 数据链路**：`agyd` 仅在本地托管并转发您与未修改官方 `agy` CLI 的交互。官方 `agy` 属于闭源软件，其账号登录、云端推理、日志及遥测/数据收集行为均受 Google / Antigravity 官方服务条款与隐私政策约束，请在使用前自行审阅并在官方 CLI 中确认相关隐私开关。
3. **调试抓包与日志脱敏**：原始协议抓包日志（`acp_wire.log`）默认关闭；如开启调试，请务必在分享或提交 Issue 前彻底清除 Token、`runtime.json`、敏感路径与个人隐私内容（详见 [SECURITY.md](SECURITY.md)）。

---

## 许可证 / Licensing

- **主仓库代码**：[GPL-3.0-only](LICENSE)
- **协议定义（`protocol/`）**：[MIT License](protocol/LICENSE)
- **品牌与定制视觉素材**：受 [ASSETS.md](ASSETS.md) 独立保留版权
- **第三方组件声明**：见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

仓库地址：`https://github.com/COMICFLY/agyd`
