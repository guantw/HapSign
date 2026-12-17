package io.github.guantw.hapsign;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class AppPaths {
    final Map<String, String> environment;
    final String platform;
    final Path application;
    final Path home;

    AppPaths() {
        this(System.getenv(), platformName(), applicationDirectory(), Path.of(System.getProperty("user.home")));
    }

    AppPaths(Map<String, String> environment, String platform, Path application, Path home) {
        this.environment = Map.copyOf(environment);
        this.platform = platform;
        this.application = application.toAbsolutePath().normalize();
        this.home = home;
    }

    static String platformName() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        return os.contains("mac") ? "macos" : os.contains("win") ? "windows" : "linux";
    }

    private static Path applicationDirectory() {
        String configured = System.getProperty("hapsign.home");
        if (configured != null) return Path.of(configured);
        try {
            Path location = Path.of(AppPaths.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isDirectory(location)) return Path.of(System.getProperty("user.dir"));
            Path parent = location.getParent();
            if (parent.getFileName().toString().equals("app")) {
                Path container = parent.getParent();
                return switch (container.getFileName().toString()) {
                    case "Contents" -> container.getParent().getParent();
                    case "lib" -> container.getParent();
                    default -> container;
                };
            }
            return parent;
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException("无法解析应用目录", e);
        }
    }

    String env(String name, String fallback) {
        String value = environment.get(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    Path path(String raw) {
        if (raw.equals("~")) return home;
        if (raw.startsWith("~/") || raw.startsWith("~\\")) return home.resolve(raw.substring(2)).toAbsolutePath().normalize();
        return Path.of(raw).toAbsolutePath().normalize();
    }

    Path override(String name, Path fallback) {
        String value = environment.get(name);
        return value == null || value.isEmpty() ? fallback : path(value);
    }

    Path resources() { return override("HAPSIGN_RESOURCE_DIR", Path.of(System.getProperty("hapsign.resource.dir", application.resolve("resources").toString()))); }
    Path data() { return override("HAPSIGN_DATA_DIR", application); }
    Path config() { return override("HAPSIGN_CONFIG_FILE", application.resolve("hapsign-config.json")); }
    Path output() { return override("HAPSIGN_SIGNED_HAPS_DIR", application.resolve("signed_haps")); }

    Path userData() {
        return switch (platform) {
            case "windows" -> path(env("LOCALAPPDATA", home.resolve("AppData/Local").toString())).resolve("HapSign");
            case "macos" -> home.resolve("Library/Application Support/HapSign");
            default -> path(env("XDG_DATA_HOME", home.resolve(".local/share").toString())).resolve("HapSign");
        };
    }

    Path state(Settings settings) {
        Path selected = switch (settings.signingStorage()) {
            case "appdata" -> userData();
            case "custom" -> settings.customSigningDir().isEmpty() ? application.resolve("signing_files") : path(settings.customSigningDir());
            default -> application.resolve("signing_files");
        };
        if (!env("HAPSIGN_DATA_DIR", "").isEmpty()) selected = data().resolve("signing_files");
        return override("HAPSIGN_SIGNING_DIR", selected);
    }

    String executable(String name) { return name + (platform.equals("windows") ? ".exe" : ""); }

    Path command(String name) {
        for (String directory : env("PATH", "").split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (directory.isEmpty()) continue;
            Path candidate = Path.of(directory).resolve(executable(name));
            if (Files.isRegularFile(candidate) && (platform.equals("windows") || Files.isExecutable(candidate))) return candidate;
        }
        return Path.of(executable(name));
    }

    Path permissionDefinitions() {
        String root = env("OHOS_SDK_HOME", "");
        if (!root.isEmpty()) {
            for (String subdir : List.of("default/openharmony", "openharmony", "")) {
                Path file = path(root).resolve(subdir).resolve("toolchains/lib/PermissionDefinitions.json");
                if (Files.isRegularFile(file)) return file;
            }
        }
        Path adjacent = toolchain().signer().resolveSibling("PermissionDefinitions.json");
        return Files.isRegularFile(adjacent) ? adjacent : null;
    }

    Toolchain toolchain() {
        List<Toolchain> candidates = new ArrayList<>();
        Path portable = resources().resolve("toolchain").resolve(platform);
        Path runtime = portable.resolve(Files.isDirectory(portable.resolve("runtime")) ? "runtime" : "jbr");
        candidates.add(new Toolchain(runtime.resolve("bin/" + executable("java")), runtime.resolve("bin/" + executable("keytool")),
                portable.resolve("lib/hap-sign-tool.jar"), portable.resolve("bin/" + executable("hdc")), "portable"));
        Path runningRuntime = Path.of(System.getProperty("java.home"));
        candidates.add(new Toolchain(runningRuntime.resolve("bin/" + executable("java")), runningRuntime.resolve("bin/" + executable("keytool")),
                portable.resolve("lib/hap-sign-tool.jar"), portable.resolve("bin/" + executable("hdc")), "application runtime"));
        List<Path> homes = new ArrayList<>();
        if (!env("DEVECO_HOME", "").isEmpty()) homes.add(path(env("DEVECO_HOME", "")));
        switch (platform) {
            case "windows" -> {
                homes.add(path(env("ProgramFiles", "C:\\Program Files")).resolve("Huawei/DevEco Studio"));
                homes.add(Path.of("D:\\Program Files\\Huawei\\DevEco Studio"));
            }
            case "macos" -> {
                homes.add(Path.of("/Applications/DevEco-Studio.app/Contents"));
                homes.add(Path.of("/Applications/DevEco Studio.app/Contents"));
            }
            default -> {
                homes.add(Path.of("/opt/DevEco-Studio")); homes.add(Path.of("/opt/Huawei/DevEco-Studio"));
                homes.add(home.resolve("DevEco-Studio")); homes.add(home.resolve("Huawei/DevEco-Studio"));
            }
        }
        for (Path deveco : homes) {
            Path bin = deveco.resolve(platform.equals("macos") ? "jbr/Contents/Home/bin" : "jbr/bin");
            Path tools = deveco.resolve("sdk/default/openharmony/toolchains");
            candidates.add(new Toolchain(bin.resolve(executable("java")), bin.resolve(executable("keytool")),
                    tools.resolve("lib/hap-sign-tool.jar"), tools.resolve(executable("hdc")), "DevEco Studio"));
        }
        Path javaHome = path(env("JAVA_HOME", System.getProperty("java.home")));
        candidates.add(new Toolchain(javaHome.resolve("bin/" + executable("java")), javaHome.resolve("bin/" + executable("keytool")),
                Path.of("hap-sign-tool.jar"), command("hdc"), "JAVA_HOME/PATH"));
        boolean overridden = List.of("HAPSIGN_JAVA", "HAPSIGN_KEYTOOL", "HAPSIGN_HAP_SIGN_TOOL", "HAPSIGN_HDC")
                .stream().anyMatch(name -> !env(name, "").isEmpty());
        List<Toolchain> selected = candidates.stream().map(t -> new Toolchain(override("HAPSIGN_JAVA", t.java()),
                override("HAPSIGN_KEYTOOL", t.keytool()), override("HAPSIGN_HAP_SIGN_TOOL", t.signer()),
                override("HAPSIGN_HDC", t.hdc()), overridden ? "environment overrides" : t.source())).toList();
        return selected.stream().filter(t -> t.missing(true, true).isEmpty()).findFirst().orElseGet(() -> selected.stream()
                .max(Comparator.comparingLong(t -> t.files().stream().filter(Files::isRegularFile).count())).orElseThrow());
    }

    record Toolchain(Path java, Path keytool, Path signer, Path hdc, String source) {
        List<Path> files() { return List.of(java, keytool, signer, hdc); }
        List<String> missing(boolean signing, boolean device) {
            return missing(signing, device, false);
        }
        List<String> missing(boolean signing, boolean device, boolean verify) {
            List<String> problems = new ArrayList<>();
            if (device) check(problems, "HDC", hdc, true);
            if (signing || verify) {
                check(problems, "Java", java, true);
                if (signing) check(problems, "keytool", keytool, true);
                check(problems, "hap-sign-tool.jar", signer, false);
            }
            return problems;
        }
        private void check(List<String> problems, String label, Path path, boolean executable) {
            if (!Files.isRegularFile(path) || (executable && !Files.isExecutable(path))) problems.add(label + ": " + path);
        }
    }
}
