/* Called on Somniel's serial render replay thread. The recording command buffer owns copies
 * of vkCmdUpdateBuffer's data until replay, so spill stripes can reuse the same host array. */
extern int nvn_texels_box(const nvn_texdesc *, unsigned, unsigned, uint32_t, uint32_t, uint32_t,
                          uint32_t, uint32_t, void *, void *, size_t, int);

static uint8_t engage_packed[ENGAGE_TEXTURE_STRIPE];
static uint32_t engage_spill[ENGAGE_TEXTURE_STRIPE / sizeof(uint32_t)];

static void engage_stripe_barrier(VkAccessFlags src, VkAccessFlags dst) {
    VkBufferMemoryBarrier b = {VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER};
    b.srcAccessMask = src;
    b.dstAccessMask = dst;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.buffer = ring_buf;
    b.size = ENGAGE_TEXTURE_STRIPE;
    vkCmdPipelineBarrier(R.cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0,
                         0, NULL, 1, &b, 0, NULL);
}

typedef struct {
    const uint8_t *blocks;  /* Pitched source for a buffer copy. NULL selects NVN texture storage. */
    size_t pitch;
    uint32_t width, height, level, source_layer, dst_layer;
    int32_t x, y;           /* Origin of the source rectangle on the destination mip. */
} EngagePlane;

static int engage_upload_plane(Img *i, const EngagePlane *p, uint32_t bw, uint32_t bh) {
    const uint32_t row = ((p->width + bw - 1) / bw) * 16, out_row = 4 * p->width;
    const uint32_t mw = mip(i->w, p->level), mh = mip(i->h, p->level);
    /* Intersect with the destination while retaining the original compressed source pitch. */
    int64_t x0 = p->x < 0 ? -(int64_t)p->x : 0, y0 = p->y < 0 ? -(int64_t)p->y : 0;
    int64_t x1 = (int64_t)mw - p->x, y1 = (int64_t)mh - p->y;
    if (x1 > p->width) x1 = p->width;
    if (y1 > p->height) y1 = p->height;
    if (x0 >= x1 || y0 >= y1) return 0;
    uint32_t stripe_blocks = ENGAGE_TEXTURE_STRIPE / (out_row * bh);
    if (stripe_blocks > ENGAGE_TEXTURE_STRIPE / row) stripe_blocks = ENGAGE_TEXTURE_STRIPE / row;
    if (!stripe_blocks) return 0;
    for (uint32_t block_y = (uint32_t)y0 / bh; (uint64_t)block_y * bh < (uint64_t)y1;) {
        uint32_t start_y = block_y * bh;
        uint32_t nrows = ((uint32_t)y1 - start_y + bh - 1) / bh;
        if (nrows > stripe_blocks) nrows = stripe_blocks;
        uint32_t height = nrows * bh;
        if (height > p->height - start_y) height = p->height - start_y;
        size_t bytes = (size_t)out_row * height;
        uint64_t off = 0;
        uint8_t *out = ring_alloc(bytes, 16, &off);
        int spill = !out;
        if (spill) out = (uint8_t *)engage_spill;
        const uint8_t *blocks = p->blocks;
        if (!blocks) {
            if (nvn_texels_box(&i->t->d, p->level + i->drop, p->source_layer, 0, block_y, 0,
                               row, nrows, i->t->mem, engage_packed, row, 1)) return 0;
            blocks = engage_packed;
        } else blocks += (size_t)block_y * p->pitch;
        if (!p->blocks || p->pitch == row) {
            astc_decode_ldr(blocks, p->width, height, bw, bh, engage_astc_srgb(i->astc_source), out);
        } else {
            for (uint32_t r = 0; r < nrows; r++) {
                uint32_t h = height - r * bh;
                if (h > bh) h = bh;
                astc_decode_ldr(blocks + r * p->pitch, p->width, h, bw, bh, engage_astc_srgb(i->astc_source),
                                out + (size_t)r * bh * out_row);
            }
        }
        if (spill) {
            engage_stripe_barrier(VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
            for (size_t at = 0; at < bytes; at += 65536) {
                size_t n = bytes - at;
                vkCmdUpdateBuffer(R.cb, ring_buf, at, n > 65536 ? 65536 : n, out + at);
            }
            engage_stripe_barrier(VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT);
        }
        uint32_t top = start_y > y0 ? start_y : (uint32_t)y0;
        uint32_t bot = start_y + height < y1 ? start_y + height : (uint32_t)y1;
        VkBufferImageCopy copy = {off + ((size_t)(top - start_y) * p->width + x0) * 4,
            p->width, 0, {VK_IMAGE_ASPECT_COLOR_BIT, p->level, p->dst_layer, 1},
            {(int32_t)(p->x + x0), (int32_t)((int64_t)p->y + top), 0}, {(uint32_t)(x1-x0), bot-top, 1}};
        vkCmdCopyBufferToImage(R.cb, ring_buf, i->image, VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
        PS.b_tex += bytes;
        block_y += nrows;
    }
    return 1;
}

static void engage_uploaded(Img *i, uint32_t level, uint32_t levels, uint32_t layer, uint32_t layers) {
    VkImageMemoryBarrier b = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    b.oldLayout = b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = i->image;
    b.subresourceRange = (VkImageSubresourceRange){VK_IMAGE_ASPECT_COLOR_BIT,level,levels,layer,layers};
    vkCmdPipelineBarrier(R.cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                         0, 0, NULL, 0, NULL, 1, &b);
}

static int engage_upload_storage(Img *i, int bw, int bh) {
    uint64_t storage = (uintptr_t)i->t->mem;
    if (!storage || nvn_gpu_only(storage) || !i->t->L.size || storage > UINT64_MAX-i->t->L.size ||
        !nvn_pool_find(storage, i->t->L.size)) return 0;
    for (uint32_t z = 0; z < i->layers; z++) {
        for (uint32_t l = 0; l < i->levels; l++) {
            EngagePlane plane = {NULL,0,mip(i->w,l),mip(i->h,l),l,z,z,0,0};
            if (!engage_upload_plane(i, &plane, bw, bh)) return 0;
        }
    }
    engage_uploaded(i, 0, i->levels, 0, i->layers);
    return 1;
}

static int engage_upload_buffer(Img *i, const p_copy_b2t *c) {
    const NVNcopyRegion *r = &c->r;
    if (!c->src || nvn_gpu_only(c->src) || r->width <= 0 || r->width > 16384 ||
        r->height <= 0 || r->height > 16384 || r->depth < 0) return 0;
    uint32_t l = c->has_view && c->view.set_levels ? c->view.base_level : 0;
    uint32_t layer = c->has_view && c->view.set_layers ? c->view.min_layer : 0;
    if (l < i->drop || l - i->drop >= i->levels) return 0;
    l -= i->drop;
    uint32_t depth = r->depth ? r->depth : 1;
    int64_t first = (int64_t)layer + r->zoffset, lo = first < 0 ? -first : 0;
    int64_t hi = (int64_t)i->layers - first;
    if (hi > depth) hi = depth;
    if (lo >= hi) return 0;
    int bw, bh;
    if (nvn_fmt_bpb(c->tex->d.format, &bw, &bh) != 16) return 0;
    uint64_t row = ((r->width + bw - 1) / bw) * 16, rows = (r->height + bh - 1) / bh;
    uint64_t pitch = R.copy_stride ? R.copy_stride : row;
    if (pitch < row || pitch > UINT64_MAX / rows) return 0;
    uint64_t size = (rows-1)*pitch + row;
    uint64_t slice = R.copy_image_stride ? R.copy_image_stride : rows*pitch;
    if (slice < size || (uint64_t)(hi - 1) > (UINT64_MAX - size)/slice) return 0;
    uint64_t bound = (hi-1)*slice + size;
    if (c->src > UINT64_MAX-bound || !nvn_pool_find(c->src,bound)) return 0;
    for (int64_t z = lo; z < hi; z++) {
        EngagePlane plane = {(const uint8_t *)(uintptr_t)(c->src + z*slice),pitch,r->width,r->height,
                             l,0,(uint32_t)(first+z),r->xoffset,r->yoffset};
        if (!engage_upload_plane(i,&plane,bw,bh)) return 0;
    }
    engage_uploaded(i,l,1,(uint32_t)(first+lo),(uint32_t)(hi-lo));
    return 1;
}
