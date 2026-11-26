#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdlib.h>
#include "cpu.h"
#include "trainer_resources.h"
#include "trainer_unit_sp.h"
#include "trainer_sp.h"

extern uint64_t rt_call(Cpu *, uint64_t, int, ...);

// Engage 2.0.0, NSO build 8c08b9719e085f91847b5e0f935d9488.
// From Assembly-CSharp's GameUserData property methods in IL2CPP metadata v27.
// Argument 0 is the instance, followed by the optional int and the MethodInfo*.
static const struct { uint64_t get, set; int max; } resource[] = {
    {0x700250e440, 0x700250e450, 9999999}, // Gold
    {0x700250ecb0, 0x700250ecc0, 9999999}, // PieceOfBond, including its lifetime counter
    {0x700250e590, 0x700250e640, 9999},    // RefineIron
    {0x700250e7f0, 0x700250e8a0, 9999},    // RefineSteel
    {0x700250ea50, 0x700250eb00, 9999},    // RefineSilver
};

typedef struct {
    uint64_t user;
    uint64_t identifier;
    uint64_t chapter;
    int sequence;
} SaveContext;

static SRWLOCK lock = SRWLOCK_INIT;
static SaveContext context;
static uint64_t generation = 1, pending_token;
static int scene_created, loading_save, gameplay;
static int available, values[5], pending_field, pending_value, status;
static ULONGLONG last_sample, last_query, last_request;
static TrainerSpRow sp_rows[TRAINER_SP_CAPACITY];
static int sp_count, sp_status, sp_value;
static uint64_t sp_token, sp_id;
static ULONGLONG sp_query, sp_sample, sp_request;

// Milliseconds. Stop polling the game when its resource panel is closed.
enum { POLL_INTERVAL = 200, TIMEOUT = 1500 };

static void invalidate(void) {
    ++generation;
    context = (SaveContext){0};
    available = 0;
    last_sample = 0;
    sp_count = 0;
    sp_sample = 0;
    sp_token = 0;
    if (sp_status != -1) sp_status = sp_status == 1 ? -1 : 0;
    pending_token = 0;
    if (status != -1) status = status == 1 ? -1 : 0;
}

static void expire(ULONGLONG now) {
    if ((available && now - last_sample > TIMEOUT) ||
        (status == 1 && now - last_request > TIMEOUT) ||
        (sp_status == 1 && now - sp_request > TIMEOUT))
        invalidate();
}

int trainer_sp_roster(TrainerSpRow *rows, int capacity, uint64_t *token) {
    if (!token) return 0;
    *token = 0;
    if (!rows || capacity <= 0) return 0;
    AcquireSRWLockExclusive(&lock);
    sp_query = GetTickCount64();
    expire(sp_query);
    int count = available && sp_query - sp_sample <= TIMEOUT ? sp_count : 0;
    if (count > capacity) count = capacity;
    memcpy(rows, sp_rows, count * sizeof(*rows));
    *token = count ? generation : 0;
    ReleaseSRWLockExclusive(&lock);
    return count;
}

int trainer_sp_apply(uint64_t token, uint64_t id, int value) {
    AcquireSRWLockExclusive(&lock);
    ULONGLONG now = GetTickCount64();
    expire(now);
    int accepted = 0;
    if (sp_status != 1 && available && token == generation && id &&
        now - sp_sample <= TIMEOUT && value >= 0 && value <= TRAINER_SP_MAX) {
        for (int i = 0; i < sp_count; ++i) {
            if (sp_rows[i].id == id) {
                sp_id = id;
                sp_token = token;
                sp_value = value;
                sp_request = now;
                sp_status = 1;
                accepted = 1;
                break;
            }
        }
    }
    if (!accepted && sp_status != 1) sp_status = -1;
    ReleaseSRWLockExclusive(&lock);
    return accepted;
}

int trainer_sp_status(void) {
    AcquireSRWLockExclusive(&lock);
    expire(GetTickCount64());
    int result = sp_status;
    ReleaseSRWLockExclusive(&lock);
    return result;
}

int trainer_snapshot(int out[5], uint64_t *token) {
    if (!out || !token) return 0;
    AcquireSRWLockExclusive(&lock);
    last_query = GetTickCount64();
    expire(last_query);
    int ready = available;
    *token = ready ? generation : 0;
    if (ready) memcpy(out, values, sizeof values);
    ReleaseSRWLockExclusive(&lock);
    return ready;
}

int trainer_apply(int field, int value, uint64_t token) {
    if (field < 0 || field >= 5) return 0;
    AcquireSRWLockExclusive(&lock);
    ULONGLONG now = GetTickCount64();
    expire(now);
    int accept = status != 1 && available && token == generation &&
                 value >= 0 && value <= resource[field].max;
    if (accept) {
        pending_field = field;
        pending_value = value;
        pending_token = token;
        last_request = now;
        status = 1;
    } else if (status != 1) {
        status = -1;
    }
    ReleaseSRWLockExclusive(&lock);
    return accept;
}

int trainer_status(void) {
    AcquireSRWLockExclusive(&lock);
    expire(GetTickCount64());
    int result = status;
    ReleaseSRWLockExclusive(&lock);
    return result;
}

static SaveContext current_save(Cpu *c) {
    // Same closed Singleton<GameUserData> method used by ScriptGame.GoldGet.
    // Its metadata slot initially holds a tagged index. Request normal IL2CPP
    // metadata initialization before passing the resulting MethodInfo to Get.
    uint64_t slot = LD64(0x70062840f0ull);
    SaveContext save = {0};
    if (!slot || (slot & 7)) return save;
    uint64_t method = LD64(slot);
    if (method & 1) {
        rt_call(c, 0x7000492060, 1, slot);
        method = LD64(slot);
    }
    if (!method || (method & 1)) return save;
    uint64_t user = rt_call(c, 0x70001c3b70, 1, method);
    if (!user) return save;
    int sequence = (int)rt_call(c, 0x700250e410, 2, user, UINT64_C(0));
    // Sequences.Sortie through Sequences.Gmap. ChapterSave, Chapter and None
    // include transitions; the title entry events also disable the panel.
    if (sequence < 2 || sequence > 6) return save;
    uint64_t chapter = rt_call(c, 0x700250e490, 2, user, UINT64_C(0));
    uint64_t variables = rt_call(c, 0x700250e430, 2, user, UINT64_C(0));
    if (chapter && variables) {
        save.user = user;
        save.chapter = chapter;
        save.sequence = sequence;
        save.identifier = rt_call(c, 0x700250ee60, 2, user, UINT64_C(0));
    }
    return save;
}

static int same_save(SaveContext a, SaveContext b) {
    return a.user == b.user && a.identifier == b.identifier &&
           a.chapter == b.chapter && a.sequence == b.sequence;
}

static void tick(Cpu *c) {
    ULONGLONG now = GetTickCount64();
    AcquireSRWLockExclusive(&lock);
    expire(now);
    int write = status == 1;
    int sp_write = sp_status == 1;
    int poll_sp = sp_write || (sp_query && now - sp_query <= TIMEOUT);
    int polling = poll_sp || (last_query && now - last_query <= TIMEOUT);
    int sample_due = polling && now - last_sample >= POLL_INTERVAL;
    if (!gameplay || (!write && !sp_write && !sample_due)) {
        ReleaseSRWLockExclusive(&lock);
        return;
    }
    uint64_t sample_generation = generation;
    int field = pending_field, target = pending_value;
    uint64_t requested_id = sp_id;
    int requested_sp = sp_value;
    SaveContext previous = context;
    ReleaseSRWLockExclusive(&lock);

    // The guest's normal Framework.Update owns these objects. rt_call uses
    // this fiber's stack and continuation state and clobbers caller registers.
    Cpu original = *c;
    SaveContext fresh = current_save(c);
    AcquireSRWLockExclusive(&lock);
    expire(GetTickCount64());
    int commit = write && status == 1 && pending_token == generation &&
                 generation == sample_generation && fresh.user && same_save(previous, fresh);
    int commit_sp = sp_write && sp_status == 1 && sp_token == generation &&
                    generation == sample_generation && fresh.user && same_save(previous, fresh);
    ReleaseSRWLockExclusive(&lock);
    if (commit) {
        rt_call(c, resource[field].set, 3, fresh.user, (uint64_t)target, UINT64_C(0));
    }
    int latest[5] = {0};
    TrainerSpRow *roster = NULL;
    int roster_count = 0, sp_applied = 0;
    if (fresh.user) {
        for (int i = 0; i < 5; ++i)
            latest[i] = (int)rt_call(c, resource[i].get, 2, fresh.user, UINT64_C(0));
        if (poll_sp) {
            roster = malloc(sizeof(sp_rows));
            if (roster)
                roster_count = trainer_unit_sp_read(c, roster, TRAINER_SP_CAPACITY,
                                                    commit_sp ? requested_id : 0, requested_sp, &sp_applied);
        }
    }
    *c = original;
    rt_fpcr_sync(c);

    AcquireSRWLockExclusive(&lock);
    if (generation == sample_generation) {
        if (!same_save(context, fresh)) invalidate();
        if (write) status = commit && latest[field] == target ? 2 : -1;
        if (sp_write) sp_status = commit_sp && sp_applied ? 2 : -1;
        if (poll_sp) {
            sp_count = roster_count > 0 && roster_count <= TRAINER_SP_CAPACITY ? roster_count : 0;
            if (sp_count) memcpy(sp_rows, roster, sp_count * sizeof(*roster));
            sp_sample = GetTickCount64();
        }
        context = fresh;
        available = fresh.user != 0;
        memcpy(values, latest, sizeof values);
        last_sample = GetTickCount64();
    }
    ReleaseSRWLockExclusive(&lock);
    free(roster);
}

void trainer_game_event(Cpu *c, uint64_t pc) {
    if (pc == 0x700250d8e0) { // App.Framework.Update -> App.GameTime.Update
        tick(c);
        return;
    }
    AcquireSRWLockExclusive(&lock);
    switch (pc) {
    case 0x70023626a0: // MapSequence.OnCreate
    case 0x70023eba40: // HubSequence.OnCreate
    case 0x7002b39630: // GmapSequence.OnCreate
        scene_created = 1;
        gameplay = !loading_save;
        invalidate();
        break;
    case 0x70022980c0: // TitleSequence.CreateBind
    case 0x7002298220: // TitleSequence.LoadTitleScene
        scene_created = 0;
        loading_save = 0;
        gameplay = 0;
        invalidate();
        break;
    case 0x7002511360: // GameUserData.ResetForGame
        if (!loading_save) scene_created = 0;
        gameplay = 0;
        invalidate();
        break;
    case 0x70022831f0: // GameSaveData.DeserializeData, the common save-file reader
        loading_save = 1;
        gameplay = 0;
        invalidate();
        break;
    case 0x7002518170: // GameUserData.OnDeserialize
        gameplay = 0;
        invalidate();
        break;
    case 0x70022839a0: // Single normal return from DeserializeData: result in w23
        if (loading_save) {
            gameplay = scene_created && (c->x[23] & 1);
            loading_save = 0;
            invalidate();
        }
        break;
    }
    ReleaseSRWLockExclusive(&lock);
}
