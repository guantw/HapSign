# HapSign 便携应用包

完整解压后启动 `HapSign.app`（macOS）、`HapSign/HapSign.exe`（Windows）或 `HapSign/bin/HapSign`（Linux）。保留完整目录结构；应用和签名工具共用包内 Java runtime，不需要另装 Java、Python、Qt、Node.js 或 DevEco Studio。

根目录的 `hapsign` / `hapsign.cmd` 为 CLI 入口。

使用 Agent 时，可直接让它读取包根目录的 `skills/hapsign-signing/SKILL.md`，并指定同一包的 CLI 路径。也可将整个 `hapsign-signing` 目录复制到 Agent 的技能目录。权限报错时再读 `references/permissions.md`。

`sign`、`install`、`deploy` 可以加 `--agent` 一次完成检查、操作和 SDK 验签，返回精简 JSON。安装需要单独授权。此模式的 `--serial auto` 仅选择唯一已连接的 USB 真机候选。也可以直接指定设备序列号。

```sh
./hapsign sign --agent --hap app.hap --output new.hap
./hapsign install --agent --hap signed.hap --serial auto
./hapsign deploy --agent --hap signed.hap --resign --serial auto --output new.hap
```

### 单步操作

```sh
./hapsign doctor --json
./hapsign inspect --hap app.hap --json
./hapsign sign --hap app.hap --serial <serial> --json
./hapsign inspect --hap app-signed.hap --resign
./hapsign sign --hap app-signed.hap --resign --serial <serial> --output new.hap
./hapsign install --hap app-signed.hap --serial <serial> --json
```

已签名包默认沿用原签名。重签请点“重新签名…”或给 `sign`、`deploy` 加 `--resign`，并确认 `resigned=true`。在“查看权限”里可检查原包与缓存所缺的 ACL。

遇到 `unknown_permissions` 时，按编译 SDK 版本和缺失权限全名查找本机或官方 SDK 的 `PermissionDefinitions.json`。用 `inspect --hap app.hap --definitions FILE --json` 确认 `permissions.missing_definitions` 为空，再给原命令指定同一个文件。无需替换内置工具链。缺少定义不能证明签名服务拒绝了权限。

登录使用本机 Edge / Chrome。缺少兼容浏览器时可使用 `auth --browser external` 手动授权。旧 `playwright` 设置仍能读取，但不携带 Playwright，可选 Chromium 使用 `resources/browser/` 布局。

macOS 的默认数据目录位于 .app 旁；Windows/Linux 位于应用镜像根目录。升级前备份 `hapsign-config.json`、`signing_files/` 和需保留的 `signed_haps/`，或通过 `--state-dir` / `HAPSIGN_SIGNING_DIR` 指向原材料目录。不要混合新旧 JAR 或 runtime 文件。不要分享含账号缓存的目录。

`doctor` 不启动 HDC。设备检测和安装会使用 HDC：已有服务保持原状，仅清理由任务启动且归属未变化的服务。

`SHA256SUMS` 记录应用镜像和 Skill 的文件哈希。应用保留 runtime legal、依赖许可和工具链来源。本机 SDK 开发包不等于锁定公开工具链的发行包。各平台必须分别构建和验证，详细步骤见源码仓库的 `docs/PACKAGING.md`。
