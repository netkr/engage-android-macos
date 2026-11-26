/* Host regression. Link this with the two sources produced by stage_data.py
 * and pthreads. The test uses the real Android relocation and roster code. */
#include <assert.h>
#include <stdarg.h>
#include <stdio.h>
#include "trainer_data.h"
#include "trainer_memory.h"
#include "trainer_unit_sp.h"

typedef struct {
    uint64_t header[2];
    int32_t length;
    uint16_t chars[4];
} IlString;

static struct {
    uint64_t pool_got, pool_type, klass[24], fields[2];
    uint64_t units[4+250], forces[4+8];
    uint64_t player_force[5], absent_force[5];
    uint64_t units_data[3][34], person[2][5], status[3];
    IlString names[2];
} data;

static int sp[2] = {312, 23}, writes;
volatile uint64_t g_map_epoch;
static int map_visible;

void guest_query(uint64_t address, MemInfo *out) {
    *out = (MemInfo){0};
    uint64_t base = (uintptr_t)&data;
    if (address >= base && address - base < sizeof data) {
        out->base = base;
        out->size = sizeof data;
        if (map_visible) out->perm = PERM_R;
    }
}

uint64_t rt_call(GuestCtx *guest, uint64_t address, int argc, ...) {
    assert(guest && argc >= 2);
    va_list args;
    va_start(args, argc);
    uintptr_t unit = va_arg(args, uint64_t);
    int i = unit == (uintptr_t)data.units_data[1];
    assert(unit == (uintptr_t)data.units_data[i]);
    uint64_t rva = address - engage_trainer_main_base;
    uint64_t result;
    if (rva == 0x01a54d50) {
        assert(argc == 2);
        result = sp[i];
    } else {
        assert(rva == 0x01a0e090 && argc == 3);
        sp[i] = va_arg(args, uint64_t);
        ++writes;
        result = 0;
    }
    assert(va_arg(args, uint64_t) == 0);
    va_end(args);
    return result;
}

int main(void) {
    uint64_t base = (uintptr_t)&data - 0x0628fb88;
    assert(base != UINT64_C(0x7000000000));
    engage_trainer_set_base(base);

    uintptr_t end = (uintptr_t)&data + sizeof data;
    assert(!trainer_readable(end-4, 4));
    map_visible = 1;  /* a new mapping does not bump the Somniel epoch */
    assert(trainer_readable(end-4, 4));
    assert(!trainer_readable(end-4, 8));
    assert(!trainer_readable(0, 8) && !trainer_readable(UINT64_MAX-1, 8));
    assert(!trainer_readable(end, 8));
    map_visible = 0;
    ++g_map_epoch;
    assert(!trainer_readable(end-4, 4));
    map_visible = 1;

    data.pool_got = (uintptr_t)&data.pool_type;
    data.pool_type = (uintptr_t)data.klass;
    data.klass[0xb8/8] = (uintptr_t)data.fields;
    data.fields[0] = (uintptr_t)data.units;
    data.fields[1] = (uintptr_t)data.forces;
    data.units[3] = 250;
    data.forces[3] = 8;
    data.forces[4] = (uintptr_t)data.player_force;
    data.forces[4+3] = (uintptr_t)data.absent_force;
    data.absent_force[4] = 3;
    for (int i = 0; i < 250; ++i)
        data.units[4+i] = (uintptr_t)data.units_data[i < 2 ? i : 2];
    for (int i = 0; i < 2; ++i) {
        uint64_t *unit = data.units_data[i];
        unit[0x10/8] = (uintptr_t)data.status;
        unit[0x38/8] = 400 + i;
        unit[0x40/8] = (uintptr_t)data.person[i];
        unit[0x50/8] = data.forces[i ? 7 : 4];
        unit[0x88/8] = i+1;
        data.person[i][4] = (uintptr_t)&data.names[i];
    }
    data.names[0] = (IlString){.length=1, .chars={0x795e}};
    data.names[1] = (IlString){.length=2, .chars={0xd83e,0xdd8a}};
    GuestCtx guest = {0};
    TrainerSpRow rows[2];
    int applied = 0;
    assert(trainer_unit_sp_read(&guest, rows, 2, 0, 0, &applied) == 2);
    assert(!strcmp(rows[0].name, "\xe7\xa5\x9e") && !strcmp(rows[1].name, "\xf0\x9f\xa6\x8a"));
    assert(rows[0].sp == 312 && rows[1].sp == 23);
    uint64_t id = rows[1].id;
    assert(trainer_unit_sp_read(&guest, rows, 2, id, 9999, &applied) == 2);
    assert(applied && writes == 1 && rows[0].sp == 312 && rows[1].sp == 9999);
    assert(trainer_unit_sp_read(&guest, rows, 2, id, 10000, &applied) == 2 && !applied);
    assert(trainer_unit_sp_read(&guest, rows, 2, id, -1, &applied) == 2 && !applied);
    ++data.units_data[1][0x38/8];   /* a new character occupies the same pool slot */
    assert(trainer_unit_sp_read(&guest, rows, 2, id, 0, &applied) == 2 && !applied);
    id = rows[0].id;
    data.units_data[1][0x88/8] = 1; /* reject the entire inconsistent roster before writing */
    assert(trainer_unit_sp_read(&guest, rows, 2, id, 0, &applied) == 0 && !applied);
    assert(writes == 1 && sp[0] == 312 && sp[1] == 9999);
    puts("PASS: relocated roster, two Unicode names, one SP edit, bounds, stale identity and region invalidation");
    return 0;
}
