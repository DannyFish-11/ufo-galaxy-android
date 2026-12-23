# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Mika authors
"""Tests for tools/mcp/build_logos.py — the --check comparison leaves no temp file behind."""

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import build_logos  # noqa: E402


ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(build_logos.__file__))))
ASSET = os.path.join(ROOT, build_logos.ASSET)


class CheckTempFileTest(unittest.TestCase):
    """--check regenerates into a temp file; that file must not outlive the comparison.

    generate() is stubbed because the real one fetches the pinned icon sets over the network, and the
    fetch is not what is under test here — the temp file's lifetime is. Each case asserts on what is
    left on disk afterwards, since the exit code alone says nothing about that.
    """

    def setUp(self):
        original = build_logos.generate
        self.addCleanup(setattr, build_logos, "generate", original)
        self.written = []

    def stub_generate(self, body=None, error=None):
        def fake(catalog_json, out_path):
            self.written.append(out_path)
            if error is not None:
                raise error
            with open(out_path, "w", encoding="utf-8") as fh:
                fh.write(body)
            return {}
        build_logos.generate = fake

    def with_check_argv(self):
        # Always --check: without it main() takes the write path and overwrites the committed asset.
        original = sys.argv
        self.addCleanup(setattr, sys, "argv", original)
        sys.argv = [build_logos.__file__, "--check"]

    def run_check(self):
        self.with_check_argv()
        with self.assertRaises(SystemExit) as caught:
            build_logos.main()
        return caught.exception.code

    def assertCleaned(self):
        self.assertEqual(1, len(self.written), "generate() should run once against one temp file")
        self.assertFalse(os.path.exists(self.written[0]), self.written[0])

    def test_mismatchLeavesNoTempFile(self):
        # Exit 1 is the ordinary outcome while an asset is stale, so it is the path that runs most.
        self.stub_generate("{}")
        self.assertEqual(1, self.run_check())
        self.assertCleaned()

    def test_matchLeavesNoTempFile(self):
        with open(ASSET, encoding="utf-8") as fh:
            self.stub_generate(fh.read())
        self.assertEqual(0, self.run_check())
        self.assertCleaned()

    def test_generateFailureLeavesNoTempFile(self):
        # A fetch that blows up must not turn one failed run into a leftover file.
        self.stub_generate(error=RuntimeError("offline"))
        self.with_check_argv()
        with self.assertRaises(RuntimeError):
            build_logos.main()
        self.assertCleaned()


if __name__ == "__main__":
    unittest.main()
