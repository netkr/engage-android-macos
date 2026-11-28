#include <assert.h>
#include <stdio.h>
#include <unistd.h>
#include <string.h>
#include "dlc_manifest.h"

static int parse(const char *text) {
    return dlc_parse(text, strlen(text));
}

int main(int argc, char **argv) {
    assert(parse("engage-dlc-v1\n") == 0);
    assert(parse("engage-dlc-v1\n1\n") == 1);
    assert(parse("engage-dlc-v1\n2\n") == 2);
    assert(parse("engage-dlc-v1\n2\n1\n") == 3);
    assert(parse("engage-dlc-v1\n1\n1\n") == 0);
    assert(parse("engage-dlc-v1\n2\n3\n") == 0);
    assert(parse("engage-dlc-v1\n1") == 0);
    assert(parse("other\n1\n") == 0);
    int indices[2] = {-1,-1};
    assert(dlc_list_indices(2, indices, 0, 2) == 1 && indices[0] == 2);
    assert(dlc_list_indices(3, indices, 1, 1) == 1 && indices[0] == 2);
    assert(dlc_list_indices(3, indices, -1, 1) == 0);
    assert(dlc_list_indices(1, indices, 5, 1) == 0);
    if (argc == 2) {
        assert(chdir(argv[1]) == 0);
        const char *manifest = "engage-dlc.txt", *disabled = "no_dlc", *receipt = ".engage-import-v2";
        assert(dlc_load(manifest, disabled, receipt) == 3);
        FILE *mark = fopen(receipt, "wb"); assert(mark); fclose(mark);
        assert(dlc_load(manifest, disabled, receipt) == 0);
        assert(remove(receipt) == 0);
        FILE *f = fopen(disabled, "wb"); assert(f); fclose(f);
        assert(dlc_load(manifest, disabled, receipt) == 0);
        f = fopen(manifest, "wb"); assert(f); fputs("engage-dlc-v1\n2\n", f); fclose(f);
        assert(dlc_load(manifest, disabled, receipt) == 2);
        f = fopen(manifest, "wb"); assert(f); fputs("corrupt", f); fclose(f);
        assert(dlc_load(manifest, disabled, receipt) == 0);
        assert(remove(manifest) == 0 && remove(disabled) == 0);
    }
    puts("PASS DLC manifest, index membership and enumeration");
    return 0;
}
