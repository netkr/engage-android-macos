/* This stub is emitted once at load time for each verified Engage trainer site.
 * The common (switch off) path preserves flags, all registers and the stack and
 * executes the original instruction without crossing into the Android host. */
#include "cheat_gate.h"
#include <string.h>

static int64_t signed_immediate(uint32_t value, int bits) {
    return (value & (1u << (bits-1))) ? (int64_t)value - (INT64_C(1) << bits) : value;
}

uint32_t engage_gate_branch(uint64_t from, uint64_t to) {
    int64_t bytes = (int64_t)to - (int64_t)from;
    if (bytes % 4 || bytes < -0x8000000 || bytes >= 0x8000000) return 0;
    return 0x14000000u | ((uint32_t)(bytes / 4) & 0x3ffffffu);
}

static uint32_t literal_x(int at, int data, unsigned reg) {
    return 0x58000000u | ((unsigned)(data-at) << 5) | reg;
}

int engage_make_cheat_gate(uint32_t *w, uint64_t gate, uint64_t site,
                           uint32_t op, uint64_t option, uint64_t alternate) {
    for (int i = 0; i < GATE_WORDS; ++i) w[i] = 0xd503201fu;
    w[0] = 0xf81f0ff0u;                       /* str x16,[sp,#-16]! */
    w[1] = literal_x(1, 20, 16);
    w[2] = 0x88dffe10u;                       /* ldar w16,[x16] */
    w[3] = 0x35000010u | (6u << 5);            /* cbnz w16, word 9 */
    w[4] = w[9] = 0xf84107f0u;                /* ldr x16,[sp],#16 */
    memcpy(w+20, &option, sizeof option);

    uint32_t back = engage_gate_branch(gate + 6*4, site + 4);
    if (!back) return 0;
    w[5] = op;
    w[6] = back;
    if ((op & 0x7c000000u) == 0x14000000u) {
        uint64_t target = site + signed_immediate(op & 0x3ffffffu, 26)*4;
        int link = op >> 31;
        if (link) {
            uint64_t lr = site+4;
            w[5] = literal_x(5, 22, 30);
            memcpy(w+22, &lr, sizeof lr);
        }
        int end = 5+link;
        if (!(w[end] = engage_gate_branch(gate + end*4, target))) return 0;
    } else if ((op & 0xff000010u) == 0x54000000u ||
               (op & 0x7e000000u) == 0x34000000u ||
               (op & 0x7e000000u) == 0x36000000u) {
        int bits = (op & 0x7e000000u) == 0x36000000u ? 14 : 19;
        uint32_t mask = (1u << bits)-1;
        uint64_t target = site + signed_immediate((op >> 5) & mask, bits)*4;
        w[5] = (op & ~(mask<<5)) | (2u<<5);
        if (!(w[7] = engage_gate_branch(gate + 7*4, target))) return 0;
    } else if ((op & 0x1f000000u) == 0x10000000u) {
        int64_t delta = signed_immediate(((op >> 3) & 0x1ffffcu) | ((op >> 29) & 3), 21);
        uint64_t result = (op >> 31) ? (site & ~UINT64_C(4095)) + delta*4096 : site + delta;
        memcpy(w+22, &result, sizeof result);
        w[5] = literal_x(5, 22, op & 31);
    } else if ((op & 0x3b000000u) == 0x18000000u) {
        return 0;                              /* no literal loads in the trainer manifest */
    }
    w[11] = engage_gate_branch(gate + 11*4, gate + 5*4);
    for (int i=GATE_EXITS; i<=18; i+=2)
        w[i] = 0xa8c17bfdu;                   /* ldp x29,x30,[sp],#16 */
    w[13] = engage_gate_branch(gate+13*4, gate+5*4);
    w[15] = engage_gate_branch(gate+15*4, site+4);
    w[17] = 0xd65f03c0u;                       /* ret */
    w[19] = engage_gate_branch(gate+19*4, alternate ? alternate : site+4);
    return w[15] && w[19];
}
