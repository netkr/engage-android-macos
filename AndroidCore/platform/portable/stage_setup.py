"""Wire the portable setup overlay into the localized host activity and sidebar."""


def stage_portable_sidebar(source: str) -> str:
    anchor = "        mainPage.addView(quit);"
    if source.count(anchor) != 1:
        raise ValueError("Portable setup expected one main sidebar quit entry")
    return source.replace(anchor, '        mainPage.addView(row("重新导入游戏文件", v -> act.showGameImport()));\n' + anchor)


def stage_portable_activity(source: str) -> str:
    edits = (
        ("private SetupDialog setup;", "private PortableSetup setup;"),
        ("final String saveMsg = SaveImporter.apply(this);",
         "PortableSetup.recover(this);\n        final String saveMsg = SaveImporter.apply(this);"),
        ("setup = new SetupDialog(this);", "setup = new PortableSetup(this);"),
        ("if (!SetupDialog.gameFilesPresent(this)) setup.show();",
         "if (!SetupDialog.gameFilesPresent(this)) setup.show(); else setup.resumePending();"),
        ("req >= SetupDialog.REQ_BASE && req <= SetupDialog.REQ_KEYS",
         "req >= SetupDialog.REQ_BASE && req <= PortableSetup.REQ_PACK"),
        ("void restartGame() {",
         "void showGameImport() {\n        sidebar.close();\n        setup.showReplacement();\n    }\n\n    void restartGame() {"),
        ("if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B) return true;",
         "if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B) {\n"
         "                if (e.getAction() == KeyEvent.ACTION_UP) setup.back();\n                return true;\n            }"),
        ("if (sidebar == null || (setup != null && setup.isShowing())) return;",
         "if (setup != null && setup.isShowing()) { setup.back(); return; }\n        if (sidebar == null) return;"),
        ("protected void onDestroy() {",
         "protected void onDestroy() {\n        if (setup != null) setup.destroy();"),
    )
    for old, new in edits:
        if source.count(old) != 1:
            raise ValueError(f"Portable setup staging expected one activity hook for {old!r}")
        source = source.replace(old, new)
    return source
