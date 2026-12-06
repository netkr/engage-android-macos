"""Build a local Chinese-language game host from Somniel v0.1.7a and the installed SDK.

Run from the existing workspace. Uses the pinned source distribution, and SDL3
and its Android redistributables from the author's hash-checked release APK.

Pass --prod-keys PATH for a private APK with import keys. The default build
contains no keys. Both open the game import screen on first use.
"""
import argparse
import concurrent.futures
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
from urllib.request import urlopen
from zipfile import ZipFile, ZIP_STORED
from xml.etree import ElementTree as ET
from local_workspace import dependency_root
from version import VERSION, VERSION_CODE

CORE = Path(__file__).resolve().parents[1]
sys.path.append(str(CORE / "platform"))
from vulkan_features import prepare_main
from pipeline_mode import prepare_vkr
from texture_upload import prepare_texture_renderer, stage_texture_sources
from adreno650_bloom import prepare_bloom_renderer
from adreno650_blur_blit import prepare_blur_blit
from adreno650_lights import prepare_lights
from trainer.stage_data import stage_trainer_data
from trainer.stage_ui import stage_trainer_ui
TRAINER = CORE / "platform/trainer"
WORK = Path(os.environ.get("ENGAGE_ANDROID_HOST_WORK", CORE / "build/portable-host")).resolve()
INPUTS = CORE / "vendor/inputs"
ROOT = CORE / "vendor/somniel"
MAIN = ROOT / "app/src/main"
CPP = MAIN / "cpp"
TP = ROOT / "third_party"
LOCAL = dependency_root()
TOOLS = LOCAL / ".android-build-tools"
SDK = TOOLS / "platform-35/android-35/android.jar"
BT = TOOLS / "build-tools-35/android-15"
# NDK 预编译工具所在的宿主目录；macOS 的 darwin-x86_64 为通用二进制，Apple Silicon 可直接运行。
HOST = {"win32": "windows-x86_64", "darwin": "darwin-x86_64"}.get(sys.platform, "linux-x86_64")
EXE = ".exe" if os.name == "nt" else ""
NDK = TOOLS / f"android-ndk-r27c/toolchains/llvm/prebuilt/{HOST}"
if "JAVA_HOME" not in os.environ and os.name != "nt":
    raise SystemExit("请设置 JAVA_HOME，指向 JDK 17 或更高版本")
JDK = Path(os.environ.get("JAVA_HOME", "D:/Program Files (x86)/PyCharm/PyCharm 2026.1.4/jbr")) / "bin"
APP = "com.engage.portable"
ABI = "arm64-v8a"
ANDROID = "{http://schemas.android.com/apk/res/android}"


def run(*args):
    subprocess.run(list(map(str, args)), check=True, stdin=subprocess.DEVNULL)


def edit(source, name, before, after):
    data = source.read_text(encoding="utf-8")
    if data.count(before) != 1:
        raise ValueError(f"Unsupported upstream source in {source}")
    path = WORK / name
    path.write_text(data.replace(before, after), encoding="utf-8")
    return path


def build_native(release):
    from portable_clock import stage_clock_sources

    native = WORK / "native"
    native.mkdir(exist_ok=True)
    for name in ("libSDL3.so", "libc++_shared.so", "libxlate.so"):
        (native / name).write_bytes(release.read(f"lib/{ABI}/{name}"))
    cmake = (CPP / "CMakeLists.txt").read_text(encoding="utf-8")
    source_list = cmake.split("add_library(somniel SHARED", 1)[1].split(")", 1)[0].split()
    clock_sources = stage_clock_sources(CPP, WORK)
    texture_sources = stage_texture_sources(CPP, TP, WORK)
    trainer_sources = stage_trainer_data(CPP, WORK)
    replaced = {"debug_socket.c", "gpu_driver.c", "hooks_system.c", "main.c", "nso_loader.c", "game_patches.c", "nvn/vkr.c", "nvn/nvn_api_cmd.c"}
    replaced.update(source.name for source in clock_sources)
    originals = [CPP / s for s in source_list if s not in replaced]
    system = edit(CPP / "hooks_system.c", "hooks_system.c", 'memcpy(&v, "en-US", 5)', 'memcpy(&v, "zh-Hans", 7)')
    main = edit(CPP / "main.c", "main.c", "som_debug_socket_start();", "/* Local offline build. */")
    main.write_text(prepare_main(main.read_text(encoding="utf-8")), encoding="utf-8")
    renderer = WORK / "vkr.c"
    render_source = prepare_texture_renderer(prepare_vkr((CPP / "nvn/vkr.c").read_text(encoding="utf-8")))
    shader_tools = TOOLS / f"android-ndk-r27c/shader-tools/{HOST}"
    render_source = prepare_bloom_renderer(render_source, shader_tools, WORK)
    render_source = prepare_blur_blit(render_source)
    renderer.write_text(prepare_lights(render_source, WORK, shader_tools), encoding="utf-8")
    loader = edit(CPP / "nso_loader.c", "nso_loader.c", "    *out = m;",
                  "    extern void engage_configure_rtld(const NsoModule *module);\n"
                  "    engage_configure_rtld(&m);\n    *out = m;")
    gameplay = edit(CPP / "game_patches.c", "game_patches.c", "static void on_frame(GuestCtx *c) {",
                    '#include "trainer_data.h"\n#include "trainer_sites.h"\n'
                    'static void on_frame(GuestCtx *c) {\n'
                    '    if (engage_trainer_supported()) engage_trainer_event(c, UINT64_C(0x700250d8e0));')
    edit(gameplay, "game_patches.c", "    game_fps60_on = ok;",
         "    game_fps60_on = ok;\n    if (ok) engage_install_trainer(mods, nmods, isl, nisl);")
    game = LOCAL / "Game"
    runtime = game / ".launcher" / (game / "launcher-current.txt").read_text().strip() / "runtime"
    sources = originals + clock_sources + texture_sources + trainer_sources + [
                           gameplay, TRAINER / "trainer_sites.c", TRAINER / "trainer_jni.c",
                           TRAINER / "cheat_gate.c", TRAINER / "cheat_install.c",
                           TRAINER / "cheat_battle.c", TRAINER / "cheat_world.c",
                           system, main, loader, renderer, TP / "volk/volk.c", runtime / "sha256.c",
                           CORE / "platform/portable_clock.c",
                           CORE / "platform/system_driver.c", CORE / "platform/rtld_bind.c"]
    include = LOCAL / "Trainer/build/runtime/deps/include"
    cc = NDK / f"bin/clang{EXE}"
    flags = ["--target=aarch64-linux-android29", f"--sysroot={NDK / 'sysroot'}",
             f"-resource-dir={NDK / 'lib/clang/18'}", "-O2", "-fPIC", "-DVK_NO_PROTOTYPES",
             "-DVK_USE_PLATFORM_ANDROID_KHR", "-I", include, "-I", CPP, "-I", CPP / "nvn", "-I", TP / "volk",
             "-I", CORE / "platform", "-I", WORK, "-I", TRAINER, "-I", WORK / "trainer-data",
             "-I", TP / "astc_decode", "-idirafter", runtime]
    def compile(src):
        obj = native / (src.name + ".o")
        if src.suffix == ".S":
            expanded = WORK / (src.stem + ".s")
            run(cc, *flags, "-fintegrated-cc1", "-E", "-P", src, "-o", expanded)
            run(cc, "-cc1as", "-triple", "aarch64-linux-android29", "-filetype", "obj", expanded, "-o", obj)
        else:
            run(cc, *flags, "-fintegrated-cc1", "-c", src, "-o", obj)
        return obj
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        objects = list(pool.map(compile, sources))
    run(cc, *flags, f"-fuse-ld={NDK / ('bin/ld.lld' + EXE)}", "-shared", "-Wl,--no-undefined",
        "-Wl,-soname,libsomniel.so", "-Wl,-z,max-page-size=16384", "-s", *objects,
        "-L", native, "-lSDL3", "-landroid", "-llog", "-lmediandk", "-laaudio", "-ldl", "-lm", "-o", native / "libsomniel.so")
    return native


def obtain(filename, url, digest):
    cache = INPUTS / "java-notices"
    cache.mkdir(exist_ok=True)
    path = cache / filename
    if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == digest:
        return path
    with urlopen(url, timeout=60) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f"Dependency hash mismatch: {filename}")
    path.write_bytes(data)
    return path


def build_zstd(native):
    """Compile the decode-only C library for the Android ABI, independently of libsomniel."""
    # Decode-only subset, verified against the Git blobs in meta/zstd tag v1.5.7.
    root = CORE / "vendor/zstd-1.5.7"
    inputs = sorted((p for p in root.rglob("*") if p.is_file()),
                    key=lambda p: p.relative_to(root).as_posix())
    manifest = hashlib.sha256()
    for path in inputs:
        data = path.read_bytes().replace(b"\r\n", b"\n")
        name = path.relative_to(root).as_posix()
        manifest.update(f"{hashlib.sha256(data).hexdigest()}  {name}\n".encode())
    if manifest.hexdigest() != "6348b7e04f24560f8e391c82f12866b80ba9c822715f140a5ec1286f2feeeef5":
        raise ValueError("zstd 1.5.7 decoder source hash mismatch")
    sources = [p for p in inputs if p.suffix == ".c"]
    with TemporaryDirectory(dir=WORK) as temp:
        stage = Path(temp)
        cc = NDK / f"bin/clang{EXE}"
        flags = ["--target=aarch64-linux-android29", f"--sysroot={NDK / 'sysroot'}",
                 f"-resource-dir={NDK / 'lib/clang/18'}", "-O2", "-fPIC", "-fvisibility=hidden",
                 "-DZSTD_DISABLE_ASM", "-DZSTD_LEGACY_SUPPORT=0", "-I", root]
        objects = []
        for src in [CORE / "platform/ncz_zstd.c", *sorted(sources)]:
            obj = stage / (src.stem + ".o")
            run(cc, *flags, "-fintegrated-cc1", "-c", src, "-o", obj)
            objects.append(obj)
        run(cc, *flags, f"-fuse-ld={NDK / ('bin/ld.lld' + EXE)}", "-shared", "-Wl,--no-undefined",
            "-Wl,-soname,libengage_zstd.so", "-Wl,-z,max-page-size=16384", "-s",
            *objects, "-o", native / "libengage_zstd.so")


def java_dependencies():
    maven = "https://repo.maven.apache.org/maven2/"
    modules = {
        "compress": ("org/apache/commons/commons-compress/1.27.1/commons-compress-1.27.1", "293d80f54b536b74095dcd7ea3cf0a29bbfc3402519281332495f4420d370d16"),
        "io": ("commons-io/commons-io/2.16.1/commons-io-2.16.1", "f41f7baacd716896447ace9758621f62c1c6b0a91d89acee488da26fc477c84f"),
        "codec": ("commons-codec/commons-codec/1.17.1/commons-codec-1.17.1", "f9f6cb103f2ddc3c99a9d80ada2ae7bf0685111fd6bffccb72033d1da4e6ff23"),
        "lang3": ("org/apache/commons/commons-lang3/3.16.0/commons-lang3-3.16.0", "08709dd74d602b705ce4017d26544210056a4ba583d5b20c09373406fe7a00f8"),
        "xz": ("org/tukaani/xz/1.10/xz-1.10", "95c63c1a55b22dd6453890a419cc1a640f790bbf7d8ae82db1e30aefefb08888"),
    }
    return {coordinate.rsplit("/", 1)[1]: obtain(name + ".jar", maven + coordinate + ".jar", digest)
            for name, (coordinate, digest) in modules.items()}


def add_licenses(apk, dependencies):
    prefix = "assets/licenses/"
    files = {
        "zstd-1.5.7/LICENSE": CORE / "vendor/zstd-1.5.7/LICENSE",
        "Somniel/COPYING": ROOT / "LICENSE",
        "Somniel/THIRD_PARTY_NOTICES.md": ROOT / "THIRD_PARTY_NOTICES.md",
        "volk/LICENSE.md": TP / "volk/LICENSE.md",
        "bcdec/LICENSE": TP / "bcdec/LICENSE",
        "Eden-Duo/LICENSE.txt": TP / "eden_duo/LICENSE.txt",
        "Eden-Duo/bc_decoder-MPL-2.0.txt": TP / "eden_duo/externals/bc_decoder/MPL-2.0.txt",
        "Eden-Duo-Companions/LICENSE": TP / "eden_duo_companions/LICENSE",
        "lz4/LICENSE": TP / "lz4/LICENSE",
        "ASTC/LICENSE-MIT.txt": TP / "astc_decode/LICENSE-MIT.txt",
        "Engage-PC-Recomp/LICENSE": LOCAL / "Game/.launcher" /
            (LOCAL / "Game/launcher-current.txt").read_text().strip() / "LICENSE",
    }
    for destination, source in files.items():
        apk.write(source, prefix + destination)
    stb = (TP / "eden_duo_companions/native/modules/third_party/stb_truetype.h").read_text(encoding="utf-8")
    apk.writestr(prefix + "stb/LICENSE.txt", stb[stb.index("ALTERNATIVE A - MIT License"):].split("*/", 1)[0])

    for module, jar in dependencies.items():
        if module.startswith("xz-"):
            continue  # XZ provides a separate COPYING file below.
        with ZipFile(jar) as dep:
            for filename in ("LICENSE.txt", "NOTICE.txt"):
                apk.writestr(prefix + module + "/" + filename, dep.read("META-INF/" + filename))
    raw = "https://raw.githubusercontent.com/"
    texts = {
        "xz-COPYING": ("xz-java-1.10/COPYING", "tukaani-project/xz-java/v1.10/COPYING", "1e77ef26cee5216d6531e49cbf2f6111a0270dc7b322fc65477063c5aff88766"),
        "sdl-LICENSE": ("SDL/LICENSE.txt", "libsdl-org/SDL/f00dc919ca35b9756316e86c4777392de442f9b2/LICENSE.txt", "1c040b8271b37e5076359f8fd54240e371114112924d2df81ef87c7d6a1dfdfd"),
        "libcxx-LICENSE": ("libcxx/LICENSE.TXT", "llvm/llvm-project/llvmorg-19.1.7/libcxx/LICENSE.TXT", "539dd7aed86e8a4f12cbdd0e6c50c189c7d74847e4fecc64ce2c6ee3a01da38b"),
    }
    for name, (destination, url, digest) in texts.items():
        apk.write(obtain(name, raw + url, digest), prefix + destination)


def build_java_dex(resource_java, dependencies):
    from settings_locale import localize_settings_sources
    from portable.stage_setup import stage_portable_activity, stage_portable_sidebar

    source_root = MAIN / "java"
    with TemporaryDirectory(dir=WORK) as scratch:
        tmp = Path(scratch)
        localized = tmp / "localized"
        overrides = {path.relative_to(localized): path for path in localize_settings_sources(source_root, localized)}
        sidebar = overrides[Path("dev/teton/somniel/Sidebar.java")]
        sidebar.write_text(stage_portable_sidebar(stage_trainer_ui(sidebar.read_text(encoding="utf-8"))), encoding="utf-8")
        activity = overrides[Path("dev/teton/somniel/SomnielActivity.java")]
        activity.write_text(stage_portable_activity(activity.read_text(encoding="utf-8")), encoding="utf-8")
        sources = [overrides.get(path.relative_to(source_root), path) for path in sorted(source_root.rglob("*.java"))]
        portable = CORE / "platform/portable"
        sources.extend(portable / name for name in ("PortableInstall.java", "PortableSetup.java", "GameDocuments.java", "DocumentInputs.java"))
        classes = tmp / "classes"
        classes.mkdir()
        classpath = os.pathsep.join(map(str, [SDK, *dependencies.values()]))
        run(JDK / f"javac{EXE}", "--release", "17", "-encoding", "UTF-8", "-classpath", classpath,
            "-d", classes, *sources, resource_java, CORE / "platform/EngageApplication.java", TRAINER / "TrainerPanel.java")
        app_jar = tmp / "app.jar"
        with ZipFile(app_jar, "w") as archive:
            for file in sorted(classes.rglob("*.class")):
                archive.write(file, file.relative_to(classes))
        dex = tmp / "dex.zip"
        run(JDK / f"java{EXE}", "-Xmx1g", "-XX:ActiveProcessorCount=4", "-cp", BT / "lib/d8.jar",
            "com.android.tools.r8.D8", "--release", "--min-api", "29", "--lib", SDK,
            "--output", dex, app_jar, *dependencies.values())
        with ZipFile(dex) as archive:
            return {name: archive.read(name) for name in archive.namelist() if name.endswith(".dex")}


def package(native, key_assets):
    symbols = subprocess.check_output([NDK / f"bin/llvm-nm{EXE}", "-D", "--defined-only",
                                       native / "libsomniel.so"], encoding="utf-8").split()
    if any("Java_dev_teton_somniel_TrainerPanel_" + method not in symbols
           for method in ("nativeState", "nativeRoster", "nativeApply", "nativeFactor",
                          "nativeCheatValues", "nativeSetCheat")):
        raise ValueError("The native library lacks the touch trainer interface. Run a full phase 4 build.")
    reference = INPUTS / "Somniel-reference.apk"
    if hashlib.sha256(reference.read_bytes()).hexdigest() != "af029030c21a6821677a74dbef09029608a96de29bcb67f948b31943225013fb":
        raise ValueError("Reference APK hash mismatch")
    manifest = ET.parse(MAIN / "AndroidManifest.xml")
    ET.register_namespace("android", ANDROID[1:-1])
    root = manifest.getroot()
    root.set("package", APP)
    for perm in root.findall("uses-permission"):
        root.remove(perm)
    application = root.find("application")
    application.set(ANDROID + "name", APP + ".EngageApplication")
    application.set(ANDROID + "label", "Engage 安卓版")
    application.set(ANDROID + "extractNativeLibs", "true")
    for act in application.findall("activity"):
        act.set(ANDROID + "name", "dev.teton.somniel" + act.get(ANDROID + "name"))
    xml = WORK / "AndroidManifest.xml"
    manifest.write(xml, encoding="utf-8", xml_declaration=True)
    resources, raw = WORK / "res.zip", WORK / "base.apk"
    with ZipFile(SDK) as jar, ZipFile(WORK / "framework.apk", "w") as reduced:
        for name in ("AndroidManifest.xml","resources.arsc"):
            reduced.writestr(name, jar.read(name))
    run(BT / f"aapt2{EXE}", "compile", "--dir", MAIN / "res", "-o", resources)
    generated = WORK / "generated"
    run(BT / f"aapt2{EXE}", "link", "-I", WORK / "framework.apk", "--manifest", xml,
        "--java", generated, "--custom-package", "dev.teton.somniel",
        "--min-sdk-version", "29", "--target-sdk-version", "35",
        "--version-code", VERSION_CODE, "--version-name", VERSION, "-A", MAIN / "assets", "-o", raw, resources)
    java = JDK / f"java{EXE}"
    dependencies = java_dependencies()
    dex_files = build_java_dex(generated / "dev/teton/somniel/R.java", dependencies)
    def resource_ids(path):
        listing = subprocess.check_output([BT / f"aapt2{EXE}", "dump", "resources", path], encoding="utf-8")
        return dict(re.findall(r"^\s*resource (0x[0-9a-f]+) ([^\s]+)", listing, flags=re.MULTILINE))
    published = resource_ids(reference)
    if not published or resource_ids(raw) != published:
        raise ValueError("The local resources do not match the resource IDs used by the release DEX")
    with ZipFile(reference) as original, ZipFile(raw, "a") as apk:
        for name, content in key_assets.items():
            apk.writestr(name, content)
        for name, content in dex_files.items():
            apk.writestr(name, content)
        for entry in original.infolist():
            if entry.filename.startswith("org/"):
                apk.writestr(entry.filename, original.read(entry), compress_type=entry.compress_type)
        for name in ("libsomniel.so", "libSDL3.so", "libc++_shared.so", "libxlate.so", "libengage_zstd.so"):
            apk.write(native / name, f"lib/{ABI}/{name}", compress_type=ZIP_STORED)
        add_licenses(apk, dependencies)
    aligned = WORK / "aligned.apk"
    run(BT / f"zipalign{EXE}", "-f", "-P", "16", "4", raw, aligned)
    key = TOOLS / "signing/debug.p12"
    output = CORE / "build" / f"engage-android-v{VERSION}-arm64{'-private' if key_assets else ''}.apk"
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as staging:
        signed = Path(staging) / "signed.apk"
        run(java, "-jar", BT / "lib/apksigner.jar", "sign", "--ks", key, "--ks-pass", "pass:android",
            "--v4-signing-enabled", "false", "--out", signed, aligned)
        run(java, "-jar", BT / "lib/apksigner.jar", "verify", "--verbose", signed)
        run(BT / f"zipalign{EXE}", "-c", "-P", "16", "4", signed)
        signed.replace(output)
    print(output)


if __name__ == "__main__":
    from private_import_keys import import_key_assets

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package-only", type=Path, metavar="NATIVE_DIR",
                        help="Package the already linked libsomniel.so and its three native dependencies")
    parser.add_argument("--prod-keys", type=Path, help="私人构建使用的本地 prod.keys 文件")
    parser.add_argument("--title-keys", type=Path, help="可选的本地 title.keys，仅导入 Engage 的条目")
    args = parser.parse_args()
    try:
        key_assets = import_key_assets(args.prod_keys, args.title_keys)
    except (ValueError, OSError) as exc:
        parser.error(str(exc))
    WORK.mkdir(exist_ok=True, parents=True)
    reference = INPUTS / "Somniel-reference.apk"
    if hashlib.sha256(reference.read_bytes()).hexdigest() != "af029030c21a6821677a74dbef09029608a96de29bcb67f948b31943225013fb":
        raise ValueError("Reference APK hash mismatch")
    if args.package_only:
        native = args.package_only.resolve()
    else:
        with ZipFile(reference) as release:
            native = build_native(release)
    build_zstd(native)
    package(native, key_assets)
