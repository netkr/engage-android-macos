"""Compile the tested Adreno 650 bloom and menu blur shaders."""
from pathlib import Path
import struct
import subprocess
import sys

EXE = ".exe" if sys.platform == "win32" else ""


def _shader_array(name, shader, defines, shader_tools, work):
    binary = work / f"{name}.spv"
    subprocess.run([shader_tools / f"glslc{EXE}", "--target-env=vulkan1.0", "-O",
                    *defines, shader, "-o", binary], check=True)
    subprocess.run([shader_tools / f"spirv-val{EXE}", "--target-env", "vulkan1.0",
                    binary], check=True)
    words = [f"0x{word:08x}" for word, in struct.iter_unpack("<I", binary.read_bytes())]
    lines = ["    " + ", ".join(words[i:i + 8]) + "," for i in range(0, len(words), 8)]
    return f"static const uint32_t engage_{name}_spv[] = {{\n" + "\n".join(lines) + "\n};\n"


def prepare_bloom_renderer(source, shader_tools, work):
    blur = Path(__file__).with_name("adreno650_menu_blur.frag")
    shaders = [
        ("adreno650_bloom", Path(__file__).with_suffix(".frag"), []),
        ("adreno650_blur_x", blur, ["-DHORIZONTAL=1"]),
        ("adreno650_blur_y", blur, []),
    ]
    (work / "adreno650_bloom_spv.h").write_text(
        "\n".join(_shader_array(*shader, shader_tools, work) for shader in shaders), encoding="ascii")

    declaration = "static Shader *shader_load1(const char *key, int stage);"
    cache_hit = "if (sc_get(key, stage, &cs, &n, &js)) spv = (char *)cs;"
    if source.count(declaration) != 1 or source.count(cache_hit) != 1:
        raise ValueError("Unsupported Somniel shader loader in vkr.c")
    return source.replace(declaration, '#include "adreno650_bloom_spv.h"\n'
                          '#include "adreno650_bloom.h"\n\n' + declaration).replace(
        cache_hit, "if (sc_get(key, stage, &cs, &n, &js)) spv = engage_cached_bloom(key, stage, cs, &n);")
