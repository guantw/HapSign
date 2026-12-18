# HapSign

HarmonyOS HAP 调试签名与安装工具，使用 **Java 21 + Swing + FlatLaf**。桌面和 CLI 共用 Java 业务逻辑，发布包携带一份精简 Java runtime，供应用、keytool 和 hap-sign-tool 共用。

运行时不依赖 Python、Qt、Playwright 或 Node.js。设备通信继续使用 HDC；登录优先使用本机 Edge / Chrome，由用户完成账号密码、验证码和二次验证。

## 桌面版

完整解压应用包后启动：

- macOS：`HapSign.app`
- Windows：`HapSign/HapSign.exe`
- Linux：`HapSign/bin/HapSign`

拖入一个 `.hap` 文件，点“查看权限”可核对包内声明、原签名和本机缓存。连接设备并授权 USB 调试后，点“检测设备”可检查原调试 Profile 是否包含该设备。

- 未签名包选择“签名并安装”。
- 已签名包可直接“安装到设备”，也可点“重新签名…”选择“仅重签”或“重签并安装”。多台设备连接时可选择重签目标。“仅重签”会保留原文件、选中新产物，无设备时尝试复用缓存的设备。

## CLI

包根目录提供 `hapsign`（macOS/Linux）或 `hapsign.cmd`（Windows）。

### Agent 一次调用

[hapsign-signing](.agents/skills/hapsign-signing/SKILL.md) 同时提供签名与安装指引。便携包根目录的 `skills/hapsign-signing/` 带有同一份 Skill。按已获授权的任务选一条命令。指定设备时把 `auto` 换成目标序列号。`--output` 使用新文件名。

```sh
# 仅签名，可离线复用已有设备授权
hapsign sign --agent --hap app.hap --output new.hap
# 为连接的设备重签，不安装
hapsign sign --agent --hap signed.hap --resign --serial auto --output new.hap
# 原样安装
hapsign install --agent --hap signed.hap --serial auto
# 签名、验签并安装，已签名输入需重签时加 --resign
hapsign deploy --agent --hap app.hap --serial auto --output new.hap
```

`--agent` 按需检查工具、迁移风险、设备和权限，调用 SDK 验签，安装后确认包名。成功时标准输出只有一条精简 JSON，无需例行调用 `doctor`、`inspect`、`auth` 或 `devices list`。显式 `--serial auto` 在该模式下只选唯一已连接的 USB 真机候选。候选不唯一、权限定义不明或材料需要迁移时，查看 `error.type` 和具体原因。授权事件仍从 stderr 发出。详见 [Agent 调用与恢复](docs/AGENT_SIGNING.md)。

### 单步命令

```sh
hapsign doctor --json
hapsign inspect --hap app.hap --json
hapsign devices list --connected-only --json
hapsign auth status --json
hapsign auth --json
hapsign sign --hap app.hap --serial <serial> --json
hapsign inspect --hap app-signed.hap --resign
hapsign sign --hap app-signed.hap --resign --serial <serial> --output new.hap
hapsign deploy --hap app-signed.hap --resign --serial <serial>
hapsign install --hap app-signed.hap --serial <serial> --json
hapsign deploy --hap app.hap --serial <serial> --json
```

| 命令 | 行为 |
| --- | --- |
| `doctor` | 只读诊断工具链与目录，分别报告签名和设备能力，`--json` 还列出版本及支持的功能 |
| `inspect` | 只读检查包名、签名块、声明权限和 Profile 差异 |
| `auth [login\|status]` | 认证或查看本地缓存，不操作设备 |
| `devices [list]` | 枚举 HDC 目标，支持 `--connected-only` |
| `sign` | 签名但不安装，支持 `--serial` 或 `--device-udid` |
| `install` | 仅安装已签名 HAP，必须指定 `--serial` |
| `deploy` | 签名并安装，必须指定 `--serial` |
| `migrate-cache` | 用户明确旧 Profile 类型后迁移缓存元数据 |

`--json` 的 stdout 只输出一个 JSON 对象，日志和认证事件写入 stderr。退出码为 0 成功、1 操作失败、2 参数或输入无效、130 取消。安装后使用 `bm dump` 确认 bundle，不回读安装包。`inspect` 的 `signed` 仅表示存在签名块。`--agent` 的 `verified` 表示 SDK 验签和 Profile 核对通过，不能保证应用能正常运行。

### 已签名的 HAP 怎么处理

`sign` 和 `deploy` 默认沿用原签名。只有显式加 `--resign` 才会重新签名。指定 `--serial` 可为当前连接的设备签名。`sign` 也可以用 `--device-udid`，省略两者时优先使用可复用缓存的设备。重签不要求刷新证书，`--refresh-signing` 会重新申请签名材料，可能替换同名证书。

1. 工具从 `module.json` 读取声明的权限，按 SDK 的权限等级、是否允许通过 ACL 跨级申请和 Profile 实际 APL 判断哪些需要写入 ACL。系统授权和运行时用户授权仍由系统管理。
2. 权限定义优先用本次选择的文件，其次查找 `OHOS_SDK_HOME` 下的 SDK 和签名器旁的 `PermissionDefinitions.json`。工具会结合包内自定义权限和原 Profile 辅助分析。`--agent` 要求 SDK 或包内定义覆盖所有声明权限。遇到缺项时[查找匹配的权限定义](docs/AGENT_SIGNING.md#查找匹配的权限定义)，在“查看权限”里选择文件，或给 `inspect`、`sign`、`deploy`、`install --agent` 传 `--definitions <文件路径>`。
3. 有效缓存只缺权限时，保留密钥、证书和原 ACL，单独申请调试 Profile。重签更换目标设备时也会尝试复用同一签名身份。更新成功后保留旧 Profile 和元数据备份。签名服务拒绝申请、返回的 Profile 缺少已确认的必要权限或设备不匹配时，会报告原因并停止本次签名。
4. 产物发布前比对内嵌 Profile 和已检查的材料。`install` 只安装指定的已签名文件，不更新签名。

### 签名与缓存

- `--output` 指定精确输出，优先于 `--output-dir`；覆盖已有精确输出须传入 `--overwrite-output`，不能覆盖输入 HAP。
- 签名先写临时文件，成功后发布；失败保留旧产物。默认目录仅清理清单记录的旧 HAP，保留其他文件。
- 签名材料按包名、请求能力模式、有效 UDID 和材料文件复用，不受创建日期或跨日影响。显式 serial 会先读取设备 UDID。
- 分别读取应用签名证书和 Profile 的实际起止时间；任一材料剩余有效期不高于总有效期的 20%，或距离失效不足 24 小时，就重新申请。恰好剩余 24 小时且比例高于 20% 时仍可复用；失效、尚未生效或有效期无法读取的材料不复用。
- `--enable-capability` 尝试 Real Profile；未找到对应 AGC HarmonyOS 应用时回退普通 Test Profile，分别报告请求和实际模式。
- Token 持续复用，服务端拒绝后尝试刷新；`--refresh-token` 重新登录并刷新材料，`--refresh-signing` 仅刷新材料。
- 原有配置、Token、metadata 和产物清单格式继续使用。数据不自动搬迁，可用 `--state-dir`、`--work-dir` 指向原目录。

### 浏览器授权

默认 `auto` 在桌面上使用隔离的受控 Edge / Chrome，并可回退系统浏览器；SSH、CI 和无桌面环境发出外部浏览器交接事件。

```sh
hapsign auth --browser external --callback-port 38125 --events json --json
```

stderr 事件保持 `HAPSIGN_EVENT={...}` 格式，包含一次性地址、loopback 端口和有效期。远程浏览器须通过私有端口转发访问当前主机的 `127.0.0.1`。不要公开回调端口或分享一次性地址。

支持 `auto`、`external`、`system`、`system_controlled`、`bundled`。旧 `playwright` 值保留为内置 Chromium 优先模式的别名，不加载 Playwright。可用 `HAPSIGN_BROWSER_EXECUTABLE` 指定已有浏览器。默认不携带 Chromium。

## 构建

需要本机 JDK 21；仓库包含 Maven Wrapper，无需全局安装 Maven。

```sh
./mvnw verify
./mvnw package
java -jar ~/.cache/hapsign/java-build/hapsign-0.3.0.jar --help
java -jar ~/.cache/hapsign/java-build/hapsign-0.3.0.jar --gui
java scripts/Package.java --sdk-toolchains <SDK的toolchains目录> --output-dir <仓库外的新目录>
```

Windows 使用 `mvnw.cmd`。默认编译缓存为 `~/.cache/hapsign/java-build`，可用 `-Dhapsign.buildDirectory=<目录>` 覆盖。源码运行时可用 `-Dhapsign.home=<项目目录>` 明确数据根目录。

各平台分别使用本机 `jlink` / `jpackage` 构建。可选的 `scripts/prepare_toolchain.py` 只用于维护者下载锁定工具链；它需要 Python，应用和包构建入口不需要。详见 [打包说明](docs/PACKAGING.md)。

## 数据与工具路径

默认配置为应用目录的 `hapsign-config.json`，材料为 `signing_files/`，产物为 `signed_haps/`。macOS 的应用目录指 .app 所在目录；Windows/Linux 为应用镜像根目录。设置支持程序目录、用户数据目录或自定义材料目录。

| 环境变量 | 用途 |
| --- | --- |
| `HAPSIGN_SIGNING_DIR` | 精确覆盖签名材料根目录 |
| `HAPSIGN_DATA_DIR` | 兼容数据根目录，材料位于其 signing_files |
| `HAPSIGN_CONFIG_FILE` / `HAPSIGN_SIGNED_HAPS_DIR` | 配置 / 输出路径 |
| `HAPSIGN_RESOURCE_DIR` | 资源目录 |
| `HAPSIGN_JAVA` / `HAPSIGN_KEYTOOL` | 签名使用的 Java / keytool |
| `HAPSIGN_HAP_SIGN_TOOL` / `HAPSIGN_HDC` | 签名器 / HDC |
| `DEVECO_HOME` / `JAVA_HOME` | 本机工具链发现 |
| `HAPSIGN_KEYSTORE_PASSWORD` | 调试密钥库密码 |
| `HAPSIGN_BROWSER` | CLI 默认浏览器模式 |

Windows Token 使用当前用户 DPAPI；其他平台使用 0600 明文文件。默认日志脱敏，密钥库密码始终隐藏。

本工具用于开发调试，不用于 AppGallery 生产签名。更多内容：[Agent 协议](docs/AGENT_SIGNING.md)、[迁移说明](docs/MIGRATIONS.md)、[贡献指南](CONTRIBUTING.md)、[隐私](PRIVACY.md)、[第三方许可](THIRD_PARTY_NOTICES.md)。
