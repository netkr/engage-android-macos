"""Add an opt-in render-thread pipeline mode to the upstream Somniel renderer."""


def prepare_vkr(text: str) -> str:
    text = text.replace("\r\n", "\n")
    if "g_single_thread_pipelines" in text:
        raise ValueError("Somniel vkr.c already contains a single-thread pipeline mode")
    start = """static int pipe_async_on(void) {
    if (g_pipe_async >= 0) return g_pipe_async;
    char p[600];"""
    serial = """static int g_single_thread_pipelines;
""" + start + """
    snprintf(p, sizeof p, "%s/single_thread_pipelines", som_data_dir());
    if (access(p, F_OK) == 0) {
        g_single_thread_pipelines = 1;
        g_pipe_async = 0;
        som_log("vkr: single_thread_pipelines active; building pipelines on demand on the render thread (0 pipeline workers, no look-ahead or recipe prebuild)");
        return 0;
    }"""
    recipes = "static void rec_open(void) {"
    for before, after in ((start, serial),
                          (recipes, recipes + "\n    if (g_single_thread_pipelines) return;")):
        if text.count(before) != 1:
            raise ValueError(f"Unsupported Somniel vkr.c near {before.splitlines()[0]}")
        text = text.replace(before, after, 1)
    return text
