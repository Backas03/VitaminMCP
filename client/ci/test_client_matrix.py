import os
import io
import contextlib
import json
import re
import tempfile
import unittest
from unittest import mock
from pathlib import Path

import client_matrix

NINE = ["1.21.1", "1.21.3", "1.21.4", "1.21.5", "1.21.6", "1.21.7", "1.21.8", "1.21.11", "26.1.2"]


def tree(root, versions, paper=None, formats=None, spec=None, matrix_file=None):
    root = Path(root)
    for version in versions:
        folder = root / "client/client-mod/versions" / version
        folder.mkdir(parents=True)
        (folder / "gradle.properties").write_text("client.java=21\n")
    for name, content in (
            ("client/ci/paper.json", {v: {"file": v, "sha256": v} for v in (versions if paper is None else paper)}),
            ("client/test-pack/pack-formats.json",
             {"formats": {v: 1 for v in (versions if formats is None else formats)}}),
            ("client/test-pack/marker-spec.json", {"versions": versions if spec is None else spec})):
        file = root / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(json.dumps(content))
    if matrix_file is not None:
        (root / "versions.yaml").write_text("versions:\n" + "".join(f'  - id: "{v}"\n' for v in matrix_file))
    return root


def jobs(entries, check, mc=None, os=None):
    return [e for e in entries if e["check"] == check and mc in (None, e["mc"]) and os in (None, e["os"])]


class Matrix(unittest.TestCase):

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = self.directory.name

    def test_lists_the_version_folders_in_version_order(self):
        tree(self.root, ["26.1.2", "1.21.11", "1.21.8", "1.21.3"])
        self.assertEqual(["1.21.3", "1.21.8", "1.21.11", "26.1.2"], client_matrix.versions(self.root))

    def test_a_tree_without_the_mod_has_no_versions(self):
        self.assertEqual([], client_matrix.versions(self.root))

    def test_refuses_a_mod_without_any_version_folder(self):
        (Path(self.root) / "client/client-mod/versions").mkdir(parents=True)
        with self.assertRaisesRegex(client_matrix.Refused, "no version folder"):
            client_matrix.versions(self.root)

    def test_refuses_a_version_folder_without_gradle_properties(self):
        tree(self.root, ["1.21.8"])
        (Path(self.root) / "client/client-mod/versions/1.21.9").mkdir()
        with self.assertRaisesRegex(client_matrix.Refused, "1.21.9"):
            client_matrix.versions(self.root)
        self.assertEqual(1, client_matrix.main(self.root))

    def test_runs_every_check_without_a_proxy_on_linux_for_every_folder(self):
        tree(self.root, NINE)
        entries = client_matrix.smoke(self.root, full=True)
        for check in ("act", "capture", "control", "attach", "refusals", "diagnose"):
            self.assertEqual(NINE, [e["mc"] for e in jobs(entries, check, os="ubuntu-24.04")])

    def test_keeps_the_other_systems_to_the_two_versions_they_ran(self):
        tree(self.root, NINE)
        entries = client_matrix.smoke(self.root, full=True)
        for check in ("capture", "control", "attach"):
            self.assertEqual(["1.21.8", "26.1.2"], [e["mc"] for e in jobs(entries, check, os="windows-2025")])
            self.assertEqual(["1.21.8", "26.1.2"], [e["mc"] for e in jobs(entries, check, os="macos-15")])
        self.assertEqual(["1.21.8"], [e["mc"] for e in jobs(entries, "act", os="windows-2025")])
        self.assertEqual(["1.21.8"], [e["mc"] for e in jobs(entries, "act", os="macos-15-intel")])

    def test_runs_the_checks_behind_velocity_on_linux_for_the_three_base_versions(self):
        tree(self.root, NINE)
        entries = client_matrix.smoke(self.root, full=True)
        for check in ("pairing", "proxy"):
            self.assertEqual([("ubuntu-24.04", mc) for mc in ("1.21.1", "1.21.8", "26.1.2")],
                             [(e["os"], e["mc"]) for e in jobs(entries, check)])

    def test_runs_the_check_behind_bungeecord_on_linux_for_one_version(self):
        tree(self.root, NINE)
        for full in (True, False):
            self.assertEqual([("ubuntu-24.04", "1.21.8")], [(e["os"], e["mc"]) for e in jobs(
                client_matrix.smoke(self.root, full=full), "proxy-bungee")])

    def test_the_release_waits_for_the_checks_behind_a_proxy(self):
        tree(self.root, NINE)
        self.assertEqual(["proxy 1.21.1 on ubuntu-24.04 (1)", "proxy 1.21.8 on ubuntu-24.04 (1)",
                          "proxy-bungee 1.21.8 on ubuntu-24.04 (1)", "proxy 26.1.2 on ubuntu-24.04 (1)"],
                         [name for name in client_matrix.expected_jobs(self.root) if name.startswith("proxy")])

    def test_runs_refusals_on_linux_only_and_diagnose_on_windows_for_one_version(self):
        tree(self.root, NINE)
        entries = client_matrix.smoke(self.root, full=True)
        self.assertEqual({"ubuntu-24.04"}, {e["os"] for e in jobs(entries, "refusals")})
        self.assertEqual([("windows-2025", "1.21.8")],
                         [(e["os"], e["mc"]) for e in jobs(entries, "diagnose") if e["os"] != "ubuntu-24.04"])

    def test_a_pull_request_runs_three_versions(self):
        tree(self.root, NINE)
        entries = client_matrix.smoke(self.root, full=False)
        self.assertEqual({"1.21.1", "1.21.8", "26.1.2"}, {e["mc"] for e in entries})
        for check in ("refusals", "pairing", "proxy", "diagnose", "act"):
            self.assertEqual(["1.21.1", "1.21.8", "26.1.2"],
                             [e["mc"] for e in jobs(entries, check, os="ubuntu-24.04")])

    def test_checks_the_launch_tool_with_every_version_on_linux_and_two_on_each_mac(self):
        tree(self.root, NINE)
        entries = client_matrix.launches(self.root, full=True)
        self.assertEqual(NINE, [e["mc"] for e in jobs(entries, "launch", os="ubuntu-24.04")])
        for system in ("macos-15", "macos-15-intel"):
            self.assertEqual(["1.21.8", "26.1.2"], [e["mc"] for e in jobs(entries, "launch", os=system)])
        self.assertEqual(["1.21.8"], [e["mc"] for e in jobs(entries, "launch", os="windows-2025")])

    def test_runs_the_ends_and_the_persons_game_apart_from_the_play(self):
        tree(self.root, NINE)
        entries = client_matrix.launches(self.root, full=False)
        for check in ("launch-ends", "launch-person"):
            self.assertEqual(["ubuntu-24.04", "windows-2025", "macos-15", "macos-15-intel"],
                             [e["os"] for e in jobs(entries, check)])
        self.assertEqual(["1.21.1", "1.21.8", "26.1.2"],
                         [e["mc"] for e in jobs(entries, "launch", os="ubuntu-24.04")])

    def test_a_dispatched_run_starts_only_the_launch_checks_it_was_asked_for(self):
        tree(self.root, NINE)
        entries = client_matrix.launches(self.root, full=True, os=["macos-15"], mc=["26.1.2"], checks=["launch"])
        self.assertEqual([{"os": "macos-15", "mc": "26.1.2", "check": "launch"}], entries)
        self.assertEqual([], client_matrix.launches(self.root, full=True, checks=["act"]))

    def test_a_dispatch_of_launch_checks_alone_has_no_smoke_job_and_is_not_refused(self):
        tree(self.root, NINE)
        printed = self.listed({"GITHUB_EVENT_NAME": "workflow_dispatch", "WANTED_CHECK": '["launch-ends"]'})
        self.assertIn("smoke=[]\n", printed)
        self.assertIn('"check":"launch-ends"', printed)

    def test_a_dispatch_as_the_form_offers_it_runs_what_a_push_to_master_runs(self):
        tree(self.root, NINE)
        form = (Path(__file__).resolve().parents[2] / ".github/workflows/client.yml").read_text(encoding="utf-8")
        offered = {f"WANTED_{name.upper()}": re.search(rf"(?ms)^      {name}:\n.*?^        default: '(.*?)'$", form)[1]
                   for name in ("os", "mc", "check", "shards")}
        self.assertIn("launch-person", offered["WANTED_CHECK"])
        self.assertEqual(self.listed({"GITHUB_EVENT_NAME": "push", "GITHUB_REF": "refs/heads/master"}),
                         self.listed({"GITHUB_EVENT_NAME": "workflow_dispatch", **offered}))

    def test_a_check_that_does_not_exist_is_refused(self):
        tree(self.root, NINE)
        for wanted in ({"WANTED_CHECK": '["act", "lunch"]'}, {"WANTED_CHECK": '["launch", "lunch"]'},
                       {"WANTED_CHECK": '["launch"]', "WANTED_MC": '["1.21.8", "9.9.9"]'}):
            with self.subTest(wanted):
                self.listed({"GITHUB_EVENT_NAME": "workflow_dispatch", **wanted}, status=1)

    def test_another_runner_is_taken_and_named_when_only_launch_checks_are_asked_for(self):
        tree(self.root, NINE)
        wanted = {"GITHUB_EVENT_NAME": "workflow_dispatch", "WANTED_OS": '["ubuntu-24.04", "ubuntu-22.04"]'}
        self.assertIn('"os":"ubuntu-22.04"', self.listed({**wanted, "WANTED_CHECK": '["capture"]'}))
        said = io.StringIO()
        self.listed({**wanted, "WANTED_CHECK": '["launch"]'}, said=said)
        self.assertIn("ubuntu-22.04 does not run with these choices", said.getvalue())

    def test_a_check_that_these_choices_leave_out_is_named(self):
        tree(self.root, NINE)
        said = io.StringIO()
        self.listed({"GITHUB_EVENT_NAME": "workflow_dispatch", "WANTED_MC": '["1.21.1"]',
                     "WANTED_CHECK": '["capture", "launch-ends"]'}, said=said)
        self.assertIn("launch-ends does not run with these choices", said.getvalue())
        self.assertNotIn("capture does not run", said.getvalue())

    def test_a_dispatch_that_runs_nothing_at_all_is_refused(self):
        tree(self.root, NINE)
        self.listed({"GITHUB_EVENT_NAME": "workflow_dispatch", "WANTED_OS": '["windows-2025"]',
                     "WANTED_CHECK": '["pairing"]'}, status=1)

    def listed(self, environment, status=0, said=None):
        out = io.StringIO()
        with mock.patch.dict(os.environ, environment, clear=True), contextlib.redirect_stdout(out), \
                contextlib.redirect_stderr(said or io.StringIO()), \
                mock.patch.object(client_matrix, "problems", lambda root: []), \
                mock.patch.object(client_matrix, "differences", lambda root: []):
            self.assertEqual(status, client_matrix.main(self.root))
        return out.getvalue()

    def test_the_release_waits_for_every_launch_job(self):
        tree(self.root, NINE)
        self.assertIn("launch-ends 1.21.8 on macos-15", client_matrix.expected_jobs(self.root))

    def test_only_the_three_versions_keep_a_cache(self):
        tree(self.root, NINE)
        self.assertEqual({"1.21.1", "1.21.8", "26.1.2"},
                         {e["mc"] for e in client_matrix.mods(self.root) if e["cache"]})
        self.assertEqual(NINE, [e["mc"] for e in client_matrix.mods(self.root)])

    def test_narrows_a_dispatched_run_to_what_was_asked(self):
        tree(self.root, NINE)
        entries = client_matrix.smoke(self.root, full=True, os=["ubuntu-24.04"], mc=["1.21.4"], checks=["act"],
                                      shards=[1, 2])
        self.assertEqual([("ubuntu-24.04", "1.21.4", "act", 1), ("ubuntu-24.04", "1.21.4", "act", 2)],
                         [(e["os"], e["mc"], e["check"], e["shard"]) for e in entries])

    def test_refuses_a_version_without_a_folder(self):
        tree(self.root, NINE)
        with self.assertRaisesRegex(client_matrix.Refused, "1.20.4"):
            client_matrix.smoke(self.root, full=True, mc=["1.20.4"])

    def test_refuses_a_request_that_runs_nothing(self):
        tree(self.root, NINE)
        with self.assertRaisesRegex(client_matrix.Refused, "no game job"):
            client_matrix.smoke(self.root, full=True, os=["windows-2025"], checks=["pairing"])

    def test_passes_a_folder_that_has_everything(self):
        tree(self.root, ["1.21.8"])
        self.assertEqual([], client_matrix.problems(self.root))

    def test_fails_a_folder_without_a_server_to_run_it_on(self):
        tree(self.root, ["1.21.8", "1.21.9"], paper=["1.21.8"])
        self.assertEqual(["1.21.9 has no Paper server in client/ci/paper.json"], client_matrix.problems(self.root))

    def test_fails_a_folder_without_a_pack_format(self):
        tree(self.root, ["1.21.8", "1.21.9"], formats=["1.21.8"])
        self.assertEqual(["1.21.9 has no format in client/test-pack/pack-formats.json"],
                         client_matrix.problems(self.root))

    def test_fails_a_folder_the_marker_contract_does_not_name(self):
        tree(self.root, ["1.21.8", "1.21.9"], spec=["1.21.8"])
        self.assertEqual(["1.21.9 is not among the versions of client/test-pack/marker-spec.json"],
                         client_matrix.problems(self.root))

    def test_says_where_the_folders_and_the_server_matrix_differ(self):
        tree(self.root, ["1.21.8", "1.21.9"], matrix_file=["1.21.8", "26.1.2"])
        self.assertEqual(["1.21.9 has a mod folder and is not in versions.yaml",
                          "26.1.2 is in versions.yaml and has no mod folder"],
                         client_matrix.differences(self.root))


class Repository(unittest.TestCase):

    def test_every_version_folder_of_this_repository_can_be_run(self):
        self.assertEqual([], client_matrix.problems(Path(__file__).resolve().parents[2]))


if __name__ == "__main__":
    unittest.main()
