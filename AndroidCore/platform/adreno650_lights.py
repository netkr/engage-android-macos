"""Compose the tested Adreno 650 lighting change from an authored SPIR-V delta.

The assembler below only needs the three type/import declarations preceding the
first separator. Each material translation has its own register identifiers.
No game shader, shader cache, or game asset is needed to build the delta.
"""


import hashlib
from pathlib import Path
import struct
import subprocess
import sys
import tempfile

from adreno650_window_ids import window_delta
from adreno650_half import half_edits

EXE = ".exe" if sys.platform == "win32" else ""


# OpNop separates independently inserted instruction ranges and is stripped.
DELTA = """
%632 = OpExtInstImport "GLSL.std.450"
%4 = OpTypeFloat 32
%6 = OpTypeInt 32 1

; Function types and constants
OpNop
%12 = OpTypeFunction %168 %168 %168 %168 %168 %4 %4 ; extra_fn_type
%18 = OpTypePointer Uniform %5 ; extra_uv4p
%20 = OpConstant %6 256 ; extra_c256
%22 = OpConstant %6 512 ; extra_c512
%24 = OpConstant %6 768 ; extra_c768
%26 = OpConstant %6 11 ; extra_i11
%28 = OpConstant %4 8 ; extra_f8
%33 = OpConstant %4 255 ; extra_f255

; Skip the packed light loop
OpNop
%1866 = OpLogicalNotEqual %106 %1865 %1865

; Add the light contribution before the original fog stage
OpNop
%38 = OpCompositeConstruct %168 %1143 %1158 %1179 ; extra_N
%40 = OpCompositeConstruct %168 %1125 %1161 %1164 ; extra_V
%42 = OpCompositeConstruct %168 %1788 %1791 %1845 ; extra_d
%44 = OpCompositeConstruct %168 %1690 %1698 %1667 ; extra_s
%46 = OpFunctionCall %168 %48 %38 %40 %42 %44 %1804 %1801 ; extra_rgb
%50 = OpCompositeConstruct %168 %2867 %2917 %2967 ; extra_orig
%55 = OpFAdd %168 %50 %46 ; extra_sum
%57 = OpCompositeExtract %4 %55 0 ; extra_r
%59 = OpCompositeExtract %4 %55 1 ; extra_g
%62 = OpCompositeExtract %4 %55 2 ; extra_b
OpStore %574 %57
OpStore %576 %59
OpStore %578 %62

; Bounded forward point and spot lighting
; The caller passes the normal-mapped world normal, view vector, diffuse/specular
; colour, roughness^4 and the BRDF normalisation factor. Each draw selects up to
; eight entries from c5. Unity's c4 packs four vec4 tables of 256 entries each
; for position, linear colour, attenuation and spot direction.
; The distance fade is max(0, 1 - (distanceSquared / rangeSquared)^2)^2 /
; distanceSquared. Spot and Lambert factors multiply this, then the diffuse and
; bounded specular terms. The final overlay and fog remain in the parent shader.
OpNop
%48 = OpFunction %168 DontInline %12 ; extra_func
%64 = OpFunctionParameter %168 ; N
%66 = OpFunctionParameter %168 ; V
%68 = OpFunctionParameter %168 ; diffuse
%70 = OpFunctionParameter %168 ; spec
%72 = OpFunctionParameter %4 ; rough4
%74 = OpFunctionParameter %4 ; norm
%76 = OpLabel ; ent
%79 = OpLoad %5 %63 ; pos4
%86 = OpVectorShuffle %168 %79 %79 0 1 2 ; pos
%88 = OpAccessChain %601 %23 %581 %1645 %585 ; ppcnt
%90 = OpAccessChain %601 %29 %581 %777 %581 ; prcnt
%92 = OpLoad %4 %88 ; pcnt
%94 = OpLoad %4 %90 ; rcnt
%96 = OpExtInst %4 %632 FMin %92 %94 ; fcnt
%98 = OpExtInst %4 %632 FClamp %96 %742 %28 ; bounded
%100 = OpConvertFToS %6 %98 ; cnt
%102 = OpAccessChain %601 %21 %581 %1313 %581 ; p_bias
%104 = OpAccessChain %601 %21 %581 %1313 %585 ; p_one
%108 = OpAccessChain %601 %21 %581 %1313 %588 ; p_sub
%110 = OpLoad %4 %102 ; bias
%112 = OpLoad %4 %104 ; one
%114 = OpLoad %4 %108 ; sub
%116 = OpFAdd %4 %72 %110 ; roughbias
OpBranch %118
%118 = OpLabel ; head
%120 = OpPhi %6 %581 %76 %122 %124 ; i
%126 = OpPhi %168 %1307 %76 %128 %124 ; sum
%131 = OpSLessThan %106 %120 %100 ; more
OpLoopMerge %134 %124 None
OpBranchConditional %131 %136 %134
%136 = OpLabel ; body
%138 = OpShiftRightLogical %6 %120 %588 ; group
%140 = OpIAdd %6 %26 %138 ; vec
%142 = OpBitwiseAnd %6 %120 %777 ; comp
%144 = OpAccessChain %601 %23 %581 %140 %142 ; pidx
%146 = OpLoad %4 %144 ; fx
%148 = OpFOrdGreaterThanEqual %106 %146 %742 ; ge
%150 = OpFOrdLessThanEqual %106 %146 %33 ; le
%152 = OpLogicalAnd %106 %148 %150 ; legal
%154 = OpSelect %4 %152 %146 %742 ; validx
%156 = OpConvertFToS %6 %154 ; ix
%158 = OpIAdd %6 %156 %20 ; ic
%160 = OpIAdd %6 %156 %22 ; ia
%162 = OpIAdd %6 %156 %24 ; is
%164 = OpAccessChain %18 %25 %581 %156 ; p_light
%166 = OpAccessChain %18 %25 %581 %158 ; p_color
%170 = OpAccessChain %18 %25 %581 %160 ; p_atten
%173 = OpAccessChain %18 %25 %581 %162 ; p_spot
%177 = OpLoad %5 %164 ; light4
%179 = OpLoad %5 %166 ; col4
%181 = OpLoad %5 %170 ; att4
%183 = OpLoad %5 %173 ; spot4
%185 = OpVectorShuffle %168 %177 %177 0 1 2 ; lp
%187 = OpCompositeExtract %4 %177 3 ; lw
%189 = OpVectorTimesScalar %168 %86 %187 ; p
%191 = OpFSub %168 %185 %189 ; delta
%193 = OpDot %4 %191 %191 ; d2
%195 = OpExtInst %4 %632 FMax %193 %2042 ; ds
%197 = OpExtInst %4 %632 InverseSqrt %195 ; inv
%199 = OpVectorTimesScalar %168 %191 %197 ; L
%201 = OpFAdd %168 %199 %66 ; ht
%203 = OpDot %4 %201 %201 ; hn
%205 = OpExtInst %4 %632 FMax %203 %1061 ; hns
%207 = OpExtInst %4 %632 InverseSqrt %205 ; hi
%209 = OpVectorTimesScalar %168 %201 %207 ; H
%211 = OpCompositeExtract %4 %181 0 ; ax
%213 = OpCompositeExtract %4 %181 2 ; az
%215 = OpCompositeExtract %4 %181 3 ; aw
%217 = OpFMul %4 %195 %211 ; ar
%219 = OpFNegate %4 %217 ; neg
%221 = OpExtInst %4 %632 Fma %217 %219 %781 ; fall
%223 = OpExtInst %4 %632 FMax %742 %221 ; rad
%225 = OpFMul %4 %223 %223 ; rad2
%227 = OpFDiv %4 %225 %195 ; soft
%229 = OpVectorShuffle %168 %183 %183 0 1 2 ; sd
%231 = OpDot %4 %199 %229 ; sl
%233 = OpExtInst %4 %632 Fma %231 %213 %215 ; cut
%235 = OpExtInst %4 %632 FClamp %233 %742 %781 ; clip
%237 = OpFMul %4 %235 %235 ; cone2
%239 = OpDot %4 %64 %199 ; nl
%241 = OpExtInst %4 %632 FClamp %239 %742 %781 ; ndl
%243 = OpFMul %4 %227 %241 ; an
%245 = OpFMul %4 %243 %237 ; strength
%247 = OpDot %4 %64 %209 ; nh
%249 = OpExtInst %4 %632 FClamp %247 %742 %781 ; ndh
%251 = OpFMul %4 %249 %249 ; nh2
%253 = OpExtInst %4 %632 Fma %116 %251 %112 ; d
%255 = OpFMul %4 %253 %253 ; dd
%257 = OpDot %4 %199 %209 ; lh
%259 = OpExtInst %4 %632 FClamp %257 %742 %781 ; ldh
%261 = OpFMul %4 %259 %259 ; lh2
%263 = OpExtInst %4 %632 FMax %261 %2395 ; ls
%265 = OpFMul %4 %74 %263 ; roughden
%267 = OpFMul %4 %265 %255 ; den
%269 = OpExtInst %4 %632 FMax %267 %1061 ; safeDen
%271 = OpFDiv %4 %72 %269 ; q
%273 = OpFAdd %4 %271 %114 ; st
%275 = OpExtInst %4 %632 FClamp %273 %742 %2404 ; stb
%277 = OpVectorTimesScalar %168 %70 %275 ; specular
%279 = OpFAdd %168 %68 %277 ; brdf
%281 = OpVectorTimesScalar %168 %279 %245 ; lit
%283 = OpVectorShuffle %168 %179 %179 0 1 2 ; rgb
%285 = OpFMul %168 %281 %283 ; contribution
%287 = OpIsNan %1308 %285 ; nan
%289 = OpIsInf %1308 %285 ; inf
%291 = OpLogicalOr %1308 %287 %289 ; bad
%293 = OpSelect %168 %291 %1307 %285 ; clean
%295 = OpCompositeConstruct %1308 %152 %152 %152 ; legal3
%297 = OpSelect %168 %295 %293 %1307 ; effective
%128 = OpFAdd %168 %126 %297 ; after
OpBranch %124
%124 = OpLabel ; step
%122 = OpIAdd %6 %120 %585 ; next
OpBranch %118
%134 = OpLabel ; done
OpReturnValue %126
OpFunctionEnd
"""


def _assemble_delta(assembly, work, shader_tools, expected_hash, chunk_sizes=(37, 5, 69, 606)):
    with tempfile.TemporaryDirectory(dir=work) as tmp:
        target = Path(tmp) / "delta.spv"
        subprocess.run([Path(shader_tools) / f"spirv-as{EXE}", "--target-env", "vulkan1.1",
                        "--preserve-numeric-ids", "-o", target, "-"],
                       input=assembly.encode("ascii"), check=True)
        blob = target.read_bytes()
    words = struct.unpack(f"<{len(blob) // 4}I", blob)
    chunks = []
    pos = 5
    while pos < len(words):
        n = words[pos] >> 16
        if not n or pos + n > len(words):
            raise ValueError("Invalid lighting delta instruction")
        if words[pos] == 0x00010000:
            chunks.append([])
        elif chunks:
            chunks[-1].extend(words[pos:pos + n])
        pos += n
    if tuple(map(len, chunks)) != chunk_sizes:
        raise ValueError("Unexpected lighting delta layout")
    payload = b"".join(struct.pack(f"<{len(c)}I", *c) for c in chunks)
    if hashlib.sha256(payload).hexdigest() != expected_hash:
        raise ValueError("Lighting delta differs from the verified device module")
    return chunks


def _emit_delta(work, shader_tools):
    recipes = [
        ("3cffdf61b5fa973a", 65468, 2629,
         "f310f5766efa5d5d81a168f902d3ef53afcecefd47eb387cbacebed291e875c7",
         "6e1057c84e47e467db8f4e09d1ea58b7e3d761bb6124fc8c1392829a5c0bf504",
         "5d5e9c772388b7110d82b08cbacc19172574f56b02a002b5ebf95eec21fc4a1f",
         (2619, 10243, 16037, 16367), DELTA, "ENGAGE_HAS_LIGHTS"),
        ("5d83bd45f70f5344", 65688, 2821,
         "33ad7a8d7f8f08de35d0b83d21626a482b11d8cec5b51f64111a20abbbed3767",
         "1d87337afd10e9db364d72157989e4ba526b99b7e285375fe363d1c1ba44a7d8",
         "80b2a13814c0ad00d7491c5cd30c82235decb0dd69b3854b40d9311ed7cbe028",
         (2641, 10275, 16120, 16422), window_delta(DELTA), "ENGAGE_HAS_LIGHTS"),
    ]
    materials = []
    for key, size, map_size, source_hash, map_hash, delta_hash, offsets, assembly, selection in recipes:
        chunks = _assemble_delta(assembly, work, shader_tools, delta_hash)
        edits = list(zip(("types", "gate", "call", "fn"), chunks, offsets, (0, 4, 0, 0)))
        materials.append((key, size, map_size, source_hash, map_hash, selection, edits))

    world_materials = (
        ("81bf43c150f04cce", 64536, 2629,
         "051a99b215b59a1ddd2a82390ac71a5d9c99d1c269e37dd42544a1f57daab009",
         "f24aee09f4e168235bc8158792d22e04eb59f1679e8e3dfe328dc79b4473a5e7"),
        ("d8af1c184f3c669e", 45492, 2053,
         "d78901cbf354f3e783916f567dff573ea7143e1c94d7d5d6f563363cbe2227d4",
         "61cf4a9976c421f2f281d0fbbf394b8852d1c1e48927f2105b146c762bdc72dd"),
        ("f2e8e1cd78fbde2f", 62096, 2437,
         "09d5d1a2ea179c9a08f832ed6d1dae1b094cfdc6e4ea345abbea88a45d19945e",
         "5f18b1c5af783c562daf5c16baaa50c1a47db90712245c7fd524a930568e5a46"),
    )
    for material in world_materials:
        edits = half_edits(material[0], work, shader_tools, _assemble_delta)
        materials.append((*material, "ENGAGE_ALL_DRAWS", edits))
    output, records = [], []
    for key, size, map_size, source_hash, map_hash, selection, edits in materials:
        records.extend(["    {", f'        "{key}", "{key}_adreno650lights1", {size}, {map_size}, {selection}, {len(edits)},'])
        for digest in (source_hash, map_hash):
            values = ", ".join(f"0x{b:02x}" for b in bytes.fromhex(digest))
            records.append("        {" + values + "},")
        records.append("        (const EngageLightEdit[]) {")
        for name, values, offset, remove in edits:
            array = f"engage_lights_{key[:4]}_{name}"
            output.append(f"static const uint32_t {array}[] = {{")
            for i in range(0, len(values), 8):
                output.append("    " + ", ".join(f"0x{v:08x}" for v in values[i:i+8]) + ",")
            output.append("};")
            records.append(f"            {{{offset}, {remove}, {array}, {len(values)}}},")
        records.extend(["        },", "    },"])
    output.extend(["static const EngageLightPatch engage_light_patches[] = {", *records, "};"])
    (Path(work) / "adreno650_lights_delta.h").write_text("\n".join(output) + "\n", encoding="ascii")


def prepare_lights(source, work, shader_tools):
    _emit_delta(work, shader_tools)
    def replace(old, new):
        nonlocal source
        if source.count(old) != 1:
            raise ValueError(f"Unexpected renderer code near {old[:80]}")
        source = source.replace(old, new)

    replace("    int ok, stage; /*",
            "    struct Shader *light_variant;\n    const struct EngageLightPatch *light_patch;\n    int ok, stage; /*")
    decl = "static Shader *shader_load1(const char *key, int stage);"
    replace(decl, decl + '\n#include "adreno650_lights.h"')
    anchor = '    snprintf(path, sizeof path, "%s/spv/%s.spv", som_data_dir(), key);'
    replace(anchor, """    const EngageLightPatch *light_patch = stage == 1 ? engage_lights_lookup(key) : NULL;
    int light_alias = light_patch && strcmp(key, light_patch->key);
    const char *asset_key = light_patch ? light_patch->key : key;
    snprintf(path, sizeof path, "%s/spv/%s.spv", som_data_dir(), asset_key);""")
    anchor = '    snprintf(path, sizeof path, "%s/spv/%s.res.json", som_data_dir(), key);'
    replace(anchor, anchor.replace(", key);", ", asset_key);"))
    replace("sc_get(key, stage, &cs, &n, &js)", "sc_get(asset_key, stage, &cs, &n, &js)")
    anchor = "    if (!spv || !js || n % 4) {"
    replace(anchor, """    if (light_patch) {
        /* The cached JSON is NUL terminated; slurp is also NUL terminated. */
        int verified = js && engage_lights_verified(light_patch, spv, n, js, strlen(js));
        if (light_alias) {
            char *lit = verified ? engage_lights_apply(light_patch, spv, &n) : NULL;
            free(spv);
            spv = lit;
            if (!lit) { free(js); js = NULL; }
        } else {
            s->light_patch = verified ? light_patch : NULL;
        }
    }
""" + anchor)
    replace("    Shader *vs = sc[0].sh, *fs = sc[1].sh;",
            "    Shader *vs = sc[0].sh, *fs = engage_pick_lights(sc[1].sh, &R.ubo[1][0], &R.ubo[1][2]);")
    return source
