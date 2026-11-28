import sys
import unittest
from pathlib import Path

PORTABLE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PORTABLE))
from stage_setup import stage_portable_activity


class PortableActivityTest(unittest.TestCase):
    def test_reimport_is_reachable_in_localized_sidebar_and_restores_pending(self):
        from stage_setup import stage_portable_sidebar
        java = PORTABLE.parents[1] / "vendor/somniel/app/src/main/java/dev/teton/somniel"
        sidebar = stage_portable_sidebar((java / "Sidebar.java").read_text(encoding="utf-8"))
        self.assertIn('row("重新导入游戏文件", v -> act.showGameImport())', sidebar)
        activity = stage_portable_activity((java / "SomnielActivity.java").read_text(encoding="utf-8"))
        self.assertIn("sidebar.close();", activity)
        self.assertIn("setup.showReplacement()", activity)
        self.assertIn("setup.resumePending()", activity)
        self.assertIn("setup.back()", activity)
        build = (PORTABLE.parents[1] / "tools/build_game_host.py").read_text(encoding="utf-8")
        self.assertIn("stage_portable_sidebar(", build)
        self.assertIn('"GameDocuments.java"', build)
        self.assertIn('"DocumentInputs.java"', build)

    def test_loading_directory_retries_existing_grant(self):
        docs = (PORTABLE / "GameDocuments.java").read_text(encoding="utf-8")
        directory = docs.split("private void enumerate(Uri tree)", 1)[1].split("private static String qualified", 1)[0]
        self.assertRegex(directory, r'DocumentsContract\.EXTRA_LOADING\)\)\s*throw new DirectoryLoading\(')
        self.assertNotRegex(directory, r'catch \([^)]*IOException[^)]*\)\s*\{\s*throw new ReadFailure')
        setup = (PORTABLE / "PortableSetup.java").read_text(encoding="utf-8")
        self.assertIn("error instanceof GameDocuments.DirectoryLoading", setup)
        self.assertIn("case RETRY: startScan(false);", setup)

    def test_conflict_labels_identify_content_and_preview_explains_verification(self):
        setup = (PORTABLE / "PortableSetup.java").read_text(encoding="utf-8")
        self.assertIn("fingerprint(options.get(i).token)", setup)
        self.assertIn("导入时校验主程序与资源", setup)
        self.assertIn("append(result.targetDisplayVersion)", setup)
        self.assertNotIn("目标版本　2.0.0", setup)

    def test_wiring_before_sdl_and_existing_install_guard(self):
        path = PORTABLE.parents[1] / "vendor/somniel/app/src/main/java/dev/teton/somniel/SomnielActivity.java"
        source = stage_portable_activity(path.read_text(encoding="utf-8"))
        self.assertLess(source.index("PortableSetup.recover(this)"), source.index("super.onCreate(savedInstanceState)"))
        self.assertIn("if (!SetupDialog.gameFilesPresent(this)) setup.show()", source)
        self.assertIn("setup = new PortableSetup(this)", source)
        self.assertIn("req <= PortableSetup.REQ_PACK", source)
        self.assertIn("setup.destroy()", source)
        with self.assertRaises(ValueError):
            stage_portable_activity("class SomnielActivity {}")


if __name__ == "__main__":
    unittest.main()
