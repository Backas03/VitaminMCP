import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent / "launch"))

import trial


class TrialTest(unittest.TestCase):

    def test_ends_nothing_by_a_pattern_that_would_match_itself(self):
        self.assertNotIn("pkill", Path(trial.__file__).read_text(encoding="utf-8"))

    def test_says_that_the_product_launcher_was_not_run_on_windows_and_why(self):
        with tempfile.TemporaryDirectory() as directory:
            summary = Path(directory) / "summary"
            with mock.patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(summary)}), \
                    mock.patch.object(trial.stand_in, "WINDOWS", True):
                self.assertTrue(trial.product_trial(None, None, None, None))
            said = summary.read_text(encoding="utf-8")
        self.assertIn("product launcher: not run", said)
        self.assertIn("high integrity", said)


if __name__ == "__main__":
    unittest.main()
