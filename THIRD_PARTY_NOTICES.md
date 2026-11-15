# Third-party notices

HapSign 源码使用 MIT License。以下独立组件保留各自许可，不因与 HapSign 一起打包而改用 MIT。

## Java 应用依赖

| 组件 | 用途 | 许可 |
| --- | --- | --- |
| FlatLaf 3.8 | Swing 外观 | Apache-2.0 |
| Gson 2.13.2 | JSON | Apache-2.0 |
| picocli 4.7.7 | CLI 参数解析 | Apache-2.0 |
| JNA / JNA Platform 5.17.0 | Windows DPAPI | LGPL-2.1-or-later OR Apache-2.0 |
| Bouncy Castle PKIX / provider / utilities 1.87 | 读取 CMS Profile 的有效期 | MIT |
| Error Prone annotations 2.41.0 | Gson 传递注解依赖 | Apache-2.0 |

构建依赖还包括 Maven Wrapper 和 JUnit；它们不进入运行时依赖目录。打包器会把运行时 JAR 内随附的 LICENSE、NOTICE、COPYING 等文件复制到应用 licenses/java/，并保留原 JAR。Java 版不再分发 Python、Qt、PySide6、PyInstaller 或 Playwright。

## Java runtime 与签名工具

- Java / keytool：使用构建时所选 JDK，经 jlink 生成。保留 runtime 的 legal/，以及 licenses/jdk/ 中的发行版许可证和 release 文件。OpenJDK 的主体许可为 GPL-2.0 WITH Classpath-exception-2.0，模块内其他声明仍适用。
- HDC / hap-sign-tool：保留 SDK NOTICE 和工具自带许可；公开工具链的来源及固定哈希见 toolchain.lock.json。
- libusb_shared：保留对应 LGPL 声明及 prepared 工具链 licenses/libusb-source/ 下的源码、补丁与构建配置。
- 可选 Chromium：必须保留所提供浏览器的完整运行文件、许可证和第三方声明；默认包不携带浏览器。

prepared 工具链中的旧 runtime 不进入最终包。最终 runtime 由本次 --jdk 生成，其来源不能仅依据 prepared 目录的历史 JDK 记录判断。本机 SDK 开发包会标记为本机来源，不等于通过锁文件校验的公开发行包。

HapSign 的 MIT 许可只覆盖项目自身代码。详细发行检查见 docs/OPEN_SOURCE_RELEASE.md。HarmonyOS、OpenHarmony、HUAWEI、DevEco Studio、Java、Chromium、Microsoft Edge、Google Chrome 等名称属于各自权利人；兼容性描述不表示隶属或背书。
