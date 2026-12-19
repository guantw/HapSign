"""Build one native archive or assemble the verified archives for a draft release."""

import argparse
import json
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

import prepare_toolchain as tools

ROOT = tools.PROJECT_ROOT
VERSION = ET.parse(ROOT / "pom.xml").findtext("{*}version")
PLATFORMS = json.loads(tools.LOCK_PATH.read_text(encoding="utf-8"))["platforms"]


def product(platform: str) -> str:
    arch = PLATFORMS[platform]["architecture"]
    return f"HapSign-v{VERSION}-{platform}-{arch}"


def check_image(root: Path, platform: str) -> None:
    for line in (root / "SHA256SUMS").read_text(encoding="utf-8").splitlines():
        digest, name = line.split("  ", 1)
        if tools._sha256(root / name) != digest:
            raise RuntimeError(f"Archive checksum mismatch: {name}")
    skill = Path("skills/hapsign-signing")
    for file in (ROOT / ".agents" / skill).rglob("*"):
        if file.is_file() and file.suffix in {".md", ".yaml"}:
            relative = file.relative_to(ROOT / ".agents")
            if (root / relative).read_bytes() != file.read_bytes():
                raise RuntimeError(f"Packaged skill mismatch: {relative}")

    launcher = root / ("hapsign.cmd" if platform == "windows" else "hapsign")
    report = json.loads(subprocess.check_output([launcher, "doctor", "--json"]))
    if not report["ok"] or report["version"] != VERSION or report["platform"] != platform:
        raise RuntimeError("Packaged CLI failed its version or platform check")
    binaries = {k: Path(v["path"]).resolve() for k, v in report["tools"].items()}
    if not all(path.is_relative_to(root.resolve()) for path in binaries.values()):
        raise RuntimeError("Packaged CLI selected an external toolchain")
    definitions = binaries["hap_sign_tool"].with_name("PermissionDefinitions.json")
    if not json.loads(definitions.read_text(encoding="utf-8"))["definePermissions"]:
        raise RuntimeError("Empty SDK permission table")
    subprocess.run([binaries["hdc"], "-v"], check=True, timeout=30)
    subprocess.run([binaries["java"], "-jar", binaries["hap_sign_tool"]], check=True,
                   stdout=subprocess.DEVNULL, timeout=60)
    subprocess.run([launcher, "--smoke-test"], check=True, timeout=60)


def build(output: Path, cache: Path, build_dir: Path) -> None:
    platform = tools._platform_tag()
    name = product(platform)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        stage = Path(temp)
        image = stage / name
        jdk = stage / "jdk"
        prepared = tools.prepare(
            target_platform=platform, cache_dir=cache, output=stage / "tools",
            sdk_archive_override=None, jdk_archive_override=None, force=False, keep_jdk=jdk,
        )
        java = jdk / "bin" / ("java.exe" if platform == "windows" else "java")
        subprocess.run([java, "scripts/Package.java", "--build-dir", build_dir,
                        "--toolchain", prepared, "--jdk", jdk, "--output-dir", image],
                       cwd=ROOT, check=True)

        # Test an extracted copy so GUI logs and settings never enter the archive.
        unpacked = stage / "check"
        if platform == "macos":
            archive = stage / f"{name}.zip"
            subprocess.run(["ditto", "-c", "-k", "--norsrc", "--keepParent", image, archive], check=True)
            subprocess.run(["ditto", "-x", "-k", archive, unpacked], check=True)
            subprocess.run(["codesign", "--verify", "--deep", "--strict", unpacked / name / "HapSign.app"], check=True)
        else:
            fmt = "zip" if platform == "windows" else "gztar"
            archive = Path(shutil.make_archive(str(stage / name), fmt, root_dir=stage, base_dir=name))
            shutil.unpack_archive(archive, unpacked)
        check_image(unpacked / name, platform)
        output.mkdir()
        archive.rename(output / archive.name)


def assemble(directory: Path) -> None:
    notes = (ROOT / "docs/RELEASE_NOTES.md").read_text(encoding="utf-8")
    assets = []
    checksums = []
    for platform, config in PLATFORMS.items():
        ext = ".tar.gz" if platform == "linux" else ".zip"
        path = directory / (product(platform) + ext)
        if path.name not in notes:
            raise RuntimeError(f"Release notes missing {path.name}")
        digest = tools._sha256(path)
        assets.append({
            "name": path.name, "size": path.stat().st_size, "sha256": digest,
            "platform": platform, "architecture": config["architecture"],
            "sdk": config["openharmony"]["version"], "jdk": config["java"]["version"],
        })
        checksums.append(f"{digest}  {path.name}\n")
    if set(p.name for p in directory.iterdir()) != {a["name"] for a in assets}:
        raise RuntimeError("Unexpected files in release inputs")
    manifest = {
        "schema": 1, "release": f"v{VERSION}",
        "source_commit": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
        "toolchain_lock_sha256": tools._sha256(tools.LOCK_PATH),
        "official_binaries_publisher_signed": False, "notarized": False, "assets": assets,
    }
    path = directory / "release-manifest.json"
    path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    checksums.append(f"{tools._sha256(path)}  {path.name}\n")
    (directory / "SHA256SUMS").write_text("".join(checksums), encoding="ascii")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    native = commands.add_parser("build")
    native.add_argument("--cache-dir", type=Path, default=tools.DEFAULT_CACHE_DIR)
    native.add_argument("--build-dir", type=Path, default=Path.home() / ".cache/hapsign/java-build")
    native.add_argument("directory", type=Path, help="New output directory outside the repository")
    commands.add_parser("assemble").add_argument("directory", type=Path, help="Directory containing all native archives")
    args = parser.parse_args()
    directory = args.directory.resolve()
    if directory.is_relative_to(ROOT):
        parser.error("Release outputs must be outside the repository")
    if args.command == "build":
        directory.parent.mkdir(parents=True, exist_ok=True)
        build(directory, args.cache_dir.resolve(), args.build_dir.resolve())
    else:
        assemble(directory)
