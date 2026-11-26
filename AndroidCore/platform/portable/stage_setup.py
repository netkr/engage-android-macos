"""Wire the portable setup overlay into the build's localized activity."""


def stage_portable_activity(source: str) -> str:
    edits = (
        ("private SetupDialog setup;", "private PortableSetup setup;"),
        ("final String saveMsg = SaveImporter.apply(this);",
         "PortableSetup.recover(this);\n        final String saveMsg = SaveImporter.apply(this);"),
        ("setup = new SetupDialog(this);", "setup = new PortableSetup(this);"),
        ("req >= SetupDialog.REQ_BASE && req <= SetupDialog.REQ_KEYS",
         "req >= SetupDialog.REQ_BASE && req <= PortableSetup.REQ_PACK"),
        ("protected void onDestroy() {",
         "protected void onDestroy() {\n        if (setup != null) setup.destroy();"),
    )
    for old, new in edits:
        if source.count(old) != 1:
            raise ValueError(f"Portable setup staging expected one activity hook for {old!r}")
        source = source.replace(old, new)
    return source
