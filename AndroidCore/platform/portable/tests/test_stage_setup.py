import sys
import unittest
from pathlib import Path

PORTABLE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PORTABLE))
from stage_setup import stage_portable_activity


class PortableActivityTest(unittest.TestCase):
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
