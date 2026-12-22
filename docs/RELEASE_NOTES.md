## Download and launch

Download the archive for your platform and extract it to a writable folder. Each archive includes the desktop app, CLI, a Java 21 runtime, HDC, the HAP signing tool, SDK permission definitions and the Agent Skill.

| Platform | Download | Desktop app | CLI |
| --- | --- | --- | --- |
| Windows x64 | [`HapSign-v0.4.0-windows-x64.zip`](https://github.com/guantw/HapSign/releases/download/v0.4.0/HapSign-v0.4.0-windows-x64.zip) | `HapSign\HapSign.exe` | `.\hapsign.cmd` |
| macOS Apple Silicon | [`HapSign-v0.4.0-macos-arm64.zip`](https://github.com/guantw/HapSign/releases/download/v0.4.0/HapSign-v0.4.0-macos-arm64.zip) | `HapSign.app` | `./hapsign` |
| Linux x64 | [`HapSign-v0.4.0-linux-x64.tar.gz`](https://github.com/guantw/HapSign/releases/download/v0.4.0/HapSign-v0.4.0-linux-x64.tar.gz) | `HapSign/bin/HapSign` | `./hapsign` |

On Linux, extract the archive on a case-sensitive file system. Keep the `HapSign/` directory and the `hapsign` launcher side by side.

## What's new

**HapSign no longer deletes existing debug certificates.** In 0.3.0, signing a second app for the same team could cause a name conflict or delete a certificate used by the first app. We recommend upgrading before signing another app.

- **Keep the same signing identity.** HapSign reuses the certificate and key previously selected for each bundle. A change of device or permissions can trigger a profile update without replacing the certificate. A certificate nearing expiry stays in use while valid.
- **Share certificates across apps.** A new app can reuse a team certificate when the same signing directory contains its matching private key. If several certificates qualify, choose one. Each app gets its own profile.
- **Check the quota before applying.** The desktop app and CLI show the team, certificates, local key availability and slots used. Creating a certificate or switching an existing app to another certificate requires confirmation. If the query fails, HapSign stops before applying.

## Upgrading from 0.3.0

1. Run `doctor --json` in the old installation and back up the entire `paths.state_dir` directory. If you extract the new version elsewhere, select the original signing directory in Settings or pass `--state-dir`. Multiple apps can reference the same key, including keys stored in an older app's directory.
2. Update scripts that use `--refresh-token` or `--refresh-signing`. The first requests a new login. The second requests a fresh profile. Neither grants permission to create or switch certificates.
3. If the CLI needs a decision, it exits with code 1. Check `error.type` and `error.certificates` in the `--json` or `--agent` response. After confirmation, retry with `--certificate-id ID` to select a certificate or `--create-certificate TEAM_ID` to approve one new certificate. Keep this approval out of default arguments.
4. If you installed the Agent Skill separately, update it from `skills/hapsign-signing/`. Run `doctor --json` to check that `features` includes `certificate_selection`.

## Managing debug certificates

If all three slots are in use, try restoring the original signing materials. You can review the certificates in the [HarmonyOS Developer Center](https://developer.huawei.com/consumer/cn/hdc-console) under **开发者管理 → ID、证书和Profile → 证书**. Revoking a certificate invalidates its associated profiles. Check which apps depend on it first.

## Usage and platform support

Use HapSign only for authorized debug signing. Complete the first sign-in in a browser and authorize USB debugging to connect a physical device. The Linux build is based on Ubuntu 22.04. The macOS build supports Apple Silicon only.

Use [SHA256SUMS](https://github.com/guantw/HapSign/releases/download/v0.4.0/SHA256SUMS) to verify the download. The [release manifest](https://github.com/guantw/HapSign/releases/download/v0.4.0/release-manifest.json) lists the source commit and toolchain versions. The apps are not signed with a trusted publisher certificate, and the macOS app is not notarized. Follow your system's security policies.

---

## 下载与启动

下载对应平台的压缩包，完整解压到可写目录。每个包都包含桌面版、CLI、Java 21 运行环境、HDC、HAP 签名工具、SDK 权限定义和 Agent Skill。

| 平台 | 下载 | 图形界面 | 命令行 |
| --- | --- | --- | --- |
| Windows x64 | [`HapSign-v0.4.0-windows-x64.zip`](https://github.com/guantw/HapSign/releases/download/v0.4.0/HapSign-v0.4.0-windows-x64.zip) | `HapSign\HapSign.exe` | `.\hapsign.cmd` |
| macOS Apple Silicon | [`HapSign-v0.4.0-macos-arm64.zip`](https://github.com/guantw/HapSign/releases/download/v0.4.0/HapSign-v0.4.0-macos-arm64.zip) | `HapSign.app` | `./hapsign` |
| Linux x64 | [`HapSign-v0.4.0-linux-x64.tar.gz`](https://github.com/guantw/HapSign/releases/download/v0.4.0/HapSign-v0.4.0-linux-x64.tar.gz) | `HapSign/bin/HapSign` | `./hapsign` |

Linux 请在区分大小写的文件系统上解压，保留同级的 `HapSign/` 目录和 `hapsign` 启动脚本。

## 主要变化

**HapSign 不再删除已有调试证书。** 在 0.3.0 中，为同一团队的第二个应用签名时，可能遇到证书重名，或误删第一个应用仍在使用的证书。建议在为新应用签名前升级。

- **同一应用沿用原证书。** HapSign 按包名记住上次选用的证书和密钥。更换调试设备或补充权限时可单独更新 Profile。证书临期会提醒，在有效期内继续使用。
- **多个应用共享证书。** 新应用可复用同一签名目录下有匹配私钥的团队证书。多张证书可用时由用户选择，每个应用单独申请 Profile。
- **申请前核对名额。** 桌面版和 CLI 会展示团队、证书列表、本机私钥可用性及名额使用情况。新增证书或为已有应用切换证书需要确认。查询失败时停止申请。

## 从 0.3.0 升级

1. 在旧版运行 `doctor --json`，备份 `paths.state_dir` 指向的完整目录。若解压到新位置，请在设置里选择原签名目录，或传入 `--state-dir`。多个应用可能共用一份密钥，包括保存在旧应用目录里的密钥。
2. 检查使用刷新参数的脚本。`--refresh-token` 仅要求重新登录，`--refresh-signing` 要求更新 Profile。两个参数都不授权新增或切换证书。
3. 需要用户决定时，CLI 以退出码 1 结束。使用 `--json` 或 `--agent` 时可查看 `error.type` 和 `error.certificates`。用户确认后，在原命令中追加 `--certificate-id ID` 选择已有证书，或追加 `--create-certificate TEAM_ID` 同意新增一张证书。请勿把新增授权写入默认参数。
4. 单独安装过 Agent Skill 的用户请从包内 `skills/hapsign-signing/` 同步更新。运行 `doctor --json`，可在 `features` 中确认新版支持 `certificate_selection`。

## 管理调试证书

如果 3 个名额都已用完，可先尝试找回原签名材料。也可登录 [HarmonyOS 开发者中心](https://developer.huawei.com/consumer/cn/hdc-console)，依次选择「开发者管理」→「ID、证书和Profile」→「证书」。废除证书会使关联的 Profile 失效，请先确认哪些应用仍在使用该证书。

## 使用范围

用于已获授权的 HAP 调试签名。首次登录需要在浏览器中完成授权，连接真机需要授权 USB 调试。Linux 构建基于 Ubuntu 22.04，macOS 包仅适用于 Apple Silicon。

下载后可用 [SHA256SUMS](https://github.com/guantw/HapSign/releases/download/v0.4.0/SHA256SUMS) 校验文件，[发布清单](https://github.com/guantw/HapSign/releases/download/v0.4.0/release-manifest.json) 提供来源提交和工具链版本。应用未使用受信任的发布者证书签名，macOS 包未经公证。请遵循所在环境的系统安全策略。
