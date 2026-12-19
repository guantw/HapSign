# Java 应用打包

Maven 生成应用 JAR 与依赖，`scripts/Package.java` 使用本机 JDK 21 的 jlink / jpackage 生成带 runtime 的应用镜像。应用和签名工具共用一份 Java runtime。

## 本机开发包

```sh
./mvnw package
java scripts/Package.java --sdk-toolchains <SDK的toolchains目录> --output-dir <仓库外的新目录>
```

Windows 使用 `mvnw.cmd`。SDK 目录包含 hdc、配套 libusb、lib/hap-sign-tool.jar、lib/PermissionDefinitions.json 和 NOTICE。完整镜像将权限定义和签名器放在同一目录。旧的 prepared 工具链若缺少该文件，请从已锁定的 SDK 重新准备。本机 SDK 模式保留开发包来源标记，不自动成为公开发行工具链。

默认读取 `~/.cache/hapsign/java-build`，支持 `--build-dir` 和 `--jdk`。输出必须是仓库外的新目录。完成镜像后才发布最终目录，失败清理本次暂存文件。最终包不包含构建用 JDK 或第二份 runtime。

## 公开工具链

现有锁文件支持 Windows x64、Linux x64 和 macOS ARM64。可选下载脚本使用 Python 3.11+ 标准库，Python 不进入应用包：

```sh
python3 scripts/prepare_toolchain.py
java scripts/Package.java --toolchain <准备好的平台工具链目录> --jdk <发行用本机JDK> --output-dir <仓库外的新目录>
```

缓存位于 `~/.cache/hapsign/toolchain-cache`，准备结果位于 `~/.cache/hapsign/toolchain-prepared/<platform>`。已有归档可通过 `--sdk-archive` / `--jdk-archive` 提供，仍需通过锁定校验。

打包器要求 prepared 目录有 PROVENANCE.txt 与 toolchain.lock.json，保留签名器、HDC、NOTICE、libusb 对应源码和来源记录。它忽略 prepared 中的旧 runtime，由本次 --jdk 生成 runtime；必须核对实际 JDK 发行版、版本和架构，不能把 prepared 的 JDK 记录当作本次 runtime 来源。实际 JDK release 与许可保存在应用 licenses/jdk/。

macOS ARM64 使用公开 SDK 的 Darwin ARM64 工具和 Temurin 的 `Contents/Home` 目录。各平台分别构建，不跨平台生成 runtime。手动使用本机 SDK 生成的开发包仍保留开发包来源标记。

`PROVENANCE.txt` 记录打包前的工具链哈希。macOS 的 jpackage 会为嵌入的可执行文件添加临时签名，文件哈希可能随之改变。核验解压后的文件请使用包根目录中的 `SHA256SUMS`。

## 布局

| 平台 | GUI | 应用与资源 | runtime |
| --- | --- | --- | --- |
| macOS | HapSign.app | HapSign.app/Contents/app | HapSign.app/Contents/runtime/Contents/Home |
| Windows | HapSign/HapSign.exe | HapSign/app | HapSign/runtime |
| Linux | HapSign/bin/HapSign | HapSign/lib/app | HapSign/lib/runtime |

包根目录另有 hapsign / hapsign.cmd、PORTABLE.md、SHA256SUMS。应用资源在 resources/toolchain/<platform>，Java 依赖在 lib/。不要只复制启动器。

打包器从仓库 `.agents/skills/hapsign-signing/` 复制 Skill 入口、Agent 配置和排障参考到包根目录的 `skills/hapsign-signing/`，并纳入 `SHA256SUMS`。新增通用参考文件时同步更新 `scripts/Package.java` 中的文件清单。打包不读取个人技能目录。

runtime 保留 Swing、HTTP 客户端、loopback 服务、日志、字符集、EC 加密和签名器所需模块；jlink 去掉调试信息、头文件和手册并压缩资源。

默认不打包 Chromium。可选浏览器的相对资源路径：macOS 为 browser/Chromium.app/Contents/MacOS/Chromium，Windows 为 browser/chrome.exe，Linux 为 browser/chrome。打包器不自动下载浏览器，手动提供时必须保留全部运行文件与许可。

## 验证

```sh
./mvnw verify
java scripts/Package.java --skip-toolchain --output-dir <仓库外的新目录>
<应用包>/hapsign --version
<应用包>/hapsign --smoke-test
```

skip-toolchain 用于 UI/CLI 自检，不能作为完整签名包。带完整工具链时执行 doctor --json，确认工具路径位于镜像内部。

smoke-test 打开主窗口后自动退出。Java 启动参数 `-Dhapsign.screenshot=<PNG路径>` 可保存窗口内容渲染图。真实登录、证书/Profile 申请和设备安装需另外验证；离线测试不能证明远端流程已通过。

CI 在 Windows、macOS、Linux 编译、测试并生成不带工具链的镜像。发布前仍须在各平台验证完整工具链、核对许可及哈希。镜像生成不代表完成平台签名、公证或安装。
