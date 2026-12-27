import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import client_matrix
import launch_record
from test_release import job, workflow

CI = Path(__file__).resolve().parent
STUBS = """cygpath() { echo "${@: -1}"; }
xvfb-run() { while [ "$1" != ./gradlew ]; do shift; done; "$@"; }
python3() { "$REAL_PYTHON" "$@"; }
python() { "$REAL_PYTHON" "$@"; }
pwsh() { write_record; return "$PWSH_STATUS"; }
write_record() { if [ -n "$RECORD" ]; then mkdir -p smoke-out/run-1; cp "$RECORD" smoke-out/run-1/smoke.json; fi; }
export -f write_record
"""


def script(job_name, step_name):
    steps = job(workflow("client.yml"), job_name).split("\n      - ")
    found = [part for part in steps if part.startswith("name: " + step_name + "\n")]
    body = found[0].split("        run: |\n")[1]
    lines = []
    for line in body.splitlines():
        if line and not line.startswith(" " * 10):
            break
        lines.append(line[10:])
    return "\n".join(lines) + "\n"


def passing(check, system):
    names = launch_record.required(check, system)
    return {"checks": {name: "passed" for name in names}, "failed": [], "skipped": {}}


class Required(unittest.TestCase):

    def test_every_check_of_the_workflow_has_a_list(self):
        for check in client_matrix.CHECKS:
            if check.startswith("launch"):
                self.assertTrue(launch_record.required(check, "Linux"), check)

    def test_only_linux_has_to_run_what_needs_its_display_and_its_keys(self):
        linux = set(launch_record.required("launch", "Linux"))
        for system in ("Windows", "macOS"):
            self.assertEqual({"noDisplayIsRefused", "escapeStopsControl"},
                             linux - set(launch_record.required("launch", system)), system)

class Problems(unittest.TestCase):

    def problems(self, record, system="Linux"):
        return launch_record.problems("launch-person", system, record)

    def test_accepts_a_record_in_which_everything_passed(self):
        self.assertEqual([], self.problems(passing("launch-person", "Linux")))

    def test_refuses_a_check_that_did_not_run(self):
        record = passing("launch-person", "Linux")
        del record["checks"]["instanceIsMade"]
        self.assertEqual(["instanceIsMade did not run"], self.problems(record))

    def test_refuses_a_check_that_did_not_pass(self):
        record = passing("launch-person", "Linux")
        record["checks"]["instanceIsMade"] = "no game"
        self.assertEqual(["instanceIsMade: no game"], self.problems(record))

    def test_refuses_a_record_that_lists_a_failure(self):
        record = passing("launch-person", "Linux")
        record["failed"] = ["other"]
        self.assertEqual(["failed: other"], self.problems(record))

    def test_refuses_a_check_the_list_does_not_know(self):
        for part in ("checks", "skipped"):
            record = passing("launch-person", "Linux")
            record[part]["aRenamedCheck"] = "passed"
            self.assertEqual(["aRenamedCheck is not in the list of launch-person"], self.problems(record), part)

    def test_accepts_what_the_driver_says_it_left_out(self):
        record = passing("launch-person", "Linux")
        record["skipped"] = {"aGameStartedByLoomSurvives": "no Loom"}
        self.assertEqual([], self.problems(record))

    def test_refuses_high_integrity_on_windows(self):
        record = passing("launch-person", "Windows")
        record["checks"]["raisedRightsAreRefused"] = "passed"
        self.assertEqual(1, len(self.problems(record, "Windows")))


class Steps(unittest.TestCase):

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        (self.root / "client/ci").mkdir(parents=True)
        shutil.copy(CI / "launch_record.py", self.root / "client/ci")

    def run_step(self, job_name, step_name, gradle, environment):
        (self.root / "gradlew").write_text("#!/usr/bin/env bash\n" + gradle, newline="\n")
        (self.root / "gradlew").chmod(0o755)
        (self.root / "step.sh").write_text(STUBS + script(job_name, step_name), newline="\n")
        temp = self.root.as_posix()
        return subprocess.run(
            [shutil.which("bash"), "step.sh"], cwd=self.root, capture_output=True, text=True, timeout=120,
            env={**os.environ, "REAL_PYTHON": Path(sys.executable).as_posix(), "RUNNER_TEMP": temp,
                 "GITHUB_STEP_SUMMARY": temp + "/summary.md", "MEDIUM_WAY": "a way", **environment})

    def launch(self, system, record, gradle=0, pwsh=0):
        source = ""
        if record is not None:
            (self.root / "record.json").write_text(json.dumps(record))
            source = (self.root / "record.json").as_posix()
        windows = system == "Windows"
        fake = ('[ "$RUNNER_OS" = Windows ] || write_record\n' + f"exit {gradle}\n")
        done = self.run_step("launch", "Run the launch check", fake, {
            "RUNNER_OS": system, "RUNNER_ARCH": "X64", "JAVA_HOME_21_X64": "j21", "JAVA_HOME_25_X64": "j25",
            "MC": "1.21.8", "CHECK": "launch-person", "RECORD": source, "PWSH_STATUS": str(pwsh if windows else 0)})
        return done.returncode

    def test_a_launch_job_passes_with_a_complete_record(self):
        for system in ("Linux", "macOS", "Windows"):
            self.assertEqual(0, self.launch(system, passing("launch-person", system)), system)

    def test_a_launch_job_fails_without_a_record(self):
        for system in ("Linux", "Windows"):
            self.assertNotEqual(0, self.launch(system, None), system)

    def test_a_launch_job_fails_when_a_check_is_missing(self):
        record = passing("launch-person", "Linux")
        del record["checks"]["aGameAPersonStartedSurvives"]
        self.assertNotEqual(0, self.launch("Linux", record))

    def test_a_launch_job_ends_with_the_status_of_the_driver(self):
        self.assertEqual(3, self.launch("Linux", passing("launch-person", "Linux"), gradle=3))

    def test_a_launch_job_ends_with_the_status_at_medium_integrity(self):
        self.assertEqual(5, self.launch("Windows", passing("launch-person", "Windows"), pwsh=5))

    def modules(self, system, status, report="<testsuite/>"):
        reports = self.root / "orchestrator/build/test-results/test"
        reports.mkdir(parents=True, exist_ok=True)
        for name in ("client.DetachedStartTest", "client.MultiMcTest$OnWindows", "client.NetworkDriveTest"):
            (reports / f"TEST-moe.vitamin.minecraft.mcp.orchestrator.{name}.xml").write_text(report)
        windows = system == "Windows"
        done = self.run_step("modules", "Test the modules", f"exit {0 if windows else status}\n", {
            "RUNNER_OS": system, "TASKS": ":orchestrator:test", "RECORD": "",
            "PWSH_STATUS": str(status if windows else 0)})
        return done.returncode

    def test_a_module_job_passes_when_the_tests_pass(self):
        for system in ("Linux", "Windows"):
            self.assertEqual(0, self.modules(system, 0), system)

    def test_a_module_job_fails_at_a_failed_test_although_the_command_passed(self):
        for found in ("failure", "error"):
            report = f'<testsuite>\n  <testcase>\n    <{found} message="no"/>\n  </testcase>\n</testsuite>\n'
            for system in ("Linux", "Windows"):
                self.assertNotEqual(0, self.modules(system, 0, report), (system, found))

    def test_a_module_job_passes_although_a_test_printed_an_error_tag(self):
        report = "<testsuite>\n  <system-out><![CDATA[read <error> of it]]></system-out>\n</testsuite>\n"
        self.assertEqual(0, self.modules("Linux", 0, report))

    def test_a_module_job_fails_without_any_report(self):
        done = self.run_step("modules", "Test the modules", "exit 0\n", {
            "RUNNER_OS": "Linux", "TASKS": ":orchestrator:test", "RECORD": "", "PWSH_STATUS": "0"})
        self.assertNotEqual(0, done.returncode)

    def test_a_module_job_ends_with_the_status_of_the_tests(self):
        for system in ("Linux", "Windows"):
            self.assertEqual(3, self.modules(system, 3), system)


class AtMedium(unittest.TestCase):

    def script(self):
        return (CI / "launch/as_medium.ps1").read_text(encoding="utf-8")

    def test_the_command_runs_only_after_the_integrity_was_seen_to_be_medium(self):
        script = self.script()
        check = re.search(r'S-1-16-8192`" > nul \|\| goto wrong"', script)
        self.assertIsNotNone(check)
        self.assertLess(check.start(), script.index('"call $quoted'))
        self.assertIn('echo 90 > `"$lab\\done`""', script.split("':wrong'")[1])

    def test_every_caller_waits_less_than_its_job_may_take(self):
        for file, name in (("client.yml", "modules"), ("client.yml", "launch"), ("stage5-lab.yml", "real-multimc")):
            if not (CI.parents[1] / ".github/workflows" / file).exists():
                continue
            text = job(workflow(file), name)
            limit = int(re.search(r"(?m)^    timeout-minutes: (\d+)", text)[1])
            call = re.search(r"as_medium\.ps1 -Way .*?-Minutes (\d+)", text, re.DOTALL)
            self.assertIsNotNone(call, name)
            self.assertLessEqual(int(call[1]), limit - 15, name)

    def test_the_private_home_is_opened_however_the_run_ends(self):
        before, after = self.script().split("finally {")
        self.assertIn('Set-Content -Encoding ascii "$lab\\open.cmd"', before)
        self.assertLess(after.index("taskkill.exe"), after.index('Start-Process -FilePath "$lab\\open.cmd" -Credential $who'))
        run = before.split("$lines = @('@echo off')")[1].split("open.cmd")[0]
        self.assertNotIn("$PrivateHome", run.split("if ($PrivateHome)")[0])
        self.assertNotIn("$lines += @(\n        \"rmdir", self.script().replace("\r\n", "\n"))

    def test_the_log_is_printed_however_the_wait_ends(self):
        script = self.script()
        self.assertIn("$started.WaitForExit($Minutes * 60 * 1000)", script)
        after = script.split("finally {")[1]
        self.assertIn('Get-Content "$lab\\output.log"', after)


if __name__ == "__main__":
    unittest.main()
