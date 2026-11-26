import tempfile
import unittest
from pathlib import Path

from private_import_keys import import_key_assets


class ImportKeyTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_embeds_only_import_material_and_engage_title_keys(self):
        prod = self.root / "prod.keys"
        title = self.root / "title.keys"
        header = "01" * 32
        aes = "02" * 16
        engage = "0100a6301214e0000000000000000001"
        prod.write_text(f"header_key = {header}\ntitlekek_10={aes}\ndevice_key={aes}\n"
                        f"key_area_key_application_10={aes}\n", encoding="utf-8-sig")
        title.write_text(f"{engage}={aes}\n{'ab' * 16}={aes}\n", encoding="ascii")
        assets = import_key_assets(prod, title)
        self.assertEqual(set(assets), {"assets/private-import/prod.keys", "assets/private-import/title.keys"})
        public = assets["assets/private-import/prod.keys"].decode()
        self.assertIn("header_key = ", public)
        self.assertIn("key_area_key_application_10 = ", public)
        self.assertNotIn("device_key", public)
        self.assertEqual(assets["assets/private-import/title.keys"].decode().strip(), f"{engage} = {aes}")

    def test_default_build_has_no_personal_assets(self):
        self.assertEqual(import_key_assets(None, None), {})

    def test_incomplete_or_ambiguous_input_fails_without_echoing_values(self):
        prod = self.root / "prod.keys"
        secret = "fe" * 16
        for data in (f"header_key={secret}\n", f"header_key={'01' * 32}\n", f"titlekek_0c={secret}\n",
                     f"header_key={'12' * 32}\ntitlekek_0c={secret}\ntitlekek_0c={'34' * 16}\n"):
            with self.subTest():
                prod.write_text(data, encoding="ascii")
                with self.assertRaises(ValueError) as error:
                    import_key_assets(prod, None)
                self.assertNotIn(secret, str(error.exception))

    def test_explicit_title_without_product_keys_is_rejected(self):
        with self.assertRaises(ValueError):
            import_key_assets(None, self.root / "title.keys")


if __name__ == "__main__":
    unittest.main()
