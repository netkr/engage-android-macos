package dev.teton.somniel.extract;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** prod.keys and title.keys ("name = hex" lines). Names are matched lower-case. */
final class Keys {
    private static final Pattern SECTION_KEY = Pattern.compile("(?:key_area_key_(?:application|ocean|system)|titlekek)_[0-9a-f]{2}");
    private static final Pattern RIGHTS_ID = Pattern.compile("[0-9a-f]{32}");
    private final Map<String, byte[]> map = new HashMap<>();

    /** Adds every "name = hex" line of the stream (prod.keys or title.keys; both have the same shape). */
    void load(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) {
            if (line.startsWith("\uFEFF")) line = line.substring(1);
            int eq = line.indexOf('=');
            if (eq < 0 || line.trim().startsWith(";") || line.trim().startsWith("#")) continue;
            String name = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String hex = line.substring(eq + 1).trim();
            if (name.isEmpty() || hex.isEmpty() || hex.length() % 2 != 0 || !hex.matches("[0-9a-fA-F]+")) continue;
            map.put(name, fromHex(hex));
        }
    }

    byte[] find(String name) { return map.get(name.toLowerCase(Locale.ROOT)); }

    /** Choose the private destination only when the parsed keys can serve the extractor. */
    String importFilename() throws IOException {
        byte[] header = find("header_key");
        boolean hasSection = false, hasTitle = false, looksLikeProd = header != null;
        for (Map.Entry<String, byte[]> entry : map.entrySet()) {
            String name = entry.getKey();
            int size = entry.getValue().length;
            if (SECTION_KEY.matcher(name).matches()) {
                looksLikeProd = true;
                if (size == 16) hasSection = true;
            } else if (name.startsWith("master_key_")) {
                looksLikeProd = true;
            } else if (size == 16 && RIGHTS_ID.matcher(name).matches()) {
                hasTitle = true;
            }
        }
        if (header != null && header.length == 32 && hasSection) return "prod.keys";
        if (hasTitle && !looksLikeProd) return "title.keys";
        throw new IOException("文件中缺少有效的游戏密钥。请选择自己的 prod.keys 或 title.keys。");
    }

    byte[] need(String name) throws ExtractException {
        byte[] k = find(name);
        if (k == null) throw new ExtractException("Your keys file has no " + name + ". It must be a full prod.keys "
                + "(from Lockpick_RCM) for the game's key generation.");
        return k;
    }

    static String hex(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(String.format("%02x", b[off + i] & 0xff));
        return sb.toString();
    }

    static byte[] fromHex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return out;
    }
}
