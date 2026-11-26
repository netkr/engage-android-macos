/* Included in the platform's existing guest instruction translator. Forward
 * physical/virtual tick reads to its standard GetSystemTick operation. */
static int patch_portable_clock(uint64_t site, uint32_t word, uint32_t rt, Island *isl, int nisl) {
    uint32_t reg = word & ~31u;
    if (reg != 0xd53be000 && reg != 0xd53be020 && reg != 0xd53be040) return 0;
    if (rt == 31) {
        *(uint32_t *)site = NOP;
        return 1;
    }
    if (reg == 0xd53be000) { /* CNTFRQ_EL0: materialize the guest's frequency. */
        const uint32_t hz = 19200000;
        uint32_t mov[2] = {0xd2800000u | ((hz & 65535) << 5) | rt,
                           0xf2a00000u | ((hz >> 16) << 5) | rt};
        if (!patch_insert(site, mov, 2, isl, nisl)) som_stop("No room for guest clock frequency translation");
        return 1;
    }
    Island *is = pick_island(isl, nisl, site);
    uint32_t *stub = is ? isl_alloc(is, 8) : NULL;
    if (!stub) som_stop("No room for guest monotonic clock translation");
    uint64_t addr = is->addr + (uint64_t)((uint8_t *)stub - is->mem);
    size_t k = 0;
    if (rt) stub[k++] = 0xf81f0fe0u; /* str x0, [sp,#-16]! */
    stub[k++] = 0xa9bf7bfdu;        /* stp x29,x30,[sp,#-16]! */
    stub[k++] = 0xd28003ddu;        /* movz x29,#0x1e (GetSystemTick) */
    stub[k] = enc_b(addr + k * 4, is->addr, 1);
    k++;
    stub[k++] = 0xa8c17bfdu;        /* ldp x29,x30,[sp],#16 */
    if (rt) {
        stub[k++] = 0xaa0003e0u | rt; /* mov xN,x0 */
        stub[k++] = 0xf84107e0u;      /* ldr x0,[sp],#16 */
    }
    stub[k] = enc_b(addr + k * 4, site + 4, 0);
    for (k++; k < 8; k++) stub[k] = NOP;
    *(uint32_t *)site = enc_b(site, addr, 0);
    return 1;
}
