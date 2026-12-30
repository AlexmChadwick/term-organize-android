# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only

import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from verify_test_results import verify


class TestResults(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.report = self.directory / "device" / "TEST-release.xml"
        self.report.parent.mkdir()

    def test_requires_nonempty_debug_results(self):
        with self.assertRaises(ValueError):
            verify(self.directory)
        for content in ('<testsuite tests="0"/>',
                        '<testsuite tests="1"><testcase name="debug"><skipped/></testcase></testsuite>'):
            self.report.write_text(content)
            with self.assertRaises(ValueError):
                verify(self.directory)

    def test_requires_the_named_case_to_pass(self):
        name = "offlineReleaseJourney"
        for status in ("<skipped/>", "<failure/>", "<error/>", ""):
            self.report.write_text(
                f'<testsuite tests="2"><testcase name="other"/>'
                f'<testcase name="{name}">{status}</testcase></testsuite>'
            )
            if status:
                with self.assertRaises(ValueError):
                    verify(self.directory, name)
            else:
                verify(self.directory, name)
                verify(self.directory)
                with self.assertRaises(ValueError):
                    verify(self.directory, "missing")
