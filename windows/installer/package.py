"""Daily Windows installer package from a JSON configuration.

Usage: python -B windows/installer/package.py config.json <output directory>

The configuration keys are fixed: id, displayName, versionName, buildNumber, downloadPage,
executable, entryFile, icon, banner, publisher, folder, installHint,
uninstallHint, accent, database, runtimeSha256 and runtimeDirectory. Empty
strings denote absent optional values. All file and directory paths are
absolute.
"""
from pathlib import Path
import hashlib
import json
import os
import shutil
import subprocess
import sys
import zipfile
import tempfile
import re

KEYS = (
    "id", "displayName", "versionName", "buildNumber", "downloadPage", "executable",
    "entryFile", "icon", "banner", "publisher", "folder", "installHint",
    "uninstallHint", "accent", "database", "runtimeSha256", "runtimeDirectory",
)
REQUIRED = (
    "id", "displayName", "versionName", "buildNumber", "executable", "entryFile", "icon",
    "publisher", "folder", "runtimeDirectory",
)
DEFAULT_ACCENT = "#027063"
CRT_NAMES = ("MSVCP140.DLL", "VCRUNTIME140.DLL", "VCRUNTIME140_1.DLL")


def csharp(value):
    """Render text as a C# regular string literal without raw newlines."""
    names = {"\\": "\\\\", '"': '\\"', "\n": "\\n", "\r": "\\r", "\t": "\\t", "\0": "\\0"}
    return '"' + "".join(names.get(c, c) for c in value) + '"'


def wide_units(value):
    raw = value.encode("utf-16-le")
    return ", ".join("0x%04X" % int.from_bytes(raw[i:i+2], "little") for i in range(0,len(raw),2))


def sha_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha_file(path):
    with open(path, "rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def validate(raw):
    if not isinstance(raw, dict):
        raise ValueError("config must be a JSON object")
    if set(raw) != set(KEYS):
        unknown = sorted(set(raw) - set(KEYS))
        missing = [key for key in KEYS if key not in raw]
        raise ValueError("config keys mismatch: unknown=%s missing=%s" % (unknown, missing))
    for key in KEYS:
        if key != "buildNumber" and not isinstance(raw[key], str):
            raise ValueError(key + " must be a string")
    for key in REQUIRED:
        if key in ("buildNumber", "id"):
            continue
        if not raw[key].strip():
            raise ValueError(key + " is required")
    build = raw["buildNumber"]
    if isinstance(build, bool) or not isinstance(build, int) or build <= 0 or build > 0x7FFFFFFF:
        raise ValueError("buildNumber must be a positive integer")
    if not re.fullmatch(r"[A-Za-z0-9._+-]{1,64}", raw["versionName"]):
        raise ValueError("invalid versionName")
    identifier = raw["id"]
    if not identifier or not identifier.isascii() or any(
            c not in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.-" for c in identifier):
        raise ValueError("id must be ASCII [A-Za-z0-9_.-]")
    for key in ("displayName", "executable", "folder", "publisher"):
        value = raw[key]
        if any(c in value for c in '<>:"/\\|?*') or value in (".", "..") or value != value.strip():
            raise ValueError(key + " contains invalid characters")
    if not raw["executable"].lower().endswith(".exe"):
        raise ValueError("executable must be a .exe file name")
    for key in ("entryFile", "icon", "banner", "runtimeDirectory"):
        if raw[key] and not Path(raw[key]).is_absolute():
            raise ValueError(key + " must be an absolute path or empty")
    database = raw["database"]
    if database:
        if "\\" in database or database.startswith("/") or any(c in database for c in '<>:|?*'):
            raise ValueError("database must be a relative path with / separators")
        if any(part in ("", ".", "..") for part in database.split("/")):
            raise ValueError("database contains an invalid segment")
    accent = raw["accent"] or DEFAULT_ACCENT
    if len(accent) != 7 or accent[0] != "#" or any(c not in "0123456789abcdefABCDEF" for c in accent[1:]):
        raise ValueError("accent must be #RRGGBB")
    digest = raw["runtimeSha256"]
    if digest and (len(digest) != 64 or any(c not in "0123456789abcdef" for c in digest)):
        raise ValueError("runtimeSha256 must be 64 lowercase hexadecimal characters or empty")
    if raw["downloadPage"] and not raw["downloadPage"].startswith("https://"):
        raise ValueError("downloadPage must be an https URL or empty")


def runtime_files(runtime):
    runtime = Path(runtime)
    if not runtime.is_dir():
        raise FileNotFoundError("runtimeDirectory " + str(runtime))
    rows, seen = [], set()
    for item in sorted(runtime.rglob("*")):
        if item.is_dir() or item.suffix.lower() == ".exe":
            continue
        if item.resolve(strict=True) != item:
            raise ValueError("runtimeDirectory contains a link: " + item.name)
        name = item.relative_to(runtime).as_posix()
        if any(not re.fullmatch(r"[a-zA-Z0-9._+ @()-]+", x) or x.endswith((" ", "."))
               or re.match(r"^(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\.|$)",x,re.I) for x in name.split("/")):
            raise ValueError("unsupported runtime file " + name)
        if name.lower() in seen or name.lower()=="nd-manifest":
            raise ValueError("duplicate runtime file " + name)
        seen.add(name.lower())
        rows.append((name, item))
    return rows


def crt_dlls(work):
    work = Path(work)
    vswhere = Path(os.environ.get("ProgramFiles(x86)", "C:/Program Files (x86)")) / \
        "Microsoft Visual Studio/Installer/vswhere.exe"
    if not vswhere.is_file():
        raise FileNotFoundError("vswhere.exe not found")
    installs = subprocess.check_output(
        [str(vswhere), "-latest", "-products", "*", "-requires",
         "Microsoft.VisualStudio.Component.VC.Tools.x86.x64", "-property", "installationPath", "-utf8"],
        text=True, encoding="utf8").strip().splitlines()
    if not installs:
        raise RuntimeError("Visual Studio C++ tools not found")
    base = Path(installs[0]) / "VC/Redist/MSVC"
    candidates = list(base.glob("*/x64/Microsoft.VC*.CRT"))
    if not candidates:
        raise FileNotFoundError("Visual Studio x64 CRT redistributable not found")
    source = max(candidates, key=lambda p: tuple(int(x) for x in p.parents[1].name.split(".")))
    result = []
    for name in sorted(x.lower() for x in CRT_NAMES):
        item = source / name
        if not item.is_file():
            raise FileNotFoundError("CRT library missing: " + name)
        copy = work / name
        shutil.copyfile(item, copy)
        result.append((name, copy))
    return result


def archive(path, files, entry, manifest):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=2) as bundle:
        bundle.writestr(zipfile.ZipInfo("nd-manifest"), manifest.encode("ascii"))
        bundle.writestr(zipfile.ZipInfo("Player.exe"), entry.read_bytes(), zipfile.ZIP_DEFLATED, compresslevel=2)
        for name, item in files:
            bundle.writestr(zipfile.ZipInfo(name), item.read_bytes(), zipfile.ZIP_DEFLATED, compresslevel=2)
    return path


def manifest_text(config, files, entry):
    lines = ["%s|%d|%s\n" % (config["id"], config["buildNumber"], config["versionName"])]
    for name, item in sorted(files + [("Player.exe", entry)], key=lambda pair: pair[0].lower()):
        lines.append("%s|%s\n" % (sha_bytes(item.read_bytes()), name))
    return "".join(lines)


def branding(config):
    hint = config["installHint"] or ("安装 " + config["displayName"])
    uninstall = config["uninstallHint"]
    return "\n".join([
        "static partial class Preview {",
        "    public const string Name = " + csharp(config["displayName"]) + ";",
        "    public const string Folder = " + csharp(config["folder"]) + ";",
        "    public const string Identity = " + csharp(config["id"]) + ";",
        "    public const string Hint = " + csharp(hint) + ";",
        "    public const string Edition = " + csharp(config["versionName"] + "  ·  Windows x64") + ";",
        "    public const string Launcher = " + csharp(config["executable"]) + ";",
        "    public const string Publisher = " + csharp(config["publisher"]) + ";",
        "    public const string AccentHex = " + csharp(config["accent"] or DEFAULT_ACCENT) + ";",
        "    public const string UninstallHint = " + csharp(uninstall) + ";",
        "    public const string Website = " + csharp(config["downloadPage"]) + ";",
        "    public const string Database = " + csharp(config["database"]) + ";",
        "}",
        "",
    ])


def hashes(manifest, launcher, config):
    return (
        "static class Hashes {\n"
        "    public const int Build = %d;\n"
        "    public const string Version = %s;\n"
        "    public const string Manifest = \"%s\";\n"
        "    public const string Launcher = \"%s\";\n"
        "}\n" % (config["buildNumber"], csharp(config["versionName"]), sha_bytes(manifest.encode("ascii")), launcher))


def brand_header(config):
    return ('#pragma once\nstatic const wchar_t ND_NAME[] = { %s, 0 };\nstatic const int ND_BUILD = %d;\n'
            % (wide_units(config["displayName"]), config["buildNumber"]))


def compile_cs(csc, work, name, *args):
    subprocess.run([str(csc), "/nologo", "/optimize+", "/platform:x64", "/warnaserror+", "/codepage:65001",
                    "/define:DISTRIBUTION", "/target:winexe", "/out:" + name, *args], cwd=work, check=True)


def package(config, destination):
    """Compile the single-version installer into destination and return its path."""
    validate(config)
    out = Path(destination)
    if not out.is_absolute():
        raise ValueError("output must be an absolute path")
    ui = Path(__file__).resolve().parent
    entry = Path(config["entryFile"])
    if not entry.is_file() or entry.is_symlink():
        raise FileNotFoundError("entryFile " + config["entryFile"])
    icon = Path(config["icon"])
    if not icon.is_file() or icon.is_symlink():
        raise FileNotFoundError("icon " + config["icon"])
    banner = Path(config["banner"]) if config["banner"] else None
    if banner is not None and (not banner.is_file() or banner.is_symlink()):
        raise FileNotFoundError("banner " + config["banner"])
    os.makedirs(out, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="nd-package-") as temp:
        work = Path(temp)
        files = runtime_files(config["runtimeDirectory"])
        existing = {name.lower() for name,_ in files}
        files += [(name,path) for name,path in crt_dlls(work) if name not in existing]
        rows = "".join("%s|%s\n" % (sha_file(item), name)
                       for name, item in sorted(files, key=lambda pair: pair[0].lower()) if name.endswith(".dll"))
        if config["runtimeSha256"] and config["runtimeSha256"] != sha_bytes(rows.encode("ascii")):
            raise ValueError("runtimeSha256 does not match the runtime DLL manifest")
        bundle = work / "update.zip"
        manifest = manifest_text(config, files, entry)
        archive(bundle, files, entry, manifest)
        (work / "Product.cs").write_text(branding(config), "utf8")
        (work / "brand.h").write_text(brand_header(config), "utf8")
        system_root = os.environ.get("SystemRoot")
        if not system_root:
            raise RuntimeError("SystemRoot is not set")
        csc = Path(system_root) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
        target = out / (Path(config["executable"]).stem + "-Setup-x64.exe")
        compile_cs(csc, work, "Artwork.exe", "/r:System.Drawing.dll", str(ui / "Artwork.cs"))
        subprocess.run([str(work / "Artwork.exe"), str(icon)], cwd=work, check=True)
        subprocess.run([str(ui / "compile.cmd"), "release"], cwd=work, check=True)
        launcher = work / "launcher.exe"
        if not launcher.is_file():
            raise RuntimeError("compile.cmd did not produce launcher.exe")
        (work / "Hashes.cs").write_text(hashes(manifest, sha_file(launcher), config), "utf8")
        common = ["/win32icon:music.ico", "/win32manifest:" + str(ui / "app.manifest"),
                  "/r:System.IO.Compression.dll", "/r:System.Windows.Forms.dll", "/r:System.Drawing.dll",
                  "Hashes.cs", str(ui / "Shared.cs"), str(ui / "Branding.cs"), str(ui / "Store.cs"),
                  "Product.cs", str(ui / "Maintenance.cs"), str(ui / "UninstallDialog.cs")]
        if banner is not None:
            common.append("/resource:" + str(banner) + ",banner.png")
        compile_cs(csc, work, "Maintenance.exe", *common)
        (work / "InstallHashes.cs").write_text(
            'static class InstallHashes { public const string Helper = "%s"; }\n' % sha_file(work / "Maintenance.exe"),
            "utf8")
        resources = ["/resource:launcher.exe,launcher.exe",
                     "/resource:Maintenance.exe,Maintenance.exe",
                     "/resource:" + str(bundle) + ",base.zip"]
        compile_cs(csc, work, target.name, *common, "/main:Setup", "/r:Microsoft.CSharp.dll", "InstallHashes.cs",
                   str(ui / "Setup.cs"), str(ui / "Install.cs"), *resources)
        shutil.copyfile(work / target.name, target)
        shutil.copyfile(bundle, out / "update.zip")
        return target


def main(argv):
    if len(argv) != 3:
        sys.stderr.write("usage: package.py config.json <output directory>\n")
        return 2
    try:
        with open(argv[1], encoding="utf8") as handle:
            config = json.load(handle)
        target = package(config, argv[2])
    except Exception as error:
        sys.stderr.write("package failed: %s\n" % error)
        return 1
    print(target.name, target.stat().st_size, sha_file(target))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
