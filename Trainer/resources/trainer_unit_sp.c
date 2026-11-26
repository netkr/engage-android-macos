#include "cpu.h"
#include "trainer_unit_sp.h"
#include "utf16.h"

extern uint64_t rt_call(Cpu *, uint64_t, int, ...);

// Engage 2.0.0, App.UnitPool.Initialize and App.Force.GetMaskOnSortie.
enum { UNIT_MAX = 250, FORCE_COUNT = 8, PLAYER = 0, ABSENT = 3 };

// The game's UnitPool.Get accepts a one-based unit index. Check both of its
// backing arrays before calling into any Unit. These statics can be absent
// during initialization even when GameUserData already exists.
static int unit_arrays(uint64_t *units, uint64_t *forces) {
    uint64_t slot = LD64(UINT64_C(0x700628fb88));
    if (!slot || (slot & 7)) return 0;
    uint64_t klass = LD64(slot);
    if (!klass || (klass & 7)) return 0;
    uint64_t fields = LD64(klass + 0xb8);
    if (!fields) return 0;
    *units = LD64(fields);
    *forces = LD64(fields + 8);
    return *units && *forces && LD32(*units + 0x18) == UNIT_MAX &&
           LD32(*forces + 0x18) == FORCE_COUNT;
}

static uint64_t array_at(uint64_t array, int index) {
    return LD64(array + 0x20 + sizeof(uint64_t) * index);
}

static int read_name(uint64_t string, TrainerSpRow *row) {
    if (!string) return 0;
    int32_t length = (int32_t)LD32(string + 0x10);
    if (length < 1) return 0;
    return utf16_to_utf8((const uint16_t *)(uintptr_t)(string + 0x14),
                         (size_t)length, row->name, sizeof(row->name)) != 0;
}

// Unit.CreateImpl2 and UnitPool.DeserializeImpl assign the game's Ident from
// PID, class and pool slot. Use the immutable PersonData record in the rare
// case of a zero Ident. Both forms remain stable when sorting or deploying.
static uint64_t row_id(uint64_t unit, uint64_t person, int index) {
    uint32_t ident = LD32(unit + 0x38);
    if (ident) return ((uint64_t)ident << 8) | (uint64_t)index;
    return (UINT64_C(1) << 63) | (person << 8) | (uint64_t)index;
}

static int unit_sp(Cpu *c, uint64_t unit) {
    return (int32_t)rt_call(c, UINT64_C(0x7001a54d50), 2, unit, UINT64_C(0));
}

int trainer_unit_sp_read(Cpu *c, TrainerSpRow *rows, int capacity,
                         uint64_t edit_id, int edit_value, int *applied) {
    if (!applied) return 0;
    *applied = 0;
    uint64_t units, forces;
    if (!c || !rows || capacity < 1 || !unit_arrays(&units, &forces)) return 0;

    uint64_t player = array_at(forces, PLAYER), absent = array_at(forces, ABSENT);
    if (!player || !absent || player == absent ||
        LD32(player + 0x20) != PLAYER || LD32(absent + 0x20) != ABSENT) return 0;

    int count = 0, selected = -1;
    uint64_t target = 0;
    for (int i = 0; i < UNIT_MAX; ++i) {
        uint64_t unit = array_at(units, i);
        // Initialize constructs every slot, including the unused objects.
        if (!unit) return 0;
        uint64_t force = LD64(unit + 0x50);
        if (force != player && force != absent) continue;
        int index = i + 1;
        // Unit.get_Index must refer back to this exact slot. This also rejects
        // duplicated active units before a pending edit can reach the setter.
        if (LD8(unit + 0x88) != index) return 0;
        uint64_t status = LD64(unit + 0x10);
        if (!status) return 0;
        // App.Unit.Status flags Guest, DisposGuset, Summon and DeadMask.
        const uint64_t excluded = UINT64_C(0x600000) | UINT64_C(0x200000000000) |
                                  UINT64_C(0x10000a00);
        if (LD64(status + 0x10) & excluded) continue;
        uint64_t person = LD64(unit + 0x40);
        if (!person || count == capacity) return 0;

        TrainerSpRow *row = &rows[count];
        row->id = row_id(unit, person, index);
        row->sp = unit_sp(c, unit);
        if (row->sp < 0 || row->sp > TRAINER_SP_MAX) return 0;
        // Unit.GetName handles the named protagonist and uses the active game
        // language. Its disguise check accesses the unit's private skill array.
        uint64_t name = LD64(unit + 0xf0) ?
            rt_call(c, UINT64_C(0x7001a22770), 2, unit, UINT64_C(0)) : 0;
        if (!read_name(name, row) && !read_name(LD64(person + 0x20), row)) return 0;
        if (row->id == edit_id) {
            if (selected >= 0) return 0;
            selected = count;
            target = unit;
        }
        ++count;
    }

    // Enumerate the complete pool first. A stale selection, wrong character,
    // undersized output or incomplete snapshot must never trigger a setter.
    if (selected >= 0 && edit_value >= 0 && edit_value <= TRAINER_SP_MAX) {
        rt_call(c, UINT64_C(0x7001a0e090), 3, target, (uint64_t)edit_value, UINT64_C(0));
        rows[selected].sp = unit_sp(c, target);
        *applied = rows[selected].sp == edit_value;
    }
    return count;
}
