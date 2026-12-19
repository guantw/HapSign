# 发行检查

先运行 Maven verify，再按 PACKAGING.md 准备完整工具链与本机应用镜像。

- Windows x64、Linux x64 和 macOS ARM64 的公开工具链均须通过锁文件校验。
- 记录实际用于 jlink 的 JDK 发行版、版本和架构。
- 保留 runtime legal、licenses/java、licenses/jdk、OpenHarmony NOTICE、libusb 对应源码及工具链来源。
- 在目标平台验证 GUI、授权、签名与安装，区分自动测试和真实账号/设备结果。
- 不发布 Token、用户配置、密钥、Profile、用户 HAP 或运行日志。
- 核对 SHA256SUMS。最终包只包含一份 Java runtime，不含 Python、Qt、Playwright 或 Node.js。

skip-toolchain 镜像仅用于 UI/CLI 自检。macOS 本机 SDK 开发包不等于锁定公开工具链发行包。生成镜像不代表完成平台签名或公证。
