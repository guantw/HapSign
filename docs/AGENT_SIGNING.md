# HapSign Agent 签名协议

本文描述 agent 如何在 Windows、Linux 和 macOS 上半自动完成 HAP 调试签名。账号
密码、验证码和二次验证始终由用户在浏览器中完成；agent 不需要也不应读取这些信息。
Java 应用包使用根目录的 `hapsign.cmd`（Windows）或 `./hapsign`（Linux/macOS）。
源码构建后可用 `java -jar <build-dir>/hapsign-0.4.0.jar`，其余参数和结果相同。

## 常用任务只执行一条命令

仅检查时用 `inspect --hap app.hap --json`。已获授权的操作按需选一条，使用绝对路径和未占用的输出文件。

```sh
hapsign sign --agent --hap input.hap --output new.hap
hapsign sign --agent --hap signed.hap --resign --serial auto --output new.hap
hapsign install --agent --hap signed.hap --serial auto
hapsign deploy --agent --hap input.hap --serial auto --output new.hap
hapsign deploy --agent --hap signed.hap --resign --serial auto --output new.hap
```

仅签名用 `sign`，仅安装用 `install`。只有同时得到签名和安装授权才用 `deploy`。签过名的输入默认保留原签名，明确授权重签时给 `sign` 或 `deploy` 加 `--resign`。优先传用户指定的 serial。显式 `--serial auto` 只在 `--agent` 下选择唯一已连接 USB 真机候选，后续步骤固定该 serial。仅签名省略设备时可离线复用缓存，也可指定可信 `--device-udid`。

`--agent` 默认输出 JSON，按需检查工具、缓存迁移、SDK 权限定义、Profile 授权和设备。复用原签名时检查输入，新签或重签时检查待发布的文件。SDK `verify-app` 通过且导出的 Profile 与包内一致才继续。安装后还会用同一 HDC 会话检查包名。无需先跑下方单步命令，成功后也无需重复检查。保留用户在浏览器中授权的步骤。stderr 默认只输出警告、错误和 `HAPSIGN_EVENT=` JSON 事件。事件的 `method=browser` 表示等待桌面登录，远程登录方法见下文。

退出码 0 且 `ok=true`、`verified=true` 表示本次文件通过检查。重签必须确认 `resigned=true`，原样安装必须保留指定文件。读取 `signed_hap`、`input_signed`、`apl`、`acl_count` 和 `profile_renewed`。需要 system_basic 时同时检查实际等级及 `capability_fallback`。安装还要确认 `installed=true`，该结果不代表启动成功。

失败时按 `error.type` 和 `error.message` 处理。Agent 检查发现可定位的问题时会给出
`error.next_action` 和 `error.retryable`。只有 `retryable=true` 且按提示修正了输入或工具后，
才可在原授权范围内重试。遇到 `false` 或没有该字段时先诊断，不自动重复原命令。

| 类型 | 处理 |
| --- | --- |
| `missing_tools` | 查看 `error.problems`，必要时运行 `doctor --json` 定位工具 |
| `device_required` / `device_selection_required` | 指定授权目标，自动选择失败时从 `error.serials` 核对候选 |
| `device_mismatch` / `invalid_profile` / `profile_permissions` | 原签名不适用，核对目标、包名和 ACL 差异，未授权时不得自行重签 |
| `unknown_permissions` | 按 `error.compile_sdk_version` 和 `error.permissions` [查找匹配的权限定义](#查找匹配的权限定义) |
| `ungrantable_permissions` | `error.apl` 下不允许通过 ACL 跨级申请所列权限，先核对应用等级和 SDK 定义 |
| `profile_request_rejected` | 服务端返回非零 `error.service_code`。对照 `requested_acls` 和 `mentioned_permissions`，服务端提到某权限并不能证明该权限被拒 |
| `profile_acl_missing` | 下载的 Profile 未覆盖 `missing_acls`，尚未签名。核对 `requested_acls`、实际 `apl` 和 SDK 定义，保留原材料 |
| `migration_required` | 读取 `error.migration_warnings`，按下文的迁移流程处理 |
| `certificate_selection_required` / `certificate_change_required` | 展示可复用证书。改用其他密钥可能无法覆盖安装，用户确认后追加 `--certificate-id ID` |
| `certificate_creation_required` | 说明申请将占用一个名额，用户同意本次新增后才可追加 `--create-certificate TEAM_ID` |
| `certificate_quota_exhausted` | 找回匹配的密钥和原签名材料，或请用户在官网处理闲置证书 |
| `certificate_query_failed` / `certificate_creation_failed` | 核对账号、团队和网络，查询失败时名额未知。申请结果不明时先检查官网，避免重复申请 |
| `verification_failed` | SDK 验签或 Profile 比对未通过，未发布、未安装 |
| `install_failed` | 查看安装错误。若涉及权限，先核对该产物的权限声明、实际 APL 和 ACL。解决后若文件仍适用，只用 `install --agent` 安装 `error.signed_hap` |
| `install_unconfirmed` | HDC 返回成功，包名未确认。先核对设备状态，避免重复安装 |

遇到权限错误时可按现象查阅[权限排障指引](../.agents/skills/hapsign-signing/references/permissions.md)。
HDC 在 `install_failed` 中指明 `PermissionName` 时，`error` 还会给出该权限的证据。

| 字段 | 含义 |
| --- | --- |
| `permission`、`declared_in_hap` | 设备报错的权限名及 HAP 是否声明了它 |
| `sdk_definition_found` | 本次 SDK 权限表是否有可用定义。仅包内定义时为 `false`，未声明或未加载 SDK 表时为 `null` |
| `apl`、`granted_in_profile` | 安装文件的实际 APL 和该权限是否列在 `allowed-acls`。同级权限可能无需 ACL |
| `profile_source`、`profile_reused` | `input` 沿用原签名、`cache` 复用缓存，两者均为 `true`。本次申请或更新为 `service`、`false` |
| `requested_from_service` | 本次申请的 ACL 列表是否包含该权限。未发起申请时为 `null`，无法据此推断历史请求 |

Profile 缺少某项 ACL 不能证明服务端拒绝过该权限。先分清客户端是否申请、服务端是否接受请求、
返回的 Profile 是否覆盖必要权限。`capability_fallback=true` 只表示未取得请求的能力模式。
普通 Profile 也可以申请 SDK 允许跨级授权的权限，没有固定的 ACL 数量。
不要为了修复 ACL 缺项自行切换等级、刷新证书、删除权限或修改签名工具。

不加 `--agent` 仍使用原有流程和输出。旧版 CLI 不认识此参数时可使用以下单步操作。若旧版不支持 `--resign`，优先查找兼容的完整应用包。不要手动剥离签名、反编译启动器或通过去掉检查重试。

## 认证规格边界与验证范围

首次认证以及缓存失效后的重新认证，不支持完全无浏览器的纯命令行闭环。Linux CLI
可以运行在 SSH、CI 或无桌面环境中，但用户必须能在另一台有现代浏览器的电脑上打开
一次性登录地址，并通过同端口 loopback 转发把回调安全送回 CLI。“Linux 主机不需要
桌面”不表示整个认证过程不需要浏览器。已有且仍被服务端接受的 Token 缓存可以直接
复用，此时本次调用不需要打开浏览器。

以下真实登录记录来自 Java 迁移前的实现，不是当前 Java 版本的验收证据：

- Windows 11 专业版 64 位：`auto` 启动隔离 Edge，完成 loopback 回调、Token 换取、
  DPAPI 缓存和缓存复用
- Ubuntu 24.04.4 LTS x86_64（WSL2）：`auto` 调用 Windows 默认浏览器，完成跨 WSL
  loopback 回调、Token 换取、`0o600` 缓存和缓存复用

该结果不覆盖原生 Linux/远程 SSH、macOS、GUI、USB 或完整签名安装链路；未列入不
等同于不支持，但发布前应在目标环境执行相应回归。

## 单步操作与故障诊断

### 1. 诊断运行环境

```bash
hapsign doctor --json
```

标准输出是单个 JSON 文档。需要区分不同安装版本时，读取 `version` 和 `features`。
`agent`、`resign`、`acl_check`、`profile_renewal` 分别表示支持 Agent 模式、显式重签、
ACL 检查和单独更新 Profile。旧版缺少这些字段时，查看实际启动器的子命令
`--help`，不要只比较版本号。工具是否可用另看 `capabilities`。
`capabilities.signing.ok` 表示 Java、keytool 和
hap-sign-tool 可用，`capabilities.device.ok` 表示 HDC 可用；顶层 `ok` 只有两组
都可用时才为 `true`。仅签名且已有缓存 Profile 或显式提供 UDID 时，可以不要求
device capability。

先读取 `paths` 和 `breaking_changes`。`paths.state_dir`、`paths.output_dir` 是本次
实际使用的绝对目录；兼容性变更用稳定 `id` 标识，整改方式见
[迁移指南](MIGRATIONS.md)。

工具发现顺序为：当前平台便携资源、`DEVECO_HOME`/常见 DevEco Studio 目录、
`JAVA_HOME`/`PATH`，最后应用 `HAPSIGN_JAVA`、`HAPSIGN_KEYTOOL`、
`HAPSIGN_HAP_SIGN_TOOL` 和 `HAPSIGN_HDC` 覆盖。

### 2. 只读检查输入

```bash
hapsign inspect --hap app.hap --json
```

对已签名包执行重签前加 `--resign`，以检查重签所用缓存。读取 `permissions` 内的
`requested_permissions`、`required_acls`、`missing_acls`、`unknown_permissions` 和
`ungrantable_permissions`。当 `profile_read` 为 false 时，按目标等级预估，未读取到原包授权。
`cached_profile` 单独报告缓存 Profile 的权限差异。需要切换 SDK 时，在检查和签名时使用相同的
`--definitions <PermissionDefinitions.json>`。

#### 查找匹配的权限定义

1. 遇到 `unknown_permissions`，读取 `error.definitions`、`error.compile_sdk_version` 和 `error.permissions`，
   分别是当前使用的权限表、HAP 声明的编译 SDK 版本和缺少定义的权限名。版本为空时按权限全名查找。
   此时尚未向服务端申请授权。
2. 优先检查本机命令行 SDK、DevEco Studio 和便携工具链。SDK 中的文件通常在
   `default/openharmony/toolchains/lib/PermissionDefinitions.json`，便携包中与 `hap-sign-tool.jar` 同目录。
   同一 API 等级的不同修订版可能包含不同权限。
3. 本机没有合适文件时，按权限全名查询华为开发者文档和官方 SDK 发行资料，核对适用版本、
   `availableLevel` 和 `provisionEnable`。只用公开权限名和版本查询，不上传用户文件或签名信息。
   能取得匹配的官方权限表时，单独使用该文件即可，无需替换内置 SDK。不要根据网页摘要手写权限表。
4. 用 `hapsign inspect --hap INPUT.hap --definitions FILE --json` 只读复核。重签时加 `--resign`。
   原 Profile 已授权的权限可以参与 ACL 分析，因而 `unknown_permissions` 为空时仍可能缺少定义。
   确认 `permissions.missing_definitions` 为空后，给原命令加上同一个 `--definitions FILE`。
   如果仍有缺项，说明查到的版本、缺项和证据，保留原包。

#### 核对缓存和能力模式

如果任务需要 Real Profile/system_basic，检查时就传入 `--enable-capability`，并在后续
`sign`/`deploy` 中保持一致。这样 `migration_warnings` 才能按实际目标模式判断缓存。

成功结果包含绝对 `hap` 路径、`bundle_name`、布尔值 `signed`、`paths` 和
`migration_warnings`，不会登录、连接设备、创建签名材料或修改 HAP。若警告中
`destructive: true` 且 `requires_user_decision: true`，agent 必须先向用户说明影响和
整改选项，不能直接继续签名。

对于 `HAPSIGN-BREAKING-001`，先读取 `reasons`。能力模式不一致时可以让检查和签名
使用与缓存一致的 `--enable-capability` 配置；确实要切换模式时，用户可以备份
`paths.work_dir` 后接受一次性刷新。只有警告同时返回 `migratable: true`，并且用户
确认旧 Profile 类型后，才可执行：

```bash
hapsign migrate-cache --hap app.hap --state-dir /absolute/signing_files \
  --profile-type normal --json
```

Real Profile 使用 `system-basic`。不能从旧元数据可靠推断类型，不得替用户猜测。

### 3. 发起仅签名流程

```bash
hapsign sign \
  --hap app.hap \
  --output artifacts/app-signed.hap \
  --browser auto \
  --json
```

普通日志只写入标准错误，最终标准输出仍是单个 JSON 文档。没有可用 Token 缓存时，
命令会打开浏览器；已有 Token 不按日期主动失效，仅在携带 Token 的 API 请求被服务端
拒绝时尝试刷新。agent 应提示用户在浏览器中完成必要的授权，然后继续等待进程退出。
成功结果的 `signed_hap` 是可交付产物的绝对路径。

Agent 默认使用 `auto`。普通桌面会话会调用受控 Edge/Chrome；SSH、CI 或无桌面 Linux
会话会输出 `auth_required` 交接信息，而不是尝试启动不可见的浏览器。`system_controlled`
可强制使用隔离的临时浏览器上下文；`system` 会复用用户普通默认浏览器 Profile。

交接事件包含一次性 `verification_uri` 和 `callback_port`。`method=ssh_loopback` 或
`loopback_forwarding` 时，Agent 应提示用户保持原命令运行，并在有浏览器的电脑建立
同端口 loopback 转发：

```bash
ssh -N -L 127.0.0.1:<端口>:127.0.0.1:<端口> <同一SSH目标>
```

容器等运行时应使用其等价的私有端口转发能力。然后在建立转发的电脑打开一次性地址。
`--events json` 会把事件以
`HAPSIGN_EVENT=<json>` 写到 stderr；stdout 仍只在命令结束时输出一个 JSON 文档。
不得把登录地址写入持久日志，也不得把回调服务暴露到 `0.0.0.0`。

首次申请调试 Profile 需要设备 UDID。可以连接一台已授权调试设备让 HDC 自动读取，
也可以由调用方提供已核实的值：

```bash
hapsign sign --hap app.hap --device-udid <64位十六进制UDID> \
  --browser auto --json
```

`metadata.json` 中的 `.p12/.cer/.p7b` 完整，且包名、能力模式与已知设备 UDID 匹配时，
HapSign 优先沿用原证书，临期仅返回 `certificate_notice`。Profile 剩余时长不高于总时长的 20% 或少于 24 小时时单独更新。`--refresh-token` 重新登录，`--refresh-signing` 更新 Profile。

需要用户选择时展示 `error.team_name`、`bundle_name`、`used/limit` 和 `certificates` 中的名称、ID、有效期、状态及可用性。提供 [HarmonyOS 开发者中心](https://developer.huawei.com/consumer/cn/hdc-console) → 开发者管理 → ID、证书和Profile → 证书。只有本机私钥与证书匹配时才可复用。请用户自行核实和处理闲置证书，废除后关联 Profile 失效。不要保留新增授权参数。

签名前还会核对实际设备和 ACL，缺少授权时单独申请 Profile。已有签名的输入默认复用原包。
明确要求重签时，在 `sign` 或 `deploy` 加 `--resign`，检查结果的 `resigned` 和 `profile_check`。
`profile_renewed` 表示保留证书、单独更新了 Profile。必要权限无法确认时，不应据此声称可安装。

### 4. 可选安装

安装必须显式传入 HDC serial。未签名输入使用 `deploy`，已经签名的输入可直接使用
`install`：

```bash
hapsign deploy --hap app.hap --serial <serial> --json
hapsign install --hap app-signed.hap --serial <serial> --json
```

## 结果与退出码

- `0`：操作成功；JSON 的 `ok` 为 `true`。
- `1`：诊断不完整或登录/签名/HDC/安装运行失败；JSON 的 `ok` 为 `false`，
  `error` 给出脱敏后的阶段错误。
- `2`：命令行参数组合或输入 HAP 无效。

不带 `--agent` 的单步签名成功结果包含 `command`、`input_hap`、`bundle_name`、`browser_mode`、`paths`、
`signed_hap`、`installed`、`requested_capability_mode`、`capability_mode` 和
`capability_fallback`。请求 Real Profile 时如果 `capability_fallback: true`，HAP 已
完成调试签名，但实际 Profile 仍是 `normal`；agent 必须明确报告能力未满足，不能把它
描述为 system_basic 成功。`inspect` 的 `signed=true` 只表示存在签名块。需要独立验签时使用 SDK
`verify-app`。`--agent` 已包含此检查，成功后无需重复执行。
`inspect` 和 `doctor` 使用各自的只读结果字段。

## 输出安全约定

- `--output` 必须以 `.hap` 结尾，且不能与输入 HAP 是同一路径。
- 指定输出已存在时默认失败；只有明确传入 `--overwrite-output` 才会原子替换。
- 未指定 `--output` 时写入应用目录的 `signed_haps/`，使用 `<输入名>_signed.hap` 命名。
- `--state-dir` 配置 token/签名缓存根目录；`--output-dir` 配置默认产物目录。
  对应环境变量为 `HAPSIGN_SIGNING_DIR` 和 `HAPSIGN_SIGNED_HAPS_DIR`，命令行参数优先。
- `sign` 输入已经签名且未指定 `--resign` 时不重复签名。传入 `--output` 时仍会发布到该路径，否则
  `signed_hap` 指向原输入。
- JSON 和默认日志不会包含 token、密钥库密码或完整账号认证载荷。
- `signing_files/` 包含私钥、证书、Profile 和登录缓存，不应上传、提交或放入不受信任
  的共享目录。

## 授权诊断

- 没有任何 `[callback]`：浏览器没有访问 loopback，检查浏览器模式和本地网络权限。
- `auth_required` 的 `method=ssh_loopback` 或 `loopback_forwarding`：确认本地端口和
  远端回调端口完全相同，并且浏览器运行在建立转发的那台电脑上。
- 收到 POST/GET 但没有“授权回调校验成功”：检查脱敏后的 CSRF 或参数错误。
- 已校验成功：浏览器继续转圈或随后出现 `net::ERR_ABORTED` 通常是回调后关闭页面产生；
  应继续检查 token 交换和后续签名阶段。
- Windows DPAPI 缓存解密失败会自动触发重新登录；Linux/macOS token 缓存是
  权限限制为 `0o600` 的明文文件。不要擅自删除签名材料，也不要把缓存放进共享或
  云同步目录。

CLI 默认把缓存和签名产物绑定到应用目录及其配置，不依赖调用者当前工作目录。诊断旧版
GUI/CLI 时仍应先记录实际可执行文件路径、版本、浏览器模式和日志目录，避免读取错实例。

## Linux 提示

Linux 源码运行既可以使用 DevEco Studio，也可以组合系统 JDK、OpenHarmony SDK 和
显式环境变量。先运行 `hapsign doctor --json`，再用 `hapsign devices list --json`
验证 USB
设备访问；如果普通用户看不到设备，应按所用发行版配置对应 udev 规则后重新插拔并
授权设备。HapSign 的 HDC server 检测在没有 `lsof` 时会回退到 `/proc`。
