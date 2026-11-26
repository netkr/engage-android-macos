"""Adapt the desktop resource and unit-SP service to Somniel's GuestCtx ABI."""
from pathlib import Path


RESOURCES = Path(__file__).resolve().parents[3] / "Trainer/resources"


def replace_once(text, before, after):
    if text.count(before) != 1:
        raise ValueError(f"Unrecognized trainer source near {before!r}")
    return text.replace(before, after)


def stage_trainer_data(cpp, work):
    target = Path(work) / "trainer-data"
    target.mkdir(parents=True, exist_ok=True)
    def write(name, source):
        path = target / name
        path.write_text(source, encoding="utf-8")
        return path

    def load(name):
        return (RESOURCES / name).read_text(encoding="utf-8")

    for name in ("trainer_resources.h", "trainer_sp.h", "trainer_unit_sp.h"):
        header = load(name).replace("struct Cpu", "struct GuestCtx")
        header = header.replace("trainer_game_event", "engage_trainer_event")
        write(name, header)

    def adapt(name):
        text = replace_once(load(name), '#include "cpu.h"', '#include "trainer_memory.h"')
        text = replace_once(text, "extern uint64_t rt_call(Cpu *, uint64_t, int, ...);", "")
        return text.replace("Cpu *", "GuestCtx *").replace("rt_call(c,", "trainer_call(c,")

    resources = adapt("trainer_resources.c")
    resources = replace_once(resources, "#define WIN32_LEAN_AND_MEAN\n#include <windows.h>", "")
    resources = replace_once(resources, "static SRWLOCK lock = SRWLOCK_INIT;",
                             "uint64_t engage_trainer_main_base;\nstatic pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;")
    for before, after in (("ULONGLONG", "uint64_t"), ("GetTickCount64()", "trainer_millis()"),
                          ("AcquireSRWLockExclusive(", "pthread_mutex_lock("),
                          ("ReleaseSRWLockExclusive(", "pthread_mutex_unlock(")):
        resources = resources.replace(before, after)
    resources = replace_once(resources, "LD64(0x70062840f0ull)",
                             "LD64(trainer_main_address(UINT64_C(0x70062840f0)))")
    # Somniel rt_call itself preserves its caller's architectural registers.
    resources = replace_once(resources, "    Cpu original = *c;\n", "")
    resources = replace_once(resources, "    *c = original;\n    rt_fpcr_sync(c);\n", "")
    resources = replace_once(resources, "uint64_t engage_trainer_main_base;",
                             "static _Thread_local int manual_write;\n"
                             "int engage_trainer_manual_write(void) { return manual_write; }\n"
                             "uint64_t engage_trainer_main_base;")
    setter = "trainer_call(c, resource[field].set, 3, fresh.user, (uint64_t)target, UINT64_C(0));"
    resources = replace_once(resources, setter, "++manual_write;\n        " + setter + "\n        --manual_write;")
    resources = replace_once(resources, "void trainer_game_event(GuestCtx *c, uint64_t pc) {",
                             "void engage_trainer_event(GuestCtx *c, uint64_t pc) {\n"
                             "    if (!engage_trainer_main_base || !c) return;")
    resources += """
void engage_trainer_set_base(uint64_t main_base) {
    pthread_mutex_lock(&lock);
    engage_trainer_main_base = main_base;
    invalidate();
    scene_created = loading_save = gameplay = 0;
    last_query = sp_query = 0;
    pthread_mutex_unlock(&lock);
}
"""

    roster = adapt("trainer_unit_sp.c")
    roster = replace_once(roster, "LD64(UINT64_C(0x700628fb88))",
                          "LD64(trainer_main_address(UINT64_C(0x700628fb88)))")
    roster = replace_once(roster, "if (length < 1) return 0;",
                          "if (length < 1) return 0;\n"
                          "    if (length > (int32_t)sizeof(row->name)) length = sizeof(row->name);\n"
                          "    if (!trainer_readable(string + 0x14, (size_t)length * sizeof(uint16_t))) return 0;")
    cheats_dir = RESOURCES.parent / "cheats"
    for name in ("trainer_cheats.c", "trainer_cheats.h"):
        source = (cheats_dir / name).read_text(encoding="utf-8")
        source = replace_once(source, "__declspec(dllexport)", "")
        if name.endswith(".c"):
            source += "\nconst _Atomic int *engage_cheat_option(int slot) { return &options[slot]; }\n"
        write(name, source)
    return [write("trainer_resources.c", resources), write("trainer_unit_sp.c", roster),
            target / "trainer_cheats.c"]
