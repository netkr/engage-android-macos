package dev.teton.somniel;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public class DocumentInputsTest {
    public static void main(String[] args) throws Exception {
        var entries = new HashMap<String,List<DocumentInputs.Item>>();
        var base = item("b", "game.nsp", false);
        var nested = item("d", "child", true);
        entries.put("root", List.of(base, nested, item("x", "extra.zip", false)));
        entries.put("d", List.of(base, item("p","game.nsp",false), item("z","patch.NSZ",false), item("e","deeper",true)));
        DocumentInputs.Index set = new DocumentInputs.Index();
        set.tree("root", entries::get);
        set.file(item("p","other name",false));
        set.file(item("f","renamed",false));
        assert set.files().size() == 4 : set.files();
        assert set.files().get("p").label.equals("child/game.nsp");
        assert set.files().containsKey("f");
        var bytes = new byte[]{5,4,3,2};
        Path dir = Files.createTempDirectory("saf-test-");
        try {
            Path target = dir.resolve("copy");
            List<Long> copied = new ArrayList<>();
            DocumentInputs.copy(new ByteArrayInputStream(bytes), target, 4, () -> 4, () -> false, copied::add);
            assert copied.get(copied.size()-1) == 4;
            assert Arrays.equals(bytes, Files.readAllBytes(target));
            try {
                DocumentInputs.copy(new ByteArrayInputStream(new byte[]{0}), target, 1, () -> 100, () -> false, n -> {});
                throw new AssertionError("overwrote existing output");
            } catch (FileAlreadyExistsException expected) { assert Arrays.equals(bytes, Files.readAllBytes(target)); }
            Files.delete(target);
            for (int mode=0; mode<4; mode++) {
                final int n = mode;
                try {
                    DocumentInputs.copy(new ByteArrayInputStream(bytes), target, n == 0 ? 5 : n == 1 ? 3 : -1,
                            () -> n == 2 ? 1 : 20, () -> n == 3, progress -> {});
                    throw new AssertionError("accepted " + n);
                } catch (IOException expected) { assert !Files.exists(target); }
            }
        } finally { Files.delete(dir); }
        System.out.println("DocumentInputsTest passed");
    }
    static DocumentInputs.Item item(String id, String name, boolean folder) {
        return new DocumentInputs.Item(id, name, folder, -1);
    }
}
