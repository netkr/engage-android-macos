package dev.teton.somniel.extract;

import java.io.Closeable;
import java.io.IOException;
import java.util.*;

/** A preview of the archives that one installation will consume. */
public final class ImportSelection {
    public static final class Candidate {
        public final String source, token;
        public final long titleId, version;
        public final int dlcIndex;
        final long required, programVersion;
        final List<NspCatalog.Content> contents;

        Candidate(String source, long titleId, long version, int index, long required,
                  List<NspCatalog.Content> contents, long programVersion) {
            this.source = source;
            this.titleId = titleId;
            this.version = version;
            this.dlcIndex = index;
            this.required = required;
            this.contents = Collections.unmodifiableList(contents);
            this.programVersion = programVersion;
            List<String> identities = new ArrayList<>();
            for (NspCatalog.Content file : contents) identities.add(file.id + "/" + file.hash + "/" + file.size);
            Collections.sort(identities);
            token = titleId + "/" + version + "/" + required + "/" + String.join(",",identities);
        }
    }

    public static final class Scan implements Closeable {
        final List<GameContainer> containers = new ArrayList<>();
        final List<Candidate> candidates = new ArrayList<>();
        final List<String> skipped = new ArrayList<>();

        public ImportSelection resolve(Map<String,String> choices) {
            return new ImportSelection(candidates,choices,skipped);
        }

        @Override public void close() throws IOException {
            IOException failure = null;
            for (GameContainer container : containers) {
                try { container.close(); }
                catch (IOException ex) {
                    if (failure == null) failure = ex;
                    else failure.addSuppressed(ex);
                }
            }
            containers.clear();
            if (failure != null) throw failure;
        }
    }

    public final Candidate base, update;
    public final List<Candidate> dlc;
    public final Map<String,List<Candidate>> conflicts;
    public final List<String> skipped;
    public final String problem;
    public final String targetDisplayVersion;
    final long targetVersion;
    final boolean baseIncludesSelectedUpdate;
    /** Additional uncompressed inputs needed by the chosen archives, excluding installed output. */
    public final long scratchBytes;

    private ImportSelection(List<Candidate> candidates, Map<String,String> choices, List<String> scanSkipped) {
        List<String> reasons = new ArrayList<>(scanSkipped);
        Map<String,List<Candidate>> ambiguous = new LinkedHashMap<>();
        List<Candidate> bases = new ArrayList<>(), patches = new ArrayList<>(), addons = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Candidate candidate : candidates) {
            if (!seen.add(candidate.token)) reasons.add(candidate.source + "：已跳过重复内容");
            else if (candidate.titleId == NspCatalog.BASE_ID) bases.add(candidate);
            else if (candidate.titleId == NspCatalog.PATCH_ID) patches.add(candidate);
            else addons.add(candidate);
        }
        base = choose("本体",bases,choices,ambiguous);
        List<Candidate> compatible = new ArrayList<>();
        boolean includedUpdate = false;
        for (Candidate patch : patches) {
            if (patch.programVersion != NspCatalog.HOST_VERSION) reasons.add(patch.source + "：更新主程序版本不匹配");
            else if (base != null && base.programVersion == NspCatalog.HOST_VERSION) {
                reasons.add(patch.source + "：本体已包含 2.0.0，无需再次应用更新");
                includedUpdate = true;
            }
            else if (base != null && patch.version < base.version) reasons.add(patch.source + "：更新低于本体版本");
            else compatible.add(patch);
        }
        baseIncludesSelectedUpdate = includedUpdate;
        update = choose("更新",newest(compatible,reasons),choices,ambiguous);
        Candidate target = update != null ? update : base;
        targetVersion = target == null || base == null || !ambiguous.isEmpty()
                ? NspCatalog.UNKNOWN_VERSION : target.programVersion;
        targetDisplayVersion = targetVersion == NspCatalog.BASE_VERSION ? "1.0.0"
                : targetVersion == NspCatalog.HOST_VERSION ? "2.0.0" : null;
        if (targetVersion == NspCatalog.BASE_VERSION && !patches.isEmpty())
            reasons.add("所选更新不受支持，本次仅安装原版 1.0.0。要升级可补选 2.0.0 更新。");
        List<Candidate> selected = new ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            List<Candidate> eligible = new ArrayList<>();
            for (Candidate addon : addons) {
                if (addon.dlcIndex != index) continue;
                if (targetVersion == NspCatalog.UNKNOWN_VERSION) reasons.add(addon.source + "：游戏版本尚未确定");
                else if (addon.required > targetVersion) reasons.add(addon.source + "：需要更高版本的游戏（v" + addon.required + "）");
                else if (targetVersion == NspCatalog.BASE_VERSION)
                    reasons.add(addon.source + "：清单未要求更新，此 DLC 在 1.0.0 的游戏内支持尚未验证");
                else eligible.add(addon);
            }
            Candidate addon = choose("DLC " + index,newest(eligible,reasons),choices,ambiguous);
            if (addon != null) selected.add(addon);
        }
        dlc = Collections.unmodifiableList(selected);
        conflicts = Collections.unmodifiableMap(ambiguous);
        skipped = Collections.unmodifiableList(reasons);
        if (!ambiguous.isEmpty()) problem = "请选择有冲突的内容来源。";
        else if (base == null) problem = "缺少《火焰纹章 Engage》本体，请补选本体文件。";
        else if (update == null && base.programVersion == NspCatalog.UNKNOWN_VERSION)
            problem = "未识别本体（v" + base.version + "）的主程序版本，请补选 Engage 2.0.0 更新。";
        else problem = null;
        scratchBytes = remainingScratchBytes();
    }

    long remainingScratchBytes() {
        long scratch = compressedSize(base) + compressedSize(update);
        for (Candidate addon : dlc) scratch += compressedSize(addon);
        return scratch;
    }

    private static long compressedSize(Candidate item) {
        long size = 0;
        if (item != null) for (NspCatalog.Content content : item.contents)
            if (content.raw instanceof NczSource) size += ((NczSource)content.raw).remainingScratchBytes();
        return size;
    }

    private static List<Candidate> newest(List<Candidate> candidates, List<String> skipped) {
        long version = -1;
        for (Candidate item : candidates) version = Math.max(version,item.version);
        List<Candidate> newest = new ArrayList<>();
        for (Candidate item : candidates) {
            if (item.version == version) newest.add(item);
            else skipped.add(item.source + "：已选用较高版本");
        }
        return newest;
    }

    private static Candidate choose(String group, List<Candidate> candidates, Map<String,String> choices,
                                    Map<String,List<Candidate>> conflicts) {
        if (candidates.size() <= 1) return candidates.isEmpty() ? null : candidates.get(0);
        for (Candidate candidate : candidates)
            if (candidate.token.equals(choices.get(group))) return candidate;
        conflicts.put(group,Collections.unmodifiableList(candidates));
        return null;
    }
}
