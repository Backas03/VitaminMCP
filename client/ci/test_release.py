import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import release
from test_client_matrix import tree

FIXED = [
    "VitaminMCP.jar",
    "mcp-server.jar",
    "runners/bot-runner-linux-x64",
    "runners/bot-runner-linux-arm64",
    "runners/bot-runner-darwin-x64",
    "runners/bot-runner-darwin-arm64",
    "runners/bot-runner-win-x64.exe",
    "assets/bot-runner-viewer-win-x64.tgz",
]


def jar(file, entries):
    file.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(file, "w") as archive:
        for name, content in entries.items():
            archive.writestr(name, content)


def mod(file, version):
    jar(file, {"fabric.mod.json": json.dumps({"version": version})})


class Assets(unittest.TestCase):

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.dist = self.root / "build/dist"
        for asset in FIXED:
            if asset.endswith(".jar"):
                jar(self.dist / asset, {"plugin.yml": "name: VitaminMCP"})
            else:
                (self.dist / asset).parent.mkdir(parents=True, exist_ok=True)
                (self.dist / asset).write_text("x")

    def built(self, version, jar_version="4.0.0", name=None):
        mod(self.root / "client/client-mod/versions" / version / "build/libs" /
            (name or f"vitaminmcp-client-mod-{version}-{jar_version}.jar"), jar_version)

    def collected(self, versions):
        tree(self.root, versions)
        for version in versions:
            self.built(version)
        release.collect(self.root, "4.0.0", self.dist / "client-mods")

    def test_names_each_mod_jar_after_its_minecraft_version(self):
        self.collected(["1.21.8", "26.1.2"])
        self.assertEqual(["vitaminmcp-client-mod-1.21.8.jar", "vitaminmcp-client-mod-26.1.2.jar"],
                         sorted(file.name for file in (self.dist / "client-mods").iterdir()))

    def test_leaves_the_sources_jar_behind(self):
        tree(self.root, ["1.21.8"])
        self.built("1.21.8")
        self.built("1.21.8", name="vitaminmcp-client-mod-1.21.8-4.0.0-sources.jar")
        release.collect(self.root, "4.0.0", self.dist / "client-mods")
        self.assertEqual(1, len(list((self.dist / "client-mods").iterdir())))

    def test_refuses_a_version_folder_that_built_nothing(self):
        tree(self.root, ["1.21.8"])
        with self.assertRaisesRegex(release.Refused, "1.21.8"):
            release.collect(self.root, "4.0.0", self.dist / "client-mods")

    def test_lists_the_fixed_assets_and_one_jar_a_folder(self):
        self.collected(["1.21.8", "26.1.2"])
        self.assertEqual(FIXED + ["client-mods/vitaminmcp-client-mod-1.21.8.jar",
                                  "client-mods/vitaminmcp-client-mod-26.1.2.jar"],
                         release.check(self.root, "4.0.0", self.dist))

    def test_an_old_tag_without_the_mod_has_no_mod_jars(self):
        self.assertEqual(FIXED, release.check(self.root, "3.2.3", self.dist))

    def test_refuses_a_missing_mod_jar(self):
        self.collected(["1.21.8", "26.1.2"])
        (self.dist / "client-mods/vitaminmcp-client-mod-26.1.2.jar").unlink()
        with self.assertRaisesRegex(release.Refused, "26.1.2"):
            release.check(self.root, "4.0.0", self.dist)

    def test_refuses_a_mod_jar_no_folder_asked_for(self):
        self.collected(["1.21.8"])
        mod(self.dist / "client-mods/vitaminmcp-client-mod-1.20.4.jar", "4.0.0")
        with self.assertRaisesRegex(release.Refused, "1.20.4"):
            release.check(self.root, "4.0.0", self.dist)

    def test_refuses_a_mod_of_another_version_than_the_tag(self):
        self.collected(["1.21.8"])
        mod(self.dist / "client-mods/vitaminmcp-client-mod-1.21.8.jar", "0.1.0")
        with self.assertRaisesRegex(release.Refused, "0.1.0"):
            release.check(self.root, "4.0.0", self.dist)

    def test_refuses_a_missing_fixed_asset(self):
        (self.dist / "mcp-server.jar").unlink()
        with self.assertRaisesRegex(release.Refused, "mcp-server.jar"):
            release.check(self.root, "3.2.3", self.dist)

    def test_refuses_the_test_plugin_inside_a_jar(self):
        jar(self.dist / "VitaminMCP.jar", {"moe/vitamin/minecraft/mcp/testplugin/TestPlugin.class": "x"})
        with self.assertRaisesRegex(release.Refused, "test plugin"):
            release.check(self.root, "3.2.3", self.dist)

    def test_refuses_the_test_plugin_as_a_file(self):
        jar(self.dist / "vitaminmcp-test-plugin.jar", {"plugin.yml": "x"})
        with self.assertRaisesRegex(release.Refused, "test plugin"):
            release.no_test_plugin(self.dist)


class Proof(unittest.TestCase):

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        tree(self.root, ["1.21.8", "26.1.2"])
        self.expected = release.expected_jobs(self.root)
        self.run = {"id": 7, "head_sha": "abc", "head_branch": "master", "event": "push", "conclusion": "success"}
        self.jobs = [{"name": name, "conclusion": "success"} for name in self.expected]
        self.asked = []

    def fetch(self, path):
        self.asked.append(path)
        if "/jobs" in path:
            page = int(path.rsplit("page=", 1)[1])
            return {"total_count": len(self.jobs), "jobs": self.jobs[(page - 1) * 100:page * 100]}
        return {"workflow_runs": [self.run]}

    def proof(self):
        return release.proof(self.root, "o/r", "abc", self.fetch)

    def refused(self, reason):
        with self.assertRaisesRegex(release.Refused, reason):
            self.proof()

    def test_accepts_a_run_on_master_in_which_every_job_passed(self):
        self.assertEqual(7, self.proof())
        self.assertIn("head_sha=abc", self.asked[0])
        self.assertIn("branch=master", self.asked[0])

    def test_expects_a_game_job_and_the_mod_tests_for_every_folder(self):
        self.assertIn("act 26.1.2 on ubuntu-24.04 (1)", self.expected)
        self.assertIn("Mod tests 26.1.2", self.expected)
        self.assertIn("Client gate", self.expected)

    def test_refuses_a_commit_with_no_run(self):
        self.run = {**self.run, "head_sha": "def"}
        self.refused("no successful Client run")

    def test_refuses_a_run_on_another_branch(self):
        self.run["head_branch"] = "feat/real-client"
        self.refused("no successful Client run")

    def test_refuses_a_pull_request_run(self):
        self.run["event"] = "pull_request"
        self.refused("no successful Client run")

    def test_refuses_a_failed_run(self):
        self.run["conclusion"] = "failure"
        self.refused("no successful Client run")

    def test_refuses_a_run_that_skipped_the_game_jobs(self):
        self.jobs = [{"name": "Look for client changes", "conclusion": "success"},
                     {"name": "Jars the game jobs drive", "conclusion": "skipped"},
                     {"name": "Client gate", "conclusion": "success"}]
        self.refused("skipped")

    def test_refuses_a_run_that_left_a_version_out(self):
        self.jobs = [job for job in self.jobs if job["name"] != "act 26.1.2 on ubuntu-24.04 (1)"]
        self.refused("act 26.1.2 on ubuntu-24.04")

    def test_reads_every_page_of_jobs(self):
        self.jobs = [{"name": f"extra {n}", "conclusion": "success"} for n in range(100)] + self.jobs
        self.assertEqual(7, self.proof())

    def test_asks_nothing_for_an_old_tag_without_the_mod(self):
        with tempfile.TemporaryDirectory() as empty:
            self.assertIsNone(release.proof(empty, "o/r", "abc", self.fetch))
        self.assertEqual([], self.asked)

    def test_the_job_names_it_expects_are_those_the_workflow_gives(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/client.yml").read_text(encoding="utf-8")
        for name in release.FIXED_JOBS:
            self.assertIn(f"    name: {name}\n", workflow)
        self.assertIn("    name: Mod tests ${{ matrix.mc }}\n", workflow)
        self.assertIn("    name: ${{ matrix.check }} ${{ matrix.mc }} on ${{ matrix.os }} (${{ matrix.shard }})\n",
                      workflow)


if __name__ == "__main__":
    unittest.main()
