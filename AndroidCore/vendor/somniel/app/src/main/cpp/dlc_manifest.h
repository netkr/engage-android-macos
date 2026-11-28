#ifndef ENGAGE_DLC_MANIFEST_H
#define ENGAGE_DLC_MANIFEST_H
#include <stddef.h>
#include <errno.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

/* The importer writes UTF-8 with LF and only the two indices supported by Engage. */
static inline int dlc_parse(const char *bytes, size_t size) {
    const char header[] = "engage-dlc-v1\n";
    size_t pos = sizeof(header) - 1;
    if (size < pos || memcmp(bytes, header, pos) != 0) return 0;
    int mask = 0;
    while (pos < size) {
        if (size - pos < 2 || bytes[pos + 1] != '\n') return 0;
        int index = bytes[pos] - '0';
        if (index < 1 || index > 2) return 0;
        int bit = 1 << (index - 1);
        if (mask & bit) return 0;
        mask |= bit;
        pos += 2;
    }
    return mask;
}

static inline int dlc_load(const char *manifest, const char *legacy_disabled, const char *receipt) {
    FILE *file = fopen(manifest, "rb");
    if (!file) {
        if (errno != ENOENT) return 0;
        if (access(receipt, F_OK) == 0 || errno != ENOENT) return 0;
        return access(legacy_disabled, F_OK) == -1 && errno == ENOENT ? 3 : 0;
    }
    char bytes[64];
    size_t n = fread(bytes, 1, sizeof bytes, file);
    int mask = feof(file) && !ferror(file) ? dlc_parse(bytes, n) : 0;
    fclose(file);
    return mask;
}

static inline int dlc_contains(int mask, int index) {
    return index >= 1 && index <= 2 && (mask & (1 << (index - 1)));
}

static inline int dlc_list_indices(int mask, int *out, int offset, int capacity) {
    if (!out || offset < 0 || capacity <= 0) return 0;
    int written = 0;
    for (int i = 1; i <= 2 && written < capacity; ++i) {
        if (!dlc_contains(mask, i)) continue;
        if (offset > 0) --offset;
        else out[written++] = i;
    }
    return written;
}
#endif
