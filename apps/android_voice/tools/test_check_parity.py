import copy
import importlib.util
import json
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "check_parity", Path(__file__).with_name("check_parity.py")
)
checker = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(checker)


class ParityInventoryTests(unittest.TestCase):
    def setUp(self):
        self.data = json.loads((checker.APP / "parity.json").read_text())

    def test_inventory_matches_current_source(self):
        self.assertEqual(checker.validate(self.data), [])

    def test_required_click_sequence_cannot_disappear(self):
        del self.data["canonical_tools"]["click_sequence"]
        self.assertTrue(any("click_sequence" in error for error in checker.validate(self.data)))

    def test_agents_cannot_disappear(self):
        del self.data["agents"]["checker"]
        self.assertTrue(any("checker" in error for error in checker.validate(self.data)))

    def test_fake_tools_are_rejected(self):
        self.data["canonical_tools"]["invented_tool"] = copy.deepcopy(
            self.data["canonical_tools"]["click"]
        )
        self.assertTrue(any("invented_tool" in error for error in checker.validate(self.data)))

    def test_verified_needs_evidence(self):
        self.data["canonical_tools"]["click"]["status"] = "verified"
        self.assertTrue(
            any("verification evidence" in error for error in checker.validate(self.data))
        )

    def test_partial_needs_existing_source(self):
        self.data["canonical_tools"]["click"]["implementation"] = ["not-present.kt"]
        self.assertTrue(any("not-present.kt" in error for error in checker.validate(self.data)))

    def test_cannot_claim_parity(self):
        self.data["claim"] = "perfect"
        self.assertTrue(any("Parity claims" in error for error in checker.validate(self.data)))

    def test_classification_changes_are_flagged(self):
        self.data["canonical_tools"]["click_sequence"]["category"] = "OPTIONAL_ACTIONS"
        self.assertTrue(any("classification" in error for error in checker.validate(self.data)))


if __name__ == "__main__":
    unittest.main()
