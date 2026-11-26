"""Bind the shared Adreno 650 light function to the verified window shader."""

import re


# The existing module assigns different numeric IDs to its inputs, registers,
# constants and types. The assembler also found different free IDs for some of
# the added instructions. Keep both sets of IDs equal to the tested binary.
WINDOW_IDS = {
    55: 52, 57: 54, 62: 61, 63: 65, 79: 78, 86: 81,
    102: 104, 104: 106, 106: 102, 166: 168, 168: 166, 173: 174,
    **{source: source - 1 for source in range(177, 264, 2)},
    574: 578, 576: 580, 578: 582, 581: 583, 585: 587, 588: 590,
    601: 595, 632: 629, 742: 737, 777: 772, 781: 776,
    1061: 1062, 1125: 1113, 1143: 1146, 1158: 1161, 1161: 1131,
    1307: 1342, 1308: 1343, 1313: 1348, 1645: 1678, 1667: 1633,
    1690: 1713, 1698: 1796, 1788: 1799, 1791: 1802, 1801: 1807,
    1804: 1810, 1845: 1705, 1865: 1867, 1866: 1868, 2042: 2046,
    2395: 2357, 2404: 2366, 2867: 2869, 2917: 2924, 2967: 2979,
}


def window_delta(assembly: str) -> str:
    """Remap numeric SPIR-V IDs in one pass, preserving literal operands."""
    def replace_id(match):
        old = int(match.group(1))
        return f"%{WINDOW_IDS.get(old, old)}"

    return re.sub(r"%(\d+)\b", replace_id, assembly)
