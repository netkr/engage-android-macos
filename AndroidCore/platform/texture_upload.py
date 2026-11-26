"""Adapt sampled ASTC uploads in the pinned Somniel renderer for software Vulkan."""
from pathlib import Path


def _replace(source, old, new):
    if source.count(old) != 1:
        raise ValueError(f"Unexpected upstream texture code near {old[:90]!r}")
    return source.replace(old, new)


def prepare_texture_renderer(source):
    source = _replace(source, "#include \"bc_decode.h\"", '#include "bc_decode.h"\n#include "texture_format.h"')
    source = _replace(source, "    VkFormat bc;   /*", "    VkFormat astc_source;\n    VkFormat bc;   /*")
    source = _replace(source, "    i->is_depth = f.depth || f.stencil;", """    if (engage_decode_texture(d, f.vk, i->w, i->h, i->layers, i->levels)) {
        i->astc_source = f.vk;
        i->fmt = f.vk = engage_astc_srgb(f.vk) ? VK_FORMAT_R8G8B8A8_SRGB : VK_FORMAT_R8G8B8A8_UNORM;
    }
    i->is_depth = f.depth || f.stencil;""")
    source = _replace(source, "if (!i->is_depth && (ff & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT))",
                      "if (!i->astc_source && !i->is_depth && (ff & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT))")
    source = _replace(source, "    uint64_t copy_stride;", "    uint64_t copy_stride, copy_image_stride;")
    source = _replace(source, "    ring_off = 0;", "    ring_off = engage_texture_ring_start();")
    source = _replace(source, "static void img_load(Img *i) {",
                      '#include "texture_upload.inc"\n#include "bc_upload.inc"\n\nstatic void img_load(Img *i) {')
    source = _replace(source, "    VkBufferImageCopy regs[256];", """    if (i->astc_source) {
        i->loaded = engage_upload_storage(i, bw, bh);
        PF_T1(PF_TEX);
        return;
    }
    VkBufferImageCopy regs[256];""")
    source = _replace(source, "    i->loaded = 1;\n    const NVNcopyRegion *r = &c->r;", """    if (i->astc_source) {
        if (engage_upload_buffer(i, c)) i->loaded = 1;
        return;
    }
    if (i->bc) {
        if (engage_upload_bc_buffer(i, c)) i->loaded = 1;
        return;
    }
    i->loaded = 1;
    const NVNcopyRegion *r = &c->r;""")
    source = _replace(source, "case OP_COPY_STRIDE: R.copy_stride = (uint64_t)((const p_copy_stride *)a)->stride; break;",
                      """case OP_COPY_STRIDE: {
        uint64_t value = (uint64_t)((const p_copy_stride *)a)->stride;
        if (value >> 63) R.copy_image_stride = value & INT64_MAX;
        else R.copy_stride = value;
        break;
    }""")
    return source


def stage_texture_sources(cpp, third_party, work):
    cmd = (cpp / "nvn/nvn_api_cmd.c").read_text(encoding="utf8")
    # The high bit distinguishes row and image strides in the existing private replay record.
    # The guest's recorder occupies all 160 bytes of its reserved ABI. Use its
    # existing side-table convention for per-recorder getters.
    marker = "static void cb_set_disabled(const cmd_t *o, unsigned kind, int disabled) {"
    cmd = _replace(cmd, marker, """static nvn_hmap engage_strides[2] = {{.klen=8}, {.klen=8}};
static void engage_reset_strides(cmd_t *o) {
    plat_mutex_lock(&cb_lock);
    nvn_hm_del(&engage_strides[0], &o);
    nvn_hm_del(&engage_strides[1], &o);
    plat_mutex_unlock(&cb_lock);
}
""" + marker)
    for fn in ["Initialize", "Finalize"]:
        marker = f"NVN_API(nvnCommandBuffer{fn}) {{\n    cmd_t *o = cmd_of(c);"
        cmd = _replace(cmd, marker, marker + "\n    engage_reset_strides(o);")
    old = "NVN_API(nvnCommandBufferSetCopyRowStride) { REC(cmd_of(c), OP_COPY_STRIDE, p_copy_stride)->stride = (int64_t)arg_x(c, 1); }"
    cmd = _replace(cmd, old, """static void engage_copy_stride(Cpu *c, int image) {
    cmd_t *r = cmd_of(c);
    int64_t stride = (int64_t)arg_x(c, 1);
    if (stride < 0) return;
    plat_mutex_lock(&cb_lock);
    if (stride) nvn_hm_put(&engage_strides[image], &r, (void *)(uintptr_t)stride);
    else nvn_hm_del(&engage_strides[image], &r);
    plat_mutex_unlock(&cb_lock);
    REC(r, OP_COPY_STRIDE, p_copy_stride)->stride = (int64_t)((uint64_t)stride | (uint64_t)image << 63);
}
static void engage_get_stride(Cpu *c, int image) {
    cmd_t *r = cmd_of(c);
    plat_mutex_lock_shared(&cb_lock);
    uintptr_t stride = (uintptr_t)nvn_hm_get(&engage_strides[image], &r);
    plat_mutex_unlock_shared(&cb_lock);
    ret_x(c, stride);
}
NVN_API(nvnCommandBufferSetCopyRowStride) { engage_copy_stride(c, 0); }
NVN_API(nvnCommandBufferSetCopyImageStride) { engage_copy_stride(c, 1); }
NVN_API(nvnCommandBufferGetCopyRowStride) { engage_get_stride(c, 0); }
NVN_API(nvnCommandBufferGetCopyImageStride) { engage_get_stride(c, 1); }""")
    recorder = work / "nvn_api_cmd.c"
    recorder.write_text(cmd, encoding="utf8")
    decoder = (third_party / "astc_decode/astc_decode.c").read_text(encoding="utf8")
    # The sRGB transfer function applies to RGB. ASTC alpha endpoints expand as UNORM.
    for endpoint in ("e0", "e1"):
        decoder = _replace(decoder, f"{endpoint}[c] = srgb ?", f"{endpoint}[c] = (srgb && c < 3) ?")
    output = work / "astc_decode.c"
    output.write_text(decoder, encoding="utf8")
    return [recorder, output]
