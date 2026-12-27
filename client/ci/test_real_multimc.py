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

    def test_keeps_the_data_of_the_mac_bundle_beside_its_contents(self):
        program = Path("x/MultiMC.app/Contents/MacOS/MultiMC")
        self.assertEqual(Path("x/MultiMC.app/Data"), real_multimc.data_of(program, "darwin"))

    def shortfalls(self, **changed):
        seen = {"shown": [True], "session": (False, "ok"), "launches": [(False, '{"status":"starting"}')],
                "instances": ["vitaminmcp-a-fabric-1.21.8"], **changed}
        return real_multimc.shortfalls(seen["shown"], seen["session"], seen["launches"], seen["instances"])

    def test_accepts_a_recording_in_which_client_launch_did_something(self):
        self.assertEqual([], self.shortfalls())

    def test_refuses_a_main_window_that_was_not_shown(self):
        self.assertEqual(1, len(self.shortfalls(shown=[True, False])))

    def test_refuses_a_failed_session_start(self):
        self.assertEqual(1, len(self.shortfalls(session=(True, "No bot runner is set up."))))

    def test_refuses_client_launch_that_never_answered_a_status(self):
        for answers in ([], [(True, "No session named 'lab'.")], [(False, "text")]):
            self.assertEqual(1, len(self.shortfalls(launches=answers)), answers)

    def test_refuses_a_run_that_wrote_no_instance_of_ours(self):
        self.assertEqual(1, len(self.shortfalls(instances=[])))

    def test_counts_only_the_instances_that_carry_our_marker(self):
        with tempfile.TemporaryDirectory() as folder:
            data = Path(folder)
            for name, marker in (("vitaminmcp-a", True), ("vitaminmcp-b.tmp", True), ("theirs", False)):
                instance = data / "instances" / name
                instance.mkdir(parents=True)
                if marker:
                    (instance / "vitaminmcp.properties").write_text("")
            self.assertEqual(["vitaminmcp-a"], real_multimc.own_instances(data))

    def test_gives_the_server_the_runner_it_is_told_of(self):
        environment = real_multimc.environment_of("home", "program", "mods", "bot/runner.mjs")
        self.assertEqual("bot/runner.mjs", environment["VITAMINMCP_RUNNER_JAR"])

    def test_keeps_what_the_program_says(self):
        with tempfile.TemporaryDirectory() as folder:
            record = real_multimc.Record(Path(folder) / "record")
            says = [sys.executable, "-c", "import sys; print('out'); print('missing libX', file=sys.stderr); sys.exit(127)"]
            self.assertFalse(real_multimc.open_plain(record, says, Path(folder)))
            report = (Path(folder) / "record/report.txt").read_text(encoding="utf-8")
            self.assertIn("missing libX", report)
            self.assertIn("exit=127", report)

    def test_measures_the_path_of_the_socket_as_qt_builds_it(self):
        folder = "/private/var/folders/ab/" + "c" * 30 + "/T"
        self.assertEqual(109, real_multimc.socket_path_length(folder))

    def test_sees_a_request_that_reached_the_open_multimc_in_its_log(self):
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder, "MultiMC-0.log")
            self.assertEqual(0, real_multimc.launches_in(log))
            log.write_text('1 D Task "LaunchController(0x1)" starting for the first time\n')
            self.assertEqual(1, real_multimc.launches_in(log))

    def test_asks_an_open_multimc_in_the_two_ways_that_are_documented(self):
        program = Path("x/MultiMC.app/Contents/MacOS/MultiMC")
        ways = real_multimc.requests_of(program, "probe", {"TMPDIR": "/tmp"})
        self.assertEqual([str(program), "--launch", "probe"], ways["the program"])
        self.assertEqual(["open", "-n", "--env", "TMPDIR=/tmp", str(Path("x/MultiMC.app")), "--args", "--launch",
                          "probe"], ways["open -n --args"])

    WAITS = (False, '{"status":"waiting_for_launcher","message":"MultiMC was asked. Ask the person to look at MultiMC"}')
    UNTAKEN = (False, '{"status":"not_taken","message":"Ask the person to quit MultiMC with Cmd+Q"}')
    ENDS = (True, "launch_failed: MultiMC ended with code 127 before it started the game.")

    def test_wants_not_taken_from_a_mac_with_an_open_multimc_only(self):
        self.assertEqual([], real_multimc.request_faults(True, True, self.UNTAKEN))
        self.assertEqual([], real_multimc.request_faults(True, False, self.WAITS))
        self.assertEqual([], real_multimc.request_faults(False, True, self.WAITS))
        for mac, opened, answer in ((True, True, self.WAITS), (True, False, self.UNTAKEN),
                                    (False, True, self.UNTAKEN), (False, False, self.UNTAKEN)):
            self.assertEqual(1, len(real_multimc.request_faults(mac, opened, answer)), (mac, opened))

    def test_wants_the_first_answer_to_name_multimc_and_ask_for_a_look(self):
        silent = (False, '{"status":"waiting_for_launcher","message":"MultiMC was asked."}')
        self.assertEqual(1, len(real_multimc.request_faults(False, False, silent)))

    def test_wants_launch_failed_with_the_code_from_a_multimc_that_cannot_run(self):
        self.assertEqual([], real_multimc.cannot_run_faults(self.ENDS))
        for answer in (self.WAITS, (True, "launch_failed: MultiMC was not started."), (True, "busy: code 127")):
            self.assertEqual(1, len(real_multimc.cannot_run_faults(answer)), answer)

    def test_counts_multimc_itself_and_not_the_shell_that_waits_for_it(self):
        listed = ("  7 /w/MultiMC/MultiMC -d /w/MultiMC\n"
                  "  8 sh -c exec 2>/dev/null; \"$@\" sh /w/MultiMC/MultiMC --launch a\n"
                  "  9 /w/MultiMC/bin/MultiMC -d /w/MultiMC\n"
                  " 10 /usr/bin/python3 real_multimc.py /w\n"
                  " 11 /bin/bash /w/MultiMC/MultiMC\n")
        self.assertEqual([7, 9], real_multimc.multimc_in(listed, "/w/MultiMC"))

    def test_finds_the_shell_and_the_zombie_that_are_left(self):
        listed = ("  8 S sh -c x sh /w/MultiMC/MultiMC\n  9 Z [sh] <defunct>\n 10 Z [MultiMC] <defunct>\n"
                  " 11 S /usr/bin/python3 real_multimc.py /w\n 12 Z [chrome] <defunct>\n")
        self.assertEqual(3, len(real_multimc.leftovers_in(listed, "/w/MultiMC")))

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
