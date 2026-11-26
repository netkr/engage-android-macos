"""Use a Vulkan transfer filter for the two menu blur passes on the tested Adreno driver."""


def prepare_blur_blit(source):
    draw = 'static void do_draw_inner(int prim, int indexed, int count, int first,'
    shaders = '    const char *vk = sc[0].key, *fk = sc[1].key;'
    retire = '    {\n        /* ADPF: the frame that just ended'
    for marker in (draw, shaders, retire):
        if source.count(marker) != 1:
            raise ValueError(f'Unsupported renderer for the Adreno menu blur: {marker!r}')
    source = source.replace(draw, '#include "adreno650_blur_blit.inc"\n\n' + draw)
    source = source.replace(shaders, shaders + '\n    if (engage_blur_transfer(fk, count)) return;')
    return source.replace(retire, '    engage_blur_retire();\n' + retire)
