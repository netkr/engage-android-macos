#include "cheat_sites.h"
#include "cheat_gate.h"
#include "debug_log.h"
#include "hook.h"
#include <stdatomic.h>
#include <pthread.h>
#include <string.h>
#include <unistd.h>

/* The desktop validator and its option storage are compiled from the same
 * source as the PC trainer. The native gates acquire-load these four-byte values. */
const _Atomic int *engage_cheat_option(int slot);
_Static_assert(sizeof(_Atomic int) == 4, "ARM64 trainer option size");
_Static_assert(CHEAT_ORIGINAL == 0 && CHEAT_NEXT == 1 && CHEAT_RETURN == 2 && CHEAT_BRANCH == 3,
               "gate exit indices must match cheat_gate.c");
static _Atomic int ready, hit_or_avoid;
static pthread_mutex_t settings_lock = PTHREAD_MUTEX_INITIALIZER;

typedef struct {
    const CheatSite *site;
    uint64_t address, callback_return;
} InstalledGate;

static InstalledGate installed[96];
static size_t installed_count;

int engage_cheats_ready(void) { return atomic_load_explicit(&ready, memory_order_acquire); }
int engage_cheat_value(int slot) { return engage_cheats_ready() ? trainer_cheat_get(slot) : 0; }

int engage_cheat_set(int slot, int value) {
    if (!engage_cheats_ready() || (unsigned)slot >= CHEAT_COUNT) return 0;
    pthread_mutex_lock(&settings_lock);
    trainer_cheat_set(slot, value);
    int accepted = trainer_cheat_get(slot) == value;
    if (slot == CHEAT_ALWAYS_HIT || slot == CHEAT_ALWAYS_AVOID)
        atomic_store_explicit(&hit_or_avoid,
                trainer_cheat_get(CHEAT_ALWAYS_HIT) || trainer_cheat_get(CHEAT_ALWAYS_AVOID),
                memory_order_release);
    pthread_mutex_unlock(&settings_lock);
    return accepted;
}

static void apply_effect(GuestCtx *c) {
    /* Only enabled options reach this callback. Lookup uses the immutable
     * return address of Somniel's own registered callback stub. */
    for (size_t i=0; i<installed_count; ++i) {
        const InstalledGate *g = &installed[i];
        if (g->callback_return != c->ret_addr) continue;
        const CheatSite *s = g->site;
        int value = s->slot < 0 ? atomic_load(&hit_or_avoid) : trainer_cheat_get(s->slot);
        CheatFlow flow = value ? s->effect(c, value) : CHEAT_ORIGINAL;
        if ((unsigned)flow > CHEAT_BRANCH || (flow == CHEAT_BRANCH && !s->branch_rva))
            flow = CHEAT_ORIGINAL;
        /* The host trampoline restores FP/LR from this stacked pair. Some
         * gameplay callbacks reproduce the link register of a skipped BL. */
        memcpy((void *)(uintptr_t)(c->sp - 16), &c->x[29], 16);
        c->ret_addr = g->address + (GATE_EXITS + 2*(unsigned)flow)*4;
        return;
    }
}

static int prepare(const NsoModule *game, const CheatSite *s, Island *islands, int count) {
    if (!s->effect || s->slot < -1 || s->slot >= CHEAT_COUNT || s->rva % 4 ||
        (uint64_t)s->rva+4 > game->text_size || s->branch_rva % 4 ||
        (s->branch_rva && (uint64_t)s->branch_rva+4 > game->text_size)) return 0;
    uint64_t site = game->base + s->rva;
    if (*(const uint32_t *)(uintptr_t)site != s->instruction) return 0;
    for (size_t i=0; i<installed_count; ++i)
        if (installed[i].site->rva == s->rva) return 0;
    uint64_t option = (uintptr_t)(s->slot < 0 ? &hit_or_avoid : engage_cheat_option(s->slot));
    for (int i=0; i<count; ++i) {
        Island *is = &islands[i];
        if (is->cap - is->used < GATE_WORDS*4 + 32) continue;
        uint32_t *words = (uint32_t *)(is->mem + is->used);
        uint64_t gate = is->addr + is->used;
        uint64_t alternate = s->branch_rva ? game->base+s->branch_rva : 0;
        if (!engage_gate_branch(site, gate) ||
            !engage_make_cheat_gate(words, gate, site, s->instruction, option, alternate)) continue;
        is->used += GATE_WORDS*4;
        uint64_t callback = gate + GATE_CALLBACK*4;
        if (!hook_site(callback, "engage.Trainer", apply_effect, 0, is, 1)) return 0;
        uint32_t call = words[GATE_CALLBACK];
        if ((call >> 26) != 5) return 0;
        int32_t imm26 = (int32_t)(call << 6) >> 6;
        installed[installed_count++] = (InstalledGate){s, gate, callback + (int64_t)imm26*4 + 12};
        return 1;
    }
    return 0;
}

void engage_install_cheats(const NsoModule *game, Island *islands, int count) {
    /* No game text changes until all original instructions and all islands
     * have been checked. Installation occurs before the guest starts. */
    if (cheat_battle_count + cheat_world_count > sizeof installed / sizeof *installed) return;
    for (int group=0; group<2; ++group) {
        const CheatSite *sites = group ? cheat_world_sites : cheat_battle_sites;
        size_t n = group ? cheat_world_count : cheat_battle_count;
        for (size_t i=0; i<n; ++i) {
            if (!prepare(game, &sites[i], islands, count)) {
                som_log("trainer: cannot install cheat at main+0x%x", sites[i].rva);
                return;
            }
        }
    }
    /* Somniel appends dynamic host callbacks to island zero and temporarily
     * makes their pages writable. Keep the last static trainer gate off them. */
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return;
    size_t remainder = islands[0].used % (size_t)page_size;
    if (remainder) {
        size_t padding = (size_t)page_size - remainder;
        if (padding > islands[0].cap - islands[0].used) return;
        islands[0].used += padding;
    }
    for (size_t i=0; i<installed_count; ++i) {
        uint64_t site = game->base + installed[i].site->rva;
        *(uint32_t *)(uintptr_t)site = engage_gate_branch(site, installed[i].address);
    }
    atomic_store_explicit(&ready, 1, memory_order_release);
    som_log("trainer: %d cheat options ready at %zu verified sites", CHEAT_COUNT, installed_count);
}
