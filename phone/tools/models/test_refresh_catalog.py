"""Tests for refresh-catalog.py; models.dev data is faked, nothing is downloaded."""

import importlib.util
import json
from pathlib import Path
import unittest

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("refresh_catalog", HERE / "refresh-catalog.py")
rc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rc)


class FactsTest(unittest.TestCase):
    def test_keeps_context_and_max_output(self):
        f = rc.facts({"limit": {"context": 200000, "output": 64000}, "tool_call": True})
        self.assertEqual(f, {"c": 200000, "o": 64000, "t": True})

    def test_drops_missing_or_invalid_limits(self):
        self.assertEqual(rc.facts({"limit": {"context": 0, "output": None}}), {})
        self.assertEqual(rc.facts({"limit": {"output": True}}), {})

    def test_build_keys_by_preset_url_and_lowercases_ids(self):
        data = {"anthropic": {"models": {"Claude-X": {"limit": {"context": 1000, "output": 100}}}}}
        out = rc.build(data)
        self.assertEqual(out["https://api.anthropic.com"], {"claude-x": {"c": 1000, "o": 100}})


class ShippedCatalogTest(unittest.TestCase):
    def test_max_output_is_a_positive_int_where_present(self):
        catalog = json.loads(rc.OUT.read_text())["providers"]
        outputs = [f["o"] for models in catalog.values() for f in models.values() if "o" in f]
        self.assertTrue(outputs)
        self.assertTrue(all(isinstance(o, int) and o > 0 for o in outputs))


if __name__ == "__main__":
    unittest.main()
