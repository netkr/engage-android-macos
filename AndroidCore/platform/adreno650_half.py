"""Binary16 conversions for verified Adreno 650 world map shaders.

Shader identifiers are the unused registers of the exact module selected by
SHA-256. The GPU retains the original light loop, cubemap LOD and materials.
The integer instructions explicitly preserve subnormals, ties to even, signed
zero, infinity and NaN. For NaNs, the pack operation sets the quiet bit.
"""


import re
from typing import NamedTuple


HALF_DELTA = """
%643 = OpExtInstImport "GLSL.std.450"
%1 = OpTypeInt 32 0
%4 = OpTypeFloat 32
OpNop
%12 = OpConstant %1 1
%18 = OpConstant %1 10
%20 = OpConstant %1 13
%22 = OpConstant %1 16
%24 = OpConstant %1 23
%26 = OpConstant %1 31
%28 = OpConstant %1 102
%33 = OpConstant %1 103
%38 = OpConstant %1 112
%40 = OpConstant %1 113
%42 = OpConstant %1 126
%44 = OpConstant %1 143
%46 = OpConstant %1 255
%48 = OpConstant %1 512
%53 = OpConstant %1 1023
%55 = OpConstant %1 4095
%57 = OpConstant %1 31744
%60 = OpConstant %1 32768
%62 = OpConstant %1 65535
%64 = OpConstant %1 8388607
%66 = OpConstant %1 8388608
%68 = OpConstant %1 939524096
%70 = OpConstant %1 2147483647
%72 = OpConstant %1 2139095040
%75 = OpTypeFunction %1 %4
%82 = OpTypeFunction %1 %196
%84 = OpTypeFunction %4 %1
%88 = OpTypeFunction %196 %1

OpNop

%94 = OpFunction %1 DontInline %75 ; halfPackOne
%96 = OpFunctionParameter %4
%98 = OpLabel
%100 = OpBitcast %1 %96
%102 = OpShiftRightLogical %1 %100 %22
%104 = OpBitwiseAnd %1 %102 %60
%106 = OpBitwiseAnd %1 %100 %70
%108 = OpShiftRightLogical %1 %106 %24
%110 = OpBitwiseAnd %1 %106 %64
; Normal half values, rounded to nearest with ties to even. Rounding can carry to infinity.
%112 = OpShiftRightLogical %1 %106 %20
%116 = OpBitwiseAnd %1 %112 %12
%118 = OpIAdd %1 %55 %116
%120 = OpIAdd %1 %106 %118
%122 = OpISub %1 %120 %68
%124 = OpShiftRightLogical %1 %122 %20
; Subnormal half values with explicit hidden bit and bounded variable shift.
%126 = OpExtInst %1 %643 UClamp %108 %28 %38
%128 = OpISub %1 %42 %126
%130 = OpBitwiseOr %1 %110 %66
%132 = OpShiftRightLogical %1 %130 %128
%134 = OpBitwiseAnd %1 %132 %12
%136 = OpISub %1 %128 %12
%138 = OpShiftLeftLogical %1 %12 %136
%140 = OpISub %1 %138 %12
%142 = OpIAdd %1 %140 %134
%144 = OpIAdd %1 %130 %142
%147 = OpShiftRightLogical %1 %144 %128
%149 = OpUGreaterThanEqual %114 %108 %28
%152 = OpSelect %1 %149 %147 %1753
%154 = OpUGreaterThanEqual %114 %108 %40
%156 = OpSelect %1 %154 %124 %152
; Infinity and NaNs, choosing a quiet NaN and keeping the highest payload bits.
%158 = OpShiftRightLogical %1 %110 %20
%160 = OpBitwiseOr %1 %158 %48
%162 = OpBitwiseOr %1 %160 %57
%164 = OpIEqual %114 %108 %46
%166 = OpINotEqual %114 %110 %1753
%168 = OpLogicalAnd %114 %164 %166
%170 = OpSelect %1 %168 %162 %57
%172 = OpUGreaterThanEqual %114 %108 %44
%174 = OpSelect %1 %172 %170 %156
%176 = OpBitwiseOr %1 %174 %104
OpReturnValue %176
OpFunctionEnd
%92 = OpFunction %1 DontInline %82 ; halfPack
%178 = OpFunctionParameter %196
%180 = OpLabel
%182 = OpCompositeExtract %4 %178 0
%184 = OpCompositeExtract %4 %178 1
%186 = OpFunctionCall %1 %94 %182
%188 = OpFunctionCall %1 %94 %184
%190 = OpShiftLeftLogical %1 %188 %22
%192 = OpBitwiseOr %1 %186 %190
OpReturnValue %192
OpFunctionEnd
%194 = OpFunction %4 DontInline %84 ; halfUnpackOne
%198 = OpFunctionParameter %1
%200 = OpLabel
%202 = OpBitwiseAnd %1 %198 %60
%205 = OpShiftLeftLogical %1 %202 %22
%207 = OpShiftRightLogical %1 %198 %18
%209 = OpBitwiseAnd %1 %207 %26
%211 = OpBitwiseAnd %1 %198 %53
%213 = OpShiftLeftLogical %1 %211 %20
%215 = OpIAdd %1 %209 %38
%217 = OpShiftLeftLogical %1 %215 %24
%219 = OpBitwiseOr %1 %217 %213
; Normalize a subnormal half by its highest active mantissa bit.
%221 = OpBitwiseOr %1 %211 %12
%223 = OpExtInst %1 %643 FindUMsb %221
%225 = OpIAdd %1 %33 %223
%227 = OpShiftLeftLogical %1 %225 %24
%229 = OpISub %1 %24 %223
%231 = OpShiftLeftLogical %1 %211 %229
%233 = OpBitwiseAnd %1 %231 %64
%235 = OpBitwiseOr %1 %233 %227
%237 = OpIEqual %114 %211 %1753
%239 = OpSelect %1 %237 %1753 %235
%241 = OpIEqual %114 %209 %1753
%243 = OpSelect %1 %241 %239 %219
%245 = OpBitwiseOr %1 %213 %72
%247 = OpIEqual %114 %209 %26
%249 = OpSelect %1 %247 %245 %243
%251 = OpBitwiseOr %1 %205 %249
%253 = OpBitcast %4 %251
OpReturnValue %253
OpFunctionEnd
%90 = OpFunction %196 DontInline %88 ; halfUnpack
%255 = OpFunctionParameter %1
%257 = OpLabel
%259 = OpShiftRightLogical %1 %255 %22
%261 = OpFunctionCall %4 %194 %255
%263 = OpFunctionCall %4 %194 %259
%265 = OpCompositeConstruct %196 %261 %263
OpReturnValue %265
OpFunctionEnd
"""


class HalfLayout(NamedTuple):
    source_ids: dict
    available_ids: tuple
    declarations_offset: int
    functions_offset: int
    delta_sha: str
    pack_sites: tuple
    unpack_sites: tuple


# Each exact translation has its own unused register IDs and intrinsic sites.
# The canonical fir material already uses the register IDs in HALF_DELTA.
HALF_LAYOUTS = {
    "81bf43c150f04cce": HalfLayout(
        source_ids={196: 173, 643: 628, 114: 104, 1753: 1846},
        available_ids=(
            12, 18, 20, 22, 24, 26, 28, 33, 38, 40, 42, 44, 46, 48,
            50, 55, 57, 59, 62, 64, 66, 68, 70, 72, 74, 77, 84, 86,
            88, 90, 92, 94, 96, 98, 100, 102, 106, 108, 110, 112, 114, 116,
            118, 120, 122, 124, 126, 129, 132, 134, 136, 138, 140, 142, 144, 146,
            148, 150, 152, 154, 156, 158, 160, 162, 164, 168, 171, 175, 177, 179,
            181, 183, 185, 187, 189, 191, 193, 195, 197, 199, 201, 203, 205, 207,
            209, 211, 213, 215, 217, 219, 221, 223, 225, 227, 229, 231, 233, 235,
            237, 239, 241, 243, 245, 247, 249, 251, 253, 255, 257, 259, 261, 263,
            265,
        ),
        declarations_offset=2592, functions_offset=16134,
        delta_sha="ea10f9311b79019f9a58ef62a79e409c591bcdadbfc3063c977e40f25cfe9d0a",
        pack_sites=(
            (9725, 1762), (9956, 1809), (10057, 1830), (12349, 2282), (13005, 2405),
            (13074, 2418), (13143, 2431),
        ),
        unpack_sites=(
            (9709, 1759), (9965, 1811), (10036, 1826), (12294, 2272), (12325, 2278),
            (12939, 2393), (12962, 2397), (12981, 2401), (13035, 2411), (13058, 2415),
            (13087, 2420), (13119, 2427), (14215, 2627), (14238, 2631), (14450, 2671),
            (15243, 2812), (15497, 2862), (15751, 2912),
        ),
    ),
    "d8af1c184f3c669e": HalfLayout(
        source_ids={196: 713, 643: 464, 114: 89, 1753: 1448},
        available_ids=(
            12, 18, 20, 22, 24, 26, 28, 33, 35, 40, 42, 44, 46, 48,
            50, 53, 55, 57, 59, 61, 63, 65, 68, 75, 77, 79, 81, 83,
            87, 85, 91, 93, 95, 97, 99, 101, 103, 105, 107, 109, 111, 113,
            115, 118, 121, 123, 125, 127, 129, 131, 133, 135, 137, 139, 141, 143,
            145, 148, 150, 152, 156, 158, 160, 162, 164, 166, 168, 170, 172, 174,
            176, 178, 180, 182, 184, 186, 188, 190, 192, 194, 196, 198, 200, 202,
            204, 206, 208, 210, 212, 214, 216, 218, 220, 222, 224, 226, 228, 230,
            232, 234, 236, 238, 240, 242, 244, 246, 248, 250, 252, 254, 256, 258,
            260,
        ),
        declarations_offset=1796, functions_offset=11373,
        delta_sha="b84a4e65ba48067565ad387b7a986f61b00874cbcc696be0c43690247cf39175",
        pack_sites=(
            (6012, 1111), (7665, 1431), (7718, 1441), (9632, 1823), (9784, 1853),
        ),
        unpack_sites=(
            (7702, 1438), (9604, 1818), (9695, 1836), (9760, 1849), (10267, 1942),
            (10377, 1961), (10548, 1990),
        ),
    ),
    "f2e8e1cd78fbde2f": HalfLayout(
        source_ids={},
        available_ids=(),
        declarations_offset=2468, functions_offset=15524,
        delta_sha="ecaa679a40a5355b932985f58a660e597883825d6cdeffdf11ee457b92685f02",
        pack_sites=(
            (8685, 1594), (9290, 1707), (9463, 1739), (11740, 2188), (12290, 2291),
            (12375, 2307), (12460, 2323),
        ),
        unpack_sites=(
            (8669, 1591), (9386, 1723), (11685, 2178), (11716, 2184), (12243, 2282),
            (12270, 2287), (12320, 2297), (12351, 2303), (12396, 2311), (12436, 2319),
            (13235, 2461), (13931, 2588), (14097, 2620), (14627, 2716), (14872, 2764),
            (15117, 2812), (15132, 2815), (15191, 2828), (15219, 2834),
        ),
    ),
}


def half_edits(key, work, shader_tools, assemble_delta):
    layout = HALF_LAYOUTS[key]
    ids = dict(layout.source_ids)
    if layout.available_ids:
        body = HALF_DELTA.split("OpNop", 1)[1]
        local_ids = sorted(int(v) for v in re.findall(r"^%(\d+) =", body, re.M))
        if len(local_ids) != len(layout.available_ids):
            raise ValueError("Unexpected number of binary16 helper registers")
        ids.update(zip(local_ids, layout.available_ids))
    def mapped(identifier):
        return ids.get(identifier, identifier)
    assembly = re.sub(r"%(\d+)", lambda m: f"%{mapped(int(m[1]))}", HALF_DELTA)
    declarations, functions = assemble_delta(assembly, work, shader_tools, layout.delta_sha, (112, 426))
    edits = [("half_types", declarations, layout.declarations_offset, 0)]
    for sites, result_type, function in ((layout.pack_sites, 1, 92), (layout.unpack_sites, 196, 90)):
        for offset, result in sites:
            # Each six-word OpExtInst consumes the vector or word immediately
            # preceding its result ID in these verified shader translations.
            call = [0x00050039, mapped(result_type), result, mapped(function), result - 1]
            edits.append((f"half_{result}", call, offset, 6))
    edits.append(("half_functions", functions, layout.functions_offset, 0))
    return sorted(edits, key=lambda edit: edit[2])
