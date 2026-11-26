/* Offline Engage 2.0.0 trainer. The host's existing GameTime.Update callback
 * handles sampling on the game thread. These other events invalidate the
 * active selection across titles, scenes and save loads. */
#include "trainer_sites.h"
#include "cheat_sites.h"
#include "hook.h"
#include "debug_log.h"
#include <stdatomic.h>
#include <string.h>

void engage_trainer_event(GuestCtx *c, uint64_t desktop_pc);
void engage_trainer_set_base(uint64_t main_base);

static _Atomic int ready;
static _Atomic int factors[2] = {1, 1};

int engage_trainer_supported(void) {
    return atomic_load_explicit(&ready, memory_order_acquire);
}

int engage_trainer_factor(int sp) {
    return atomic_load_explicit(&factors[sp != 0], memory_order_relaxed);
}

void engage_trainer_factor_set(int sp, int factor) {
    if (engage_trainer_supported() && (factor == 1 || factor == 2 || factor == 4 || factor == 8))
        atomic_store_explicit(&factors[sp != 0], factor, memory_order_relaxed);
}

/* The desktop resource module identifies events by its fixed main address.
 * Register callbacks using the Android loader's actual main base below. */
#define SAVE_EVENT(name, offset)                                        \
    enum { rva_##name = offset };                                       \
    static void name(GuestCtx *c) {                                     \
        if (engage_trainer_supported())                                 \
            engage_trainer_event(c, UINT64_C(0x7000000000) + rva_##name); \
    }

SAVE_EVENT(title_bind,        0x022980c0)
SAVE_EVENT(title_scene,       0x02298220)
SAVE_EVENT(deserialize_begin, 0x022831f0)
SAVE_EVENT(deserialize_end,   0x022839a0)
SAVE_EVENT(map_create,        0x023626a0)
SAVE_EVENT(hub_create,        0x023eba40)
SAVE_EVENT(world_create,      0x02b39630)
SAVE_EVENT(user_reset,        0x02511360)
SAVE_EVENT(user_deserialize,  0x02518170)
#undef SAVE_EVENT

/* Both award methods have just executed MOV W0,W1. Scale that copied value
 * before the game sets the cap argument W1 and runs its original clamp. */
static void scale_experience(GuestCtx *c) {
    if (engage_trainer_supported()) c->x[0] = (uint32_t)c->x[0] * (uint32_t)engage_trainer_factor(0);
}

static void scale_sp(GuestCtx *c) {
    if (engage_trainer_supported()) c->x[0] = (uint32_t)c->x[0] * (uint32_t)engage_trainer_factor(1);
}

typedef struct {
    uint32_t rva, instruction;
    const char *name;
    HostFn handler;
} TrainerSite;

static const TrainerSite sites[] = {
    {rva_title_bind,        0xa9bd7bfd, "trainer.Title.CreateBind",          title_bind},
    {rva_title_scene,       0xd10143ff, "trainer.Title.LoadTitleScene",      title_scene},
    {rva_deserialize_begin, 0xa9ba7bfd, "trainer.Save.Deserialize",          deserialize_begin},
    {rva_deserialize_end,   0x120002e0, "trainer.Save.DeserializeResult",    deserialize_end},
    {rva_map_create,        0xa9bb7bfd, "trainer.Map.OnCreate",              map_create},
    {rva_hub_create,        0xfc1d0fe8, "trainer.Hub.OnCreate",              hub_create},
    {rva_world_create,      0xa9bd7bfd, "trainer.Gmap.OnCreate",             world_create},
    {rva_user_reset,        0xa9ba7bfd, "trainer.User.ResetForGame",         user_reset},
    {rva_user_deserialize,  0xd101c3ff, "trainer.User.OnDeserialize",        user_deserialize},
    {0x01a39f74,            0x2a0103e0, "experience source",                 NULL},
    {0x01a39f78,            0x2a1303e1, "trainer.ExperienceAward",           scale_experience},
    {0x01a3a024,            0x2a0103e0, "SP source",                         NULL},
    {0x01a3a028,            0x2a0803e1, "trainer.SpAward",                   scale_sp},
};

void engage_install_trainer(const NsoModule *mods, int nmods, Island *isl, int nisl) {
    static const uint8_t build_id[32] = {0x8c,0x08,0xb9,0x71,0x9e,0x08,0x5f,0x91,
                                         0x84,0x7b,0x5e,0x0f,0x93,0x5d,0x94,0x88};
    const NsoModule *main = NULL;
    for (int i = 0; i < nmods; ++i)
        if (strcmp(mods[i].name, "main") == 0) main = &mods[i];
    if (!main || memcmp(main->build_id, build_id, sizeof build_id) != 0 || main->text_off != 0) {
        som_log("trainer: unsupported game image");
        return;
    }
    for (size_t i = 0; i < sizeof sites / sizeof sites[0]; ++i) {
        const TrainerSite *s = &sites[i];
        if ((uint64_t)s->rva + 4 > main->text_size ||
            *(const uint32_t *)(uintptr_t)(main->base + s->rva) != s->instruction) {
            som_log("trainer: unsupported instruction at %s (main+0x%x)", s->name, s->rva);
            return;
        }
    }
    for (size_t i = 0; i < sizeof sites / sizeof sites[0]; ++i) {
        const TrainerSite *s = &sites[i];
        if (s->handler && !hook_site(main->base + s->rva, s->name, s->handler, 0, isl, nisl)) {
            /* All earlier callbacks remain transparent until ready is set. */
            som_log("trainer: could not register %s", s->name);
            return;
        }
    }
    engage_trainer_set_base(main->base);
    atomic_store_explicit(&ready, 1, memory_order_release);
    engage_install_cheats(main, isl, nisl);
    som_log("trainer: Engage 2.0.0 resources, roster and award multipliers ready");
}
