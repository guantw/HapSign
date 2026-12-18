import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import javax.xml.xpath.XPathFactory;
import org.xml.sax.InputSource;

/** Build a native application image from the Maven output, without Python or PyInstaller. */
class Package {
    public static void main(String[] args) throws Exception {
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--help")) {
                System.out.println("java scripts/Package.java [--build-dir DIR] [--output-dir DIR] [--jdk DIR] (--toolchain DIR | --sdk-toolchains DIR | --skip-toolchain)"); return;
            }
            String name = args[i];
            if (!List.of("--build-dir", "--output-dir", "--jdk", "--toolchain", "--sdk-toolchains", "--skip-toolchain").contains(name)) throw new IllegalArgumentException("Unknown option: " + name);
            if (name.equals("--skip-toolchain")) options.put(name, "true");
            else {
                if (++i >= args.length) throw new IllegalArgumentException("Missing value: " + name);
                options.put(name, args[i]);
            }
        }
        Path repository = Path.of("").toAbsolutePath().normalize();
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String platform = os.contains("mac") ? "macos" : os.contains("win") ? "windows" : "linux";
        String suffix = platform.equals("windows") ? ".exe" : "";
        Path cache = Path.of(System.getProperty("user.home"), ".cache", "hapsign");
        Path build = Path.of(options.getOrDefault("--build-dir", cache.resolve("java-build").toString())).toAbsolutePath().normalize();
        Path output = Path.of(options.getOrDefault("--output-dir", cache.resolve("packages/" + platform + "-" + System.getProperty("os.arch")).toString())).toAbsolutePath().normalize();
        Path jdk = Path.of(options.getOrDefault("--jdk", System.getProperty("java.home"))).toAbsolutePath().normalize();
        if (output.startsWith(repository) || build.startsWith(repository)) throw new IllegalArgumentException("Build and package outputs must be outside the repository");
        if (Files.exists(output)) throw new IllegalArgumentException("Output already exists; choose a new output directory: " + output);
        long toolchainOptions = List.of("--toolchain", "--sdk-toolchains", "--skip-toolchain").stream().filter(options::containsKey).count();
        if (toolchainOptions != 1) throw new IllegalArgumentException("Select exactly one of --toolchain, --sdk-toolchains or --skip-toolchain");
        String version = XPathFactory.newInstance().newXPath().evaluate("/*/*[local-name()='version']",
                new InputSource(repository.resolve("pom.xml").toUri().toString())).strip();
        Path mainJar = build.resolve("hapsign-" + version + ".jar");
        if (!Files.isRegularFile(mainJar)) throw new IOException("Run the Maven package task first. Missing " + mainJar);
        for (String tool : List.of("jlink", "jpackage")) if (!Files.isExecutable(jdk.resolve("bin/" + tool + suffix))) throw new IOException("Missing JDK tool: " + tool);
        Files.createDirectories(output.getParent());
        Path stage = Files.createTempDirectory(output.getParent(), ".hapsign-package-");
        try {
            Path input = stage.resolve("input"); Files.createDirectories(input);
            Files.copy(mainJar, input.resolve("hapsign.jar")); copyTree(build.resolve("lib"), input.resolve("lib"));
            String iconExtension = platform.equals("macos") ? "icns" : platform.equals("windows") ? "ico" : "png";
            Path icon = stage.resolve("hapsign." + iconExtension);
            try (ZipFile jar = new ZipFile(mainJar.toFile()); var source = jar.getInputStream(jar.getEntry("icons/hapsign." + iconExtension))) {
                Files.copy(source, icon);
            }
            for (String name : List.of("LICENSE", "THIRD_PARTY_NOTICES.md", "PORTABLE.md", "PRIVACY.md")) Files.copy(repository.resolve(name), input.resolve(name));
            try (var libraries = Files.list(input.resolve("lib"))) {
                for (Path library : libraries.filter(p -> p.toString().endsWith(".jar")).toList()) {
                    try (ZipFile jar = new ZipFile(library.toFile())) {
                        for (var entry : jar.stream().filter(e -> !e.isDirectory() && e.getName().matches("(?i)(?:.*/)?(?:LICENSE|NOTICE|COPYING|COPYRIGHT)(?:[._-].*)?")).toList()) {
                            Path target = input.resolve("licenses/java").resolve(library.getFileName().toString()).resolve(entry.getName()).normalize();
                            if (!target.startsWith(input.resolve("licenses/java"))) throw new IOException("Invalid license path in JAR");
                            Files.createDirectories(target.getParent());
                            try (var source = jar.getInputStream(entry)) { Files.copy(source, target); }
                        }
                    }
                }
            }
            if (!options.containsKey("--skip-toolchain")) {
                boolean local = options.containsKey("--sdk-toolchains");
                Path source = Path.of(options.get(local ? "--sdk-toolchains" : "--toolchain")).toAbsolutePath().normalize();
                Path target = input.resolve("resources/toolchain/" + platform);
                if (local) {
                    Files.createDirectories(target.resolve("bin")); Files.createDirectories(target.resolve("lib"));
                    Files.copy(source.resolve("hdc" + suffix), target.resolve("bin/hdc" + suffix));
                    Files.copy(source.resolve("lib/hap-sign-tool.jar"), target.resolve("lib/hap-sign-tool.jar"));
                    Files.copy(source.resolve("lib/PermissionDefinitions.json"), target.resolve("lib/PermissionDefinitions.json"));
                    try (var files = Files.list(source)) {
                        for (Path library : files.filter(p -> p.getFileName().toString().startsWith("libusb") && Files.isRegularFile(p)).toList())
                            Files.copy(library, target.resolve("bin").resolve(library.getFileName()));
                    }
                    for (String name : List.of("NOTICE.txt", "oh-uni-package.json")) if (Files.isRegularFile(source.resolve(name))) Files.copy(source.resolve(name), target.resolve(name));
                    Files.writeString(target.resolve("PROVENANCE.txt"), "Local SDK toolchain; development package, not a locked public-toolchain release.\n");
                } else {
                    if (!Files.isRegularFile(source.resolve("PROVENANCE.txt")) || !Files.isRegularFile(source.resolve("toolchain.lock.json")))
                        throw new IOException("Prepared toolchain must include provenance and lock file");
                    try (var files = Files.list(source)) {
                        for (Path item : files.filter(p -> !List.of("runtime", "jbr").contains(p.getFileName().toString())).toList()) copyTree(item, target.resolve(item.getFileName()));
                    }
                }
                if (!Files.isRegularFile(target.resolve("bin/hdc" + suffix)) || !Files.isRegularFile(target.resolve("lib/hap-sign-tool.jar"))) throw new IOException("Incomplete toolchain");
                if (!Files.isRegularFile(target.resolve("lib/PermissionDefinitions.json")))
                    throw new IOException("Missing lib/PermissionDefinitions.json. Prepare the SDK toolchain again.");
            }
            Path runtime = stage.resolve("runtime");
            run(List.of(jdk.resolve("bin/jlink" + suffix).toString(), "--add-modules", "java.base,java.compiler,java.desktop,java.logging,java.management,java.naming,java.net.http,java.rmi,java.scripting,java.sql,jdk.crypto.ec,jdk.httpserver,jdk.unsupported,jdk.charsets",
                    "--strip-debug", "--no-man-pages", "--no-header-files", "--compress=zip-6", "--output", runtime.toString()));
            Path licenses = input.resolve("licenses/jdk"); Files.createDirectories(licenses);
            for (String name : List.of("NOTICE", "LICENSE", "ADDITIONAL_LICENSE_INFO", "ASSEMBLY_EXCEPTION", "release"))
                if (Files.isRegularFile(jdk.resolve(name))) Files.copy(jdk.resolve(name), licenses.resolve(name));
            Path images = stage.resolve("image");
            List<String> packageCommand = new ArrayList<>(List.of(jdk.resolve("bin/jpackage" + suffix).toString(), "--type", "app-image", "--name", "HapSign", "--input", input.toString(),
                    "--main-jar", "hapsign.jar", "--main-class", "io.github.guantw.hapsign.Main", "--runtime-image", runtime.toString(), "--dest", images.toString(),
                    "--app-version", platform.equals("macos") && version.startsWith("0.") ? "1" : version, "--vendor", "HapSign", "--icon", icon.toString(), "--java-options", "-Dhapsign.resource.dir=$APPDIR/resources"));
            if (platform.equals("macos")) {
                // jpackage requires a positive build number even for 0.x marketing versions.
                Path resourceDirectory = stage.resolve("macos-resources"); Files.createDirectories(resourceDirectory);
                try (ZipFile module = new ZipFile(jdk.resolve("jmods/jdk.jpackage.jmod").toFile());
                     var template = module.getInputStream(module.getEntry("classes/jdk/jpackage/internal/resources/Info-lite.plist.template"))) {
                    Files.writeString(resourceDirectory.resolve("Info.plist"), new String(template.readAllBytes(), StandardCharsets.UTF_8).replace("DEPLOY_BUNDLE_SHORT_VERSION", version));
                }
                packageCommand.addAll(List.of("--resource-dir", resourceDirectory.toString(), "--mac-package-identifier", "io.github.guantw.hapsign"));
            }
            run(packageCommand);
            Path app = images.resolve(platform.equals("macos") ? "HapSign.app" : "HapSign");
            String jarDirectory = platform.equals("macos") ? "HapSign.app/Contents/app" : platform.equals("windows") ? "HapSign/app" : "HapSign/lib/app";
            String runtimeDirectory = platform.equals("macos") ? "HapSign.app/Contents/runtime/Contents/Home" : platform.equals("windows") ? "HapSign/runtime" : "HapSign/lib/runtime";
            if (platform.equals("windows")) {
                Files.writeString(images.resolve("hapsign.cmd"), "@echo off\r\n\"%~dp0" + runtimeDirectory.replace('/', '\\') + "\\bin\\java.exe\" \"-Dhapsign.home=%~dp0HapSign\" \"-Dhapsign.resource.dir=%~dp0" + jarDirectory.replace('/', '\\') + "\\resources\" -jar \"%~dp0" + jarDirectory.replace('/', '\\') + "\\hapsign.jar\" %*\r\nexit /b %errorlevel%\r\n");
            } else {
                Path launcher = images.resolve("hapsign");
                String home = platform.equals("macos") ? "$ROOT" : "$ROOT/HapSign";
                Files.writeString(launcher, "#!/bin/sh\nROOT=$(CDPATH= cd -- \"$(dirname -- \"$0\")\" && pwd)\nexec \"$ROOT/" + runtimeDirectory + "/bin/java\" \"-Dhapsign.home=" + home + "\" \"-Dhapsign.resource.dir=$ROOT/" + jarDirectory + "/resources\" -jar \"$ROOT/" + jarDirectory + "/hapsign.jar\" \"$@\"\n");
                launcher.toFile().setExecutable(true, false);
            }
            Files.copy(repository.resolve("PORTABLE.md"), images.resolve("PORTABLE.md"));
            Path skill = Path.of("skills", "hapsign-signing");
            for (String name : List.of("SKILL.md", "agents/openai.yaml", "references/permissions.md", "references/recovery.md")) {
                Path file = skill.resolve(name);
                copyTree(repository.resolve(".agents").resolve(file), images.resolve(file));
            }
            StringBuilder sums = new StringBuilder();
            try (var appFiles = Files.walk(app); var skillFiles = Files.walk(images.resolve(skill))) {
                var files = Stream.concat(appFiles, skillFiles);
                for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    try (var stream = Files.newInputStream(file)) { byte[] buffer = new byte[1024 * 1024]; int count; while ((count = stream.read(buffer)) != -1) digest.update(buffer, 0, count); }
                    sums.append(HexFormat.of().formatHex(digest.digest())).append("  ").append(images.relativize(file)).append('\n');
                }
            }
            Files.writeString(images.resolve("SHA256SUMS"), sums.toString(), StandardCharsets.UTF_8);
            Files.move(images, output, StandardCopyOption.ATOMIC_MOVE);
            System.out.println("Application image: " + output);
        } finally {
            try (var files = Files.walk(stage)) { for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); }
        }
    }

    private static void copyTree(Path source, Path target) throws IOException {
        if (Files.isRegularFile(source)) { Files.createDirectories(target.getParent()); Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES); return; }
        try (var files = Files.walk(source)) {
            for (Path path : files.toList()) {
                Path destination = target.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(destination);
                else Files.copy(path, destination, StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    private static void run(List<String> command) throws Exception {
        System.out.println("Running " + Path.of(command.getFirst()).getFileName());
        int code = new ProcessBuilder(command).inheritIO().start().waitFor();
        if (code != 0) throw new IOException("Build tool failed: " + command.getFirst() + " (" + code + ")");
    }
}
