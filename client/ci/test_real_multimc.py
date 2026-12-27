import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent / "launch"))

import real_multimc


class RealMultiMcTest(unittest.TestCase):

    def test_refuses_to_run_away_from_a_runner(self):
        with mock.patch.dict("os.environ", {}, clear=True), self.assertRaises(SystemExit) as refused:
            real_multimc.main()
        self.assertIn("CI runner only", str(refused.exception))

    def test_answers_the_first_run_questions_and_turns_updates_off(self):
        lines = real_multimc.settings_text("C:/jdk/bin/javaw.exe", "runner").splitlines()
        self.assertEqual({"Language", "Theme", "UpdateTier", "AutoUpdate", "LastHostname", "JavaPath"},
                         {line.split("=")[0] for line in lines})
        self.assertIn("AutoUpdate=false", lines)

    def test_never_asks_for_an_offline_start_or_an_account(self):
        script = Path(real_multimc.__file__).read_text(encoding="utf-8")
        for option in ("--offline", "--profile"):
            self.assertNotIn(option, script)

    def test_waits_until_the_condition_holds_and_gives_up_after_the_time(self):
        seen = iter([False, True])
        self.assertTrue(real_multimc.until(5, lambda: next(seen)))
        self.assertFalse(real_multimc.until(0.1, lambda: False))

    def test_every_download_names_one_build(self):
        for url in real_multimc.ARCHIVES.values():
            self.assertIn(f"/archive/{real_multimc.BUILD}/", url)

    def test_finds_the_program_of_each_system(self):
        for system, inside in (("linux", "MultiMC/MultiMC"), ("win32", "MultiMC/MultiMC.exe"),
                               ("darwin", "MultiMC.app/Contents/MacOS/MultiMC")):
            with tempfile.TemporaryDirectory() as folder:
                program = Path(folder, inside)
                program.parent.mkdir(parents=True)
                program.write_text("")
                Path(folder, "MultiMC/bin").mkdir(parents=True, exist_ok=True)
                self.assertEqual(program, real_multimc.program_in(folder, system), system)


if __name__ == "__main__":
    unittest.main()
