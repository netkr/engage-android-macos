"""Stage the ARM counter compatibility path against the pinned Somniel source."""
from pathlib import Path


def replace_once(text, old, new):
    if text.count(old) != 1:
        raise ValueError(f"Unsupported upstream clock source at {old!r}")
    return text.replace(old, new)


def stage_clock_sources(cpp, work):
    staged = []
    for filename in ("guest.c", "spike.c", "svc.c", "patcher.c"):
        text = (cpp / filename).read_text(encoding="utf-8")
        if filename in ("guest.c", "spike.c"):
            variable = "freq" if filename == "guest.c" else "frq"
            text = replace_once(text, f'__asm__ volatile("mrs %0, cntfrq_el0" : "=r"({variable}));',
                                f"{variable} = engage_counter_frequency();")
        if filename in ("guest.c", "svc.c"):
            text = replace_once(text, '__asm__ volatile("isb; mrs %0, cntvct_el0" : "=r"(v));',
                                'v = engage_counter_read();')
        if filename == "patcher.c":
            signature = "void patch_text(uint64_t text, size_t size, Island *isl, int nisl, PatchStats *st) {"
            helper = Path(__file__).with_name("portable_clock_patch.inc").read_text(encoding="utf-8")
            text = replace_once(text, signature, helper + "\n" + signature +
                                "\n    const int portable = engage_clock_translated();")
            marker = "        uint32_t rt = w & 31;"
            text = replace_once(text, marker, marker + """
        if (portable && patch_portable_clock(site, w, rt, isl, nisl)) {
            st->cntpct++;
            continue;
        }""")
        output = work / filename
        output.write_text('#include "portable_clock.h"\n' + text, encoding="utf-8")
        staged.append(output)
    return staged
