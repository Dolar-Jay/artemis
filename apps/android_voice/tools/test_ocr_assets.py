"""Bundled OCR provenance/integrity, not recognition quality or native ABI validation."""

import hashlib
import json
from pathlib import Path
import unittest

APP = Path(__file__).resolve().parents[1]
ASSETS = APP / "app/src/main/assets/ocr"


class OcrAssetChecks(unittest.TestCase):
    def setUp(self):
        self.manifest = json.loads((ASSETS / "models.json").read_text())

    def test_pinned_source_and_language_set(self):
        self.assertEqual(self.manifest["source"], "https://github.com/tesseract-ocr/tessdata_fast")
        self.assertEqual(self.manifest["revision"], "65727574dfcd264acbb0c3e07860e4e9e9b22185")
        self.assertEqual(set(self.manifest["models"]), {"eng", "hin", "guj"})
        self.assertIn("Apache License", (ASSETS / "LICENSE.txt").read_text())

    def test_bytes_git_identity_and_runtime_integrity_pins(self):
        runtime = (APP / "app/src/main/java/dev/artemis/voice/LocalOcr.kt").read_text()
        total = 0
        for language, metadata in self.manifest["models"].items():
            with self.subTest(language=language):
                data = (ASSETS / f"{language}.traineddata").read_bytes()
                total += len(data)
                self.assertEqual(len(data), metadata["bytes"])
                sha256 = hashlib.sha256(data).hexdigest()
                self.assertEqual(sha256, metadata["sha256"])
                self.assertIn(f'"{language}" to "{sha256}"', runtime)
                blob = f"blob {len(data)}\0".encode() + data
                self.assertEqual(hashlib.sha1(blob).hexdigest(), metadata["git_blob_sha1"])
        self.assertLess(total, 8_000_000)


if __name__ == "__main__":
    unittest.main()
