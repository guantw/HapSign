## 下载与启动

每个平台只需下载一个压缩包，完整解压到可写目录。图形界面和命令行共用一份 Java 21 运行环境，包内带有 HDC、签名工具、SDK 权限定义和 Agent Skill。

| 平台 | 下载 | 图形界面 | 命令行 |
| --- | --- | --- | --- |
| Windows x64 | `HapSign-v0.3.0-windows-x64.zip` | `HapSign\HapSign.exe` | `.\hapsign.cmd` |
| macOS Apple Silicon | `HapSign-v0.3.0-macos-arm64.zip` | `HapSign.app` | `./hapsign` |
| Linux x64 | `HapSign-v0.3.0-linux-x64.tar.gz` | `HapSign/bin/HapSign` | `./hapsign` |

## 主要变化

- **重签已有 HAP**。可选择仅重签、重签后安装，或保留原签名直接安装。命令行重签时显式添加 `--resign`，使用新输出路径。
- **查看权限差异**。对照应用声明、SDK 定义和实际 Profile 检查 ACL。缺少权限时可以保留兼容的密钥和证书，单独申请更新 Profile。材料复用按实际剩余有效期判断。
- **区分签名、验签与安装结果**。`sign`、`install` 和 `deploy` 支持 `--agent`，返回精简 JSON。遇到具名权限安装错误时可核对本次请求、Profile 授权及设备反馈。
- **随包提供操作指引**。Agent 可读取 `skills/hapsign-signing/SKILL.md`，权限排障按需读取。直接使用图形界面或命令行无需 Agent。

## 从 0.2.0-rc.2 升级

1. 先在旧版运行 `doctor --json`，记录 `paths.state_dir`、`paths.output_dir` 并备份签名材料。新版默认使用应用目录，不自动迁移旧数据。用 `--state-dir`、`--output-dir` 指向原路径，或在图形界面设置签名材料目录。
2. 原 `hapsign-cli` 脚本改用表中的入口。用 `doctor --json` 检查版本、功能和路径。不要将新旧运行环境混放。
3. 用 `inspect --hap app.hap --json` 先检查待签名文件。包内的 OpenHarmony API 23 权限表可能缺少新权限，如 `ohos.permission.LOCAL_DEBUG_OTHER_APPS`。遇到 `unknown_permissions` 时，用 `inspect --hap app.hap --definitions FILE --json` 指定匹配的官方 `PermissionDefinitions.json`。确认 `permissions.missing_definitions` 为空后，给原命令加上同一份 `--definitions FILE`。

## 使用范围

用于已获授权的 HAP 调试签名。首次登录需要用户在浏览器中完成授权，默认优先使用 Edge 或 Chrome。连接真机需要 USB 调试授权。Linux 构建基于 Ubuntu 22.04，macOS 包仅适用于 Apple Silicon。

下载后可用 `SHA256SUMS` 核对文件，`release-manifest.json` 提供来源提交和工具链版本。应用未使用受信任的发布者证书签名，macOS 包未经公证。请遵循所在环境的系统安全策略。
