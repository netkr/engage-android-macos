/* A BC image with no native sampling support is backed by uncompressed texels.
 * Buffer copies arrive as linear BC blocks, including copies to cube-map faces.
 * Decode them before recording the transfer, just as img_load does for tiled storage. */
static uint64_t engage_texture_ring_start(void) {
    static int reserve = -1;
    if (reserve < 0) {
        VkPhysicalDeviceFeatures features;
        vkGetPhysicalDeviceFeatures(g_vkr.phys, &features);
        reserve = !features.textureCompressionBC || engage_software_astc();
    }
    return reserve ? ENGAGE_TEXTURE_STRIPE : 0;
}

static void engage_bc_spill(size_t bytes) {
    /* vkCmdUpdateBuffer requires both an aligned size and at most 64 KiB per update.
     * A 1x1 R8/RG8 tail still copies just one texel from the padded stripe. */
    size_t padded = (bytes + 3) & ~(size_t)3;
    uint8_t *data = (uint8_t *)engage_spill;
    memset(data + bytes, 0, padded - bytes);
    engage_stripe_barrier(VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
    for (size_t at = 0; at < padded; at += 65536) {
        size_t n = padded - at;
        vkCmdUpdateBuffer(R.cb, ring_buf, at, n > 65536 ? 65536 : n, data + at);
    }
    engage_stripe_barrier(VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT);
}

static int engage_upload_bc_buffer(Img *i, const p_copy_b2t *c) {
    const NVNcopyRegion *r = &c->r;
    if (!c->src || nvn_gpu_only(c->src) || r->width <= 0 || r->height <= 0 ||
        r->depth < 0 || r->xoffset < 0 || r->yoffset < 0 || r->zoffset < 0) return 0;

    uint32_t level = c->has_view && c->view.set_levels ? c->view.base_level : 0;
    if (level < i->drop || level - i->drop >= i->levels) return 0;
    level -= i->drop;
    uint32_t w = r->width, h = r->height, count = r->depth ? (uint32_t)r->depth : 1;
    if ((uint64_t)r->xoffset + w > mip(i->w, level) ||
        (uint64_t)r->yoffset + h > mip(i->h, level)) return 0;

    int volume = c->tex->d.target == NVN_TEXTURE_TARGET_3D;
    int layered_view = c->has_view && c->view.set_layers;
    uint32_t base = layered_view ? c->view.min_layer : 0;
    uint32_t first = (uint32_t)r->zoffset;
    if (volume) {
        if (base || (uint64_t)first + count > mip(i->depth, level)) return 0;
    } else {
        if ((layered_view && c->view.nlayers && (uint64_t)first + count > c->view.nlayers) ||
            (uint64_t)base + first + count > i->layers) return 0;
        first += base;
    }

    int bw, bh;
    int block_bytes = nvn_fmt_bpb(c->tex->d.format, &bw, &bh);
    uint32_t bpp = bc_fallback_bpp(i->bc);
    if (!bpp || bw != 4 || bh != 4 || (block_bytes != 8 && block_bytes != 16)) return 0;
    uint64_t row = (((uint64_t)w + 3) / 4) * block_bytes;
    uint32_t rows = ((uint64_t)h + 3) / 4;
    uint64_t pitch = R.copy_stride ? R.copy_stride : row;
    if (pitch < row || pitch > UINT32_MAX) return 0; /* bc_decode_level takes a 32-bit pitch */
    uint64_t plane = (rows - 1) * pitch + row;
    uint64_t slice = R.copy_image_stride ? R.copy_image_stride : rows * pitch;
    if ((count > 1 && slice < plane) || (count - 1) > (UINT64_MAX - plane) / slice) return 0;
    uint64_t span = (count - 1) * slice + plane;
    if (c->src > UINT64_MAX - span || !nvn_pool_find(c->src, span)) return 0;

    uint64_t decoded_row = (uint64_t)w * bpp;
    uint32_t stripe_height = (ENGAGE_TEXTURE_STRIPE / decoded_row) & ~3u;
    if (!stripe_height) return 0;
    /* Order the initial clear or previous reads/writes before the copies, even when
     * img_init ended no render pass. No allocations can fail after validation. */
    barrier_all(R.cb);
    for (uint32_t z = 0; z < count; z++) {
        const uint8_t *src = (const uint8_t *)(uintptr_t)(c->src + z * slice);
        for (uint32_t y = 0; y < h;) {
            uint32_t height = h - y < stripe_height ? h - y : stripe_height;
            size_t bytes = (size_t)decoded_row * height;
            uint64_t off = 0;
            uint8_t *out = ring_alloc(bytes, 16, &off);
            int spill = !out;
            if (spill) out = (uint8_t *)engage_spill;
            bc_decode_level(i->bc, src + (y / 4) * pitch, (uint32_t)pitch, w, height, 1, out);
            if (spill) engage_bc_spill(bytes);
            VkBufferImageCopy copy = {off, 0, 0, {i->aspect, level, volume ? 0 : first + z, 1},
                {r->xoffset, r->yoffset + (int32_t)y, volume ? (int32_t)(first + z) : 0}, {w, height, 1}};
            vkCmdCopyBufferToImage(R.cb, ring_buf, i->image, VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
            PS.b_tex += bytes;
            y += height;
        }
    }
    engage_uploaded(i, level, 1, volume ? 0 : first, volume ? 1 : count);
    return 1;
}
