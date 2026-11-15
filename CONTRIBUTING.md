# Contributing

使用本机 JDK 21 和仓库 Maven Wrapper，无需安装全局 Maven：

```sh
./mvnw verify
./mvnw package
```

Windows 对应 `mvnw.cmd`。编译缓存默认位于 `~/.cache/hapsign/java-build`；多个检出并行构建时，为每个检出指定独立的 `-Dhapsign.buildDirectory`。

Java 测试位于 `src/test/java/`，使用临时文件和 loopback 服务，不需要真实账号或设备。修改 UI 后使用应用的 `--smoke-test` 验证窗口；修改打包逻辑后按 [PACKAGING.md](docs/PACKAGING.md) 验证应用镜像。

可选公开工具链下载脚本仍使用 Python 3.11+ 标准库。修改该脚本时运行已有测试：

```sh
python3 -m pip install -r requirements-dev.txt
python3 -m pytest tests/test_prepare_toolchain.py
```

保持改动聚焦，不提交账号缓存、密钥、Profile、HAP、日志或工具链二进制。真实账号和设备操作须单独授权；本机自动测试不能冒充其他平台或真实签名安装验证。
