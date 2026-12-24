# agyd 开发与架构硬约束

本项目 `agyd` 是仅限已 Root Android 设备的非官方第三方脱机客户端，用于在手机本机托管并驱动**未修改的官方 Antigravity CLI（`agy acp --stdio`）**。

> **非官方说明：** 本项目与 Google LLC 或 Antigravity 官方无任何关联、背书或赞助关系。“脱机”指脱离电脑/服务器独立运行，模型推理仍联网调用官方云端链路。

---

## 1. 技术栈与目录结构

- **`daemon/`**：Rust（edition 2024），编译为 `aarch64-unknown-linux-musl` 静态单二进制 `agyd`（`+crt-static`、`cargo-zigbuild`），通过子命令承担 `serve`（常驻守护）、`mcp`（stdio MCP 桥接）和可选 `attach`（stdio 管道接入）。
- **`app/`**：Android 原生 Kotlin + Jetpack Compose（`minSdk 31`、`targetSdk 36`、仅 `arm64-v8a`），轻量 MVI 单向数据流 + `StateFlow`，手动 `AppContainer` 注入（**不引入 Hilt / Room**）。
  - UI 采用 `compose-miuix-ui/miuix`（`miuix-ui`、`miuix-glass`、`miuix-blur`、`miuix-preference`、`miuix-icons-symbol`、`miuix-nav`，避免使用已移除的旧图标模块）。
  - 按需局部叠加 `Kyant0/AndroidLiquidGlass` Backdrop（仅用于底部输入胶囊、悬浮审批条等前景控件）。
  - **禁止在同一区域叠加两层背景模糊**；严禁给长列表项或折叠卡片套用实时折射着色器。
- **`helper/`**：二期纯 Java 工程（零 `kotlin-stdlib` 与协程依赖），`d8` 产物 `helper.dex` 通过 `app_process` 常驻；任意反射初始化失败或进程异常退出必须自动无感回退至一期 CLI 执行器。
- **`protocol/`**：daemon IPC、MCP 工具与用量/额度的 JSON Schema 及 NDJSON 约定（独立 MIT 许可）。
- **`module/`**：可选 Magisk / KernelSU / APatch 开机自启模块模板。

---

## 2. 许可证与合规红线（严禁触碰）

- 主仓采用 **`GPL-3.0-only`**，`protocol/` 采用 **`MIT`**，项目名称、Logo、图标与定制视觉素材受 `ASSETS.md` 独立保留版权。
- 不得引入不兼容协议（如 `GPL-2.0-only` 或非 OSI 标准的 `NC` 禁止商用条款）；复用 Apache-2.0 / MIT 代码须登记到 `THIRD_PARTY_NOTICES.md`。
- **严禁打包、镜像、托管或分发闭源 `agy` 二进制**；只能引导用户从官方 `google-antigravity/antigravity-cli` Releases 拉取（强制校验官方 SHA-256）或指定本机已有路径（如 Termux 副本）。
- **严禁实现以下功能：**
  1. OAuth Token 提取或绕过官方登录流程；
  2. 对官方 `agy` 二进制打补丁、逆向注入或 Hook；
  3. 将 `agy` 反代为通用模型 HTTP API 网关；
  4. 多账号轮换、并发号池、账号共享或计费/卡密壳；
  5. 免 Root / PRoot 容器兼容层。
- 最低仅支持 **`agy` 1.5.25 及以上**；不得将官方商标用于非免责语境。

---

## 3. 安全与底层约束

- **双层提权：**
  - `agyd serve` 运行于 **UID 0**。
  - `agy acp --stdio` 必须**降权运行**（默认 `shell` UID 2000；检测到 Termux 目录时通过 `stat` 动态获取属主 UID/GID，禁止硬编码）。
  - Rust 降权必须在**单个 `pre_exec` 闭包**内严格按 `setgroups(0, null)` -> `setresgid` -> `setresuid` 顺序完成，不得混用 `CommandExt::uid` / `gid`。
- **SELinux 双通道 IPC：**
  - `agyd mcp` <-> `agyd serve`：默认使用 `/data/local/tmp/agyd/run/mcp.sock`（可经配置覆盖，父目录 `0o711`，避免破坏 `/data/adb` 的 `0o700` Root 隐藏权限），服务端通过内核 `SO_PEERCRED` 校验 UID 白名单（仅放行 UID 0 与降权目标 UID）。
  - `app` <-> `agyd serve`：使用 `127.0.0.1:0` 随机端口 WebSocket + `/dev/urandom` 生成的 256-bit 随机 Bearer Token；**禁止通过命令行参数传递 Token**；将 `{ port, token, pid, daemon_protocol_version }` 写入 `/data/user/0/<package>/files/.runtime.json.tmp`（`0o600`、`chown` 到 App UID/GID）后**同目录原子 `rename`** 为 `runtime.json`；握手时恒定时间校验 Bearer Token 并校验 `Origin`。
- **会话库防锁死：**
  - `agy` 子进程必须设置 `kill_on_drop(false)` 与独立进程组 `process_group(0)`。
  - 停止守护进程或升级覆盖 `agyd` 前，必须先确认无活跃执行轮次；若需强制中断，先发 `session/cancel` 等待宽限期收敛，超时再向负 PGID 发 `SIGTERM` -> `SIGKILL`。
- **环境与路径隔离：**
  - `TMPDIR` 必须与会话 `work_dir` 严格分离（重合时拒绝启动）。
  - 启动 `agy` 使用 `env_clear()`，仅注入 `HOME`、`TMPDIR`、`LANG=C.UTF-8`、可选 `extra_path` + `/system/bin:/system/xbin`（**禁止透传 Termux `LD_LIBRARY_PATH`**）、可选代理变量（`HTTP_PROXY` / `HTTPS_PROXY` / `ALL_PROXY`）及强制 `NO_PROXY=127.0.0.1,localhost`。
- **ACP 协议兼容：**
  - MCP 静态注册到用户配置（`~/.gemini/config/mcp_config.json` 或 `.agents/mcp_config.json`），**禁止**通过 `session/new` 动态注入 `mcpServers`。
  - JSON-RPC 解码必须宽容，可选原始字段使用 `Option<Box<RawValue>>` 并标注 `#[serde(default)]`。
  - 按行读取强制 **16 MiB 上限**，超限时仅排空当前残行至 `\n`，不得吞掉下一条合法帧。
- **默认安全闭合（Fail-Closed）：**
  - **禁止任何 shell 字符串拼接**，所有系统命令使用参数数组（`Command::new(bin).args(...)`）执行。
  - `acp_wire.log` 原始抓包默认关闭，仅在开发者开关打开时以 `0o600` 写入 `TMPDIR`。
  - 默认模式（`Ask`）与常规自动模式（`Auto`）下，高危包名（银行/支付类 App、密码管理器、Magisk / KernelSU / APatch）与危险 shell 指令（如 `rm -rf /`、`dd of=/dev/block`、`mkfs`、`pm uninstall`、`reboot`）一律在 `agyd serve` 层挂起等待人工确认；审批超时或取消时默认拒绝。
  - 仅允许在单会话内经用户显式高危弹窗二次确认后切换到「全 su 权限（`FullSu`）」模式以自动放行所有权限与 `root_shell` 请求；该模式**绝不作为默认模式**，新建会话或冷启动必须重置回 `Ask`，且底层 `agy` 仍保持降权运行、Root 命令统一经 `agyd serve` 审计执行，Agent 主动提问（`is_question`）仍始终弹窗由人工回答。
- **单一事实源（Single Source of Truth）：**
  - 客户端不自建聊天记录或统计数据库，统一以守护进程事件流和 `agy` 原生的 `session/list` + `transcript_full.jsonl` 为准；`DataStore` 仅存偏好、玻璃档位、代理地址、工作目录与风控配置。

---

## 4. 用量统计与额度查询约束

- **口径分离：** 严禁把「当前上下文窗口占用」与「会话累计 Token」混为一谈。必须区分并独立建模：
  1. `context_window`：当前窗口瞬时填充与上限；
  2. `turn_usage`：单轮 prompt 内聚合所有工具循环 step 的用量（含未缓存输入、缓存读取、缓存写入、输出、思考 token 与 step 计数）；
  3. `session_usage`：会话累计总量、轮次数、缓存命中率及按模型分组小计。
  - 未上报字段保持 `null` 并显示为 `—`，**禁止**用 `0` 填充或自行估算冒充官方值。
- **原生落盘优先：** 历史与持久化 Token 统计直接流式解析 `agy` 原生 `transcript_full.jsonl`（守护进程内存按 `(path, mtime, file_size)` 缓存摘要，避免重复扫描），活跃轮次结合 `acp` 实时帧更新并在轮次结束时以落盘记录对账。
- **合规额度采集：** 仅允许调用未修改的 `agy usage --json`（零对话、零推理消耗），带子进程超时（建议 20 秒）。**严禁**读取本地凭证直接请求未公开私有接口；**严禁**在未确认存在 AI credits 时无条件探测 `/credits`。
- **异常与缓存保护：**
  - 处于 `GEMINI_API_KEY` 认证模式时跳过额度轮询（官方 CLI 会以退出码 `2` 退出，UI 展示无订阅额度提示而非报错）。
  - 忽略早于 2000 年的重置时间戳（未触碰额度池常见 `1970-01-01T00:00:00Z`）。
  - 守护进程对额度结果做 60–120 秒内存 TTL 缓存、并发单飞合并，手动刷新加短防抖（建议 10 秒）。

---

## 5. 工作方式

- 严格按当前阶段目标改动，不提前实现后续阶段模块。
- 修改依赖版本前核对实际可用版本，不臆造版本号或未公开 API。
- 严禁提交 `key.properties`、`*.jks` / `*.keystore`、本地 Token、个人配置或未脱敏的 `acp_wire.log`。
- 每完成一阶段，执行对应构建与检查命令，并如实报告结果、遗留风险与需要真机验证的项。