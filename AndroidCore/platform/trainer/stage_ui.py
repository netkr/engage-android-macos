"""Add the touch trainer to the build copy of the Somniel sidebar."""


def stage_trainer_ui(sidebar_java_text):
    anchor = "    private void buildMain() {"
    if sidebar_java_text.count(anchor) != 1 or "TrainerPanel.show(act)" in sidebar_java_text:
        raise ValueError("Unexpected Sidebar.buildMain source")
    entry = '        mainPage.addView(row("数值与资源...", v -> TrainerPanel.show(act)));'
    return sidebar_java_text.replace(anchor, anchor + "\n" + entry)
