# 准备发行草稿

版本取自 `pom.xml`。准备新版时更新 `CHANGELOG.md`、`docs/RELEASE_NOTES.md` 和适用的迁移记录。发行说明中应列出三个压缩包的完整文件名。

## GitHub Actions

`Prepare release draft` 在 Windows、Linux、macOS 上分别运行 Maven 验证，使用对应的公开 SDK 和同一份已校验的 Temurin JDK 生成各自的应用镜像。每个压缩包先解压，再核对校验文件、Skill、CLI 版本、工具路径和权限定义，启动 HDC 版本检查、签名工具及 GUI 自检。

在 `feat/hapsign-agent-workflow` 分支推送工作流中列出的发行文件变更时触发。工作流进入默认分支后也可从 Actions 手动运行。三个任务通过后，汇总任务生成 `release-manifest.json`、`SHA256SUMS` 和构建来源证明，将五个附件放进以本次提交为目标的草稿。已有同版本发行或草稿时停止，工作流不执行公开发布。

## 本机复核

在目标平台使用 JDK 21 和 Python 3.11+，输出目录须为仓库外的新目录。Windows 使用 `mvnw.cmd`，无桌面的 Linux 构建机可在 Python 命令前加 `xvfb-run -a`。

```sh
./mvnw -B verify
python3 -X utf8 -B scripts/release.py build <输出目录>
```

将同一提交的三个压缩包放在同一个空目录后，使用 `python3 -B scripts/release.py assemble <目录>` 生成清单和校验文件。此步骤只处理本地文件。更多工具链选项见[打包说明](PACKAGING.md)。

## 公开前检查

- Windows x64、Linux x64 和 macOS ARM64 的公开工具链均须通过锁文件校验。
- 记录实际用于 jlink 的 JDK 发行版、版本和架构。
- 保留 runtime legal、licenses/java、licenses/jdk、OpenHarmony NOTICE、libusb 对应源码及工具链来源。
- 在目标平台验证 GUI、授权、签名与安装，区分自动测试和真实账号/设备结果。
- 不发布 Token、用户配置、密钥、Profile、用户 HAP 或运行日志。
- 核对 SHA256SUMS。最终包只包含一份 Java runtime，不含 Python、Qt、Playwright 或 Node.js。

skip-toolchain 镜像仅用于 UI/CLI 自检。macOS 本机 SDK 开发包不等于锁定公开工具链发行包。生成镜像不代表完成平台签名或公证。
