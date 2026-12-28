import io
import json
import os
import re
import shutil
import subprocess
import tempfile
import unittest
import urllib.error
import zipfile
from pathlib import Path
from unittest import mock

import client_matrix
import release
from test_client_matrix import tree

CI = Path(__file__).resolve().parent
WORKFLOWS = CI.parents[1] / ".github/workflows"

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


def mod(file, version, minecraft):
    jar(file, {"fabric.mod.json": json.dumps({"version": version, "depends": {"minecraft": minecraft}})})


def workflow(name):
    return (WORKFLOWS / name).read_text(encoding="utf-8")


def job(text, name):
    found = re.search(rf"^  {name}:\n(.*?)(?=^  [a-z-]+:\n|\Z)", text, re.MULTILINE | re.DOTALL)
    return found.group(1)


def permissions(text, indent):
    found = re.search(rf"^{indent}permissions:\n((?:{indent}  .*\n)+)", text, re.MULTILINE)
    return None if found is None else sorted(line.strip() for line in found.group(1).splitlines())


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

    def built(self, version, jar_version="4.0.0", name=None, minecraft=None):
        mod(self.root / "client/client-mod/versions" / version / "build/libs" /
            (name or f"vitaminmcp-client-mod-{version}-{jar_version}.jar"), jar_version, minecraft or version)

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
        mod(self.dist / "client-mods/vitaminmcp-client-mod-1.20.4.jar", "4.0.0", "1.20.4")
        with self.assertRaisesRegex(release.Refused, "1.20.4"):
            release.check(self.root, "4.0.0", self.dist)

    def test_refuses_a_mod_of_another_version_than_the_tag(self):
        self.collected(["1.21.8"])
        mod(self.dist / "client-mods/vitaminmcp-client-mod-1.21.8.jar", "0.1.0", "1.21.8")
        with self.assertRaisesRegex(release.Refused, "0.1.0"):
            release.check(self.root, "4.0.0", self.dist)

    def test_refuses_a_jar_built_for_another_minecraft_than_its_name(self):
        self.collected(["1.21.8"])
        mod(self.dist / "client-mods/vitaminmcp-client-mod-1.21.8.jar", "4.0.0", "1.21.7")
        with self.assertRaisesRegex(release.Refused, "1.21.7"):
            release.check(self.root, "4.0.0", self.dist)

    def test_refuses_to_collect_a_jar_built_for_another_minecraft(self):
        tree(self.root, ["1.21.8"])
        self.built("1.21.8", minecraft="1.21.7")
        with self.assertRaisesRegex(release.Refused, "1.21.7"):
            release.collect(self.root, "4.0.0", self.dist / "client-mods")

    def test_fails_for_a_mod_without_any_version_folder(self):
        (self.root / "client/client-mod").mkdir(parents=True)
        self.assertEqual(1, release.main(["check", "--root", str(self.root), "--version", "4.0.0",
                                          "--dist", str(self.dist)]))
        self.assertEqual(1, release.main(["versions", "--root", str(self.root)]))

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
        self.tagged = self.root / "client/ci/client_matrix.py"
        shutil.copyfile(CI / "client_matrix.py", self.tagged)
        self.expected = client_matrix.expected_jobs(self.root)
        self.run = {"id": 7, "head_sha": "abc", "head_branch": "master", "event": "push", "conclusion": "success"}
        self.jobs = [{"name": name, "conclusion": "success"} for name in self.expected]
        self.asked = []

    def fetch(self, path):
        self.asked.append(path)
        if "/jobs" in path:
            size, page = (int(value) for value in re.search(r"per_page=(\d+)&page=(\d+)$", path).groups())
            return {"total_count": len(self.jobs), "jobs": self.jobs[(page - 1) * size:page * size]}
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

    def test_reads_the_jobs_in_pages_that_github_can_answer_in_time(self):
        self.jobs += [{"name": f"extra {n}", "conclusion": "success"} for n in range(100)]
        self.assertEqual(7, self.proof())
        pages = [path for path in self.asked if "/jobs" in path]
        self.assertTrue(all("per_page=30&" in path for path in pages), pages)
        self.assertEqual(-(-len(self.jobs) // 30), len(pages))

    def test_a_failed_job_on_the_last_page_is_seen(self):
        self.jobs += [{"name": f"extra {n}", "conclusion": "success"} for n in range(100)]
        self.jobs[-1]["conclusion"] = "failure"
        self.refused("extra 99 was failure")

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

    def test_expects_the_jobs_the_tag_lists_rather_than_todays(self):
        with self.tagged.open("a", encoding="utf-8") as file:
            file.write('\nLINUX = "ubuntu-22.04"\nSYSTEMS = [LINUX]\nFIXED_JOBS = ["Client gate"]\n')
        self.jobs = [{"name": name, "conclusion": "success"} for name in
                     ["Client gate", "Mod tests 1.21.8", "Mod tests 26.1.2"]
                     + [f"{check} {mc} on ubuntu-22.04 (1)" for mc in ("1.21.8", "26.1.2")
                        for check in client_matrix.CHECKS]
                     + [f"{check} 1.21.8 on ubuntu-22.04" for check in ("launch", "launch-ends", "launch-person")]
                     + ["launch 26.1.2 on ubuntu-22.04"]]
        self.assertEqual(7, self.proof())

    def test_refuses_a_tag_with_the_mod_and_no_job_list(self):
        self.tagged.unlink()
        self.refused("client_matrix.py")

    def test_reads_every_page_of_jobs(self):
        self.jobs = [{"name": f"extra {n}", "conclusion": "success"} for n in range(100)] + self.jobs
        self.assertEqual(7, self.proof())

    def test_asks_nothing_for_an_old_tag_without_the_mod(self):
        with tempfile.TemporaryDirectory() as empty:
            self.assertIsNone(release.proof(empty, "o/r", "abc", self.fetch))
        self.assertEqual([], self.asked)

    def test_the_job_names_it_expects_are_those_the_workflow_gives(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/client.yml").read_text(encoding="utf-8")
        modules = "Module and launcher tests on "
        driver = "Smoke driver tests ("
        for name in client_matrix.FIXED_JOBS:
            if name.startswith(driver):
                self.assertIn(f"'{name[len(driver):-1]}'", job(workflow, "driver"))
            elif name.startswith(modules):
                self.assertIn(f"          - os: {name[len(modules):]}\n", job(workflow, "modules"))
            else:
                self.assertIn(f"    name: {name}\n", workflow)
        self.assertIn(f"    name: {driver}${{{{ matrix.part }}}})\n", workflow)
        self.assertIn(f"    name: {modules}${{{{ matrix.os }}}}\n", workflow)
        self.assertIn("    name: Mod tests ${{ matrix.mc }}\n", workflow)
        self.assertIn("    name: ${{ matrix.check }} ${{ matrix.mc }} on ${{ matrix.os }}\n", workflow)
        self.assertIn("    name: ${{ matrix.check }} ${{ matrix.mc }} on ${{ matrix.os }} (${{ matrix.shard }})\n",
                      workflow)


class Github(unittest.TestCase):

    def ask(self, *answers):
        def answer(request, timeout):
            self.asked += 1
            given = answers[min(self.asked, len(answers)) - 1]
            if isinstance(given, Exception):
                raise given
            return io.BytesIO(given)
        self.asked = 0
        self.waits = []
        with mock.patch.dict(os.environ, {"GH_TOKEN": "token"}), \
                mock.patch("urllib.request.urlopen", answer), mock.patch("time.sleep", self.waits.append):
            return release.github("/repos/o/r")

    @staticmethod
    def error(code):
        return urllib.error.HTTPError("https://api.github.com/repos/o/r", code, "no", {}, None)

    def test_asks_again_after_an_error_of_the_server_or_the_network(self):
        self.assertEqual({"a": 1}, self.ask(self.error(502), urllib.error.URLError("reset"), TimeoutError(),
                                            b'{"a": 1}'))
        self.assertEqual(4, self.asked)
        self.assertEqual([5, 15, 30], self.waits)

    def test_gives_up_after_the_last_try(self):
        with self.assertRaises(urllib.error.HTTPError):
            self.ask(self.error(502))
        self.assertEqual(5, self.asked)

    def test_does_not_repeat_a_question_that_was_refused(self):
        for code in (401, 403, 404):
            with self.assertRaises(urllib.error.HTTPError):
                self.ask(self.error(code))
            self.assertEqual(1, self.asked)


class Workflows(unittest.TestCase):

    def test_a_manual_run_on_master_cancels_no_other(self):
        self.assertIn("  group: client-${{ github.event_name }}-"
                      "${{ github.ref == 'refs/heads/master' && github.run_id || github.ref }}\n",
                      workflow("client.yml"))

    def test_the_client_run_runs_the_system_tests_of_the_launcher_on_every_system(self):
        modules = job(workflow("client.yml"), "modules")
        self.assertEqual(3, modules.count(":orchestrator:test"))
        self.assertEqual(2, modules.count("-Dvitaminmcp.systemTests=true"))
        for name in ("DetachedStartTest", "NetworkDriveTest", "MultiMcTest\\$OnWindows"):
            self.assertIn(name, modules)

    def test_windows_runs_the_launcher_at_the_way_to_medium_integrity_that_the_script_knows(self):
        client = workflow("client.yml")
        way = client.split("\n  MEDIUM_WAY: ")[1].splitlines()[0]
        script = (CI / "launch/as_medium.ps1").read_text(encoding="utf-8")
        self.assertIn(f"$Way -ne '{way}'", script)
        for name in ("modules", "launch"):
            self.assertIn('as_medium.ps1 -Way "$MEDIUM_WAY"', job(client, name), name)

    def test_the_local_user_opens_what_it_kept_to_itself_before_the_upload(self):
        self.assertIn('-PrivateHome "$(cygpath -w "$PWD/smoke-out/run-1/home")"', job(workflow("client.yml"), "launch"))
        script = (CI / "launch/as_medium.ps1").read_text(encoding="utf-8")
        for part in ("agents", "clients"):
            self.assertIn(f"$PrivateHome\\{part}", script)

    def test_the_secret_of_the_local_user_is_never_on_a_command_line_or_in_a_file(self):
        for line in (CI / "launch/as_medium.ps1").read_text(encoding="utf-8").splitlines():
            if "$secret" in line:
                self.assertRegex(line, r"^\s*\$secret = |-Password |\[pscredential\]::new")

    def test_every_step_with_a_script_that_windows_may_run_names_its_shell(self):
        jobs = re.split(r"(?m)^  (?=[a-z][\w-]*:\n)", workflow("client.yml").split("\njobs:\n")[1])
        looked, unnamed = set(), []
        for text in jobs:
            runs_on = re.search(r"runs-on: (.*)", text)
            if not runs_on or not ("windows" in runs_on[1] or "matrix.os" in runs_on[1]):
                continue
            looked.add(text.split(":")[0])
            if "    defaults:\n      run:\n        shell:" in text:
                continue
            for step in text.split("\n      - ")[1:]:
                script = re.search(r"(?m)^(?:        )?run:", step)
                elsewhere = re.search(r"(?m)^        if: runner\.os == '(Linux|macOS)'$", step)
                if script and not elsewhere and not re.search(r"(?m)^        shell:", step):
                    unnamed.append(step.splitlines()[0])
        self.assertLessEqual({"modules", "smoke", "launch", "launch-windows", "contract-windows"}, looked)
        self.assertEqual([], unnamed)

    def test_only_the_release_job_may_write(self):
        text = workflow("release.yml")
        self.assertEqual(["contents: read"], permissions(text, ""))
        self.assertEqual(["actions: read", "contents: read"], permissions(job(text, "proof"), "    "))
        self.assertEqual(["contents: write", "id-token: write"], permissions(job(text, "release"), "    "))
        self.assertIsNone(permissions(job(text, "build-runners"), "    "))
        self.assertIsNone(permissions(job(text, "build-client-mods"), "    "))
        self.assertEqual(2, text.count(": write\n"))

    def test_only_the_intel_mac_runner_is_built_with_a_node_whose_binary_has_room_for_the_blob(self):
        runners = job(workflow("release.yml"), "build-runners")
        self.assertIn("            os: macos-15-intel\n            node: '24.23.0'\n", runners)
        self.assertEqual(1, runners.count(" node: "))
        self.assertIn("          node-version: ${{ matrix.node || '24' }}\n", runners)

    def gate(self, results, smoke, launch):
        text = job(workflow("client.yml"), "client")
        script = "\n".join(line[10:] for line in text.split("        run: |\n")[1].splitlines())
        return subprocess.run([shutil.which("bash"), "-c", script], capture_output=True, text=True,
                              env={**os.environ, "RESULTS": results, "CLIENT": "true", "SMOKE": smoke,
                                   "LAUNCH": launch}).returncode

    def test_the_gate_accepts_a_skip_only_for_a_list_that_asked_for_nothing(self):
        self.assertEqual(0, self.gate("success success", "[{}]", "[{}]"))
        self.assertEqual(0, self.gate("success skipped", "[]", "[{}]"))
        self.assertEqual(0, self.gate("skipped skipped", "[]", "[]"))
        self.assertEqual(1, self.gate("success skipped", "[{}]", "[{}]"))
        self.assertEqual(1, self.gate("skipped skipped", "[]", "[{}]"))
        self.assertEqual(1, self.gate("failure success", "[{}]", "[{}]"))

    def test_a_change_of_the_bot_runner_runs_the_client_jobs(self):
        self.assertIn("|bot/bot-runner-node|", job(workflow("client.yml"), "changes"))

    def step(self, text, name):
        found = [part for part in text.split("\n      - ") if part.startswith("name: " + name + "\n")]
        self.assertEqual(1, len(found), name)
        return found[0]

    def test_every_check_but_capture_gets_the_mcp_server(self):
        smoke = job(workflow("client.yml"), "smoke")
        asking = [check for check in client_matrix.CHECKS if check != "capture"]
        self.assertIn(f"        if: contains(fromJSON('{json.dumps(asking)}'), matrix.check)\n",
                      self.step(smoke, "Fetch the MCP server and the agent plugin"))
        self.assertIn(f"            {' | '.join(asking)})\n              jars=(\"-Pmcp.jar=",
                      self.step(smoke, "Run the smoke test"))

    def test_every_check_behind_a_proxy_gets_its_pinned_proxy(self):
        smoke = job(workflow("client.yml"), "smoke")
        run = self.step(smoke, "Run the smoke test")
        for proxy, condition, asked, given in (
                ("Velocity", "contains(fromJSON('[\"pairing\", \"proxy\"]'), matrix.check)",
                 '[ "$CHECK" = "pairing" ] || [ "$CHECK" = "proxy" ]', "velocity.jar=$(path \"$PWD/velocity.jar"),
                ("BungeeCord", "matrix.check == 'proxy-bungee'",
                 '[ "$CHECK" = "proxy-bungee" ]', "bungee.jar=$(path \"$PWD/bungeecord.jar")):
            with self.subTest(proxy):
                download = self.step(smoke, f"Download the pinned {proxy} proxy")
                self.assertIn(f"        if: {condition}\n", download)
                self.assertRegex(download, rf"\n          {proxy.upper()}_SHA256: [0-9a-f]{{64}}\n")
                self.assertIn("$CURL ", download)
                self.assertIn(f'"${{{proxy.upper()}_SHA256}}  {proxy.lower()}.jar" | sha256sum -c -', download)
                self.assertIn(f'if {asked}; then\n            jars+=("-P{given}', run)

    def test_the_checks_behind_a_proxy_of_their_own_get_a_bot_runner(self):
        smoke = job(workflow("client.yml"), "smoke")
        condition = "        if: contains(fromJSON('[\"proxy\", \"proxy-bungee\"]'), matrix.check)\n"
        self.assertIn(condition + "        uses: actions/setup-node@v5\n",
                      self.step(smoke, "Set up Node for the bot runner"))
        self.assertIn(condition + "        shell: bash\n        working-directory: bot/bot-runner-node\n        run: npm ci",
                      self.step(smoke, "Install the libraries of the bot runner"))
        self.assertIn('if [ "$CHECK" = "proxy" ] || [ "$CHECK" = "proxy-bungee" ]; then\n'
                      '            jars+=("-Prunner.script=$(path "$PWD/bot/bot-runner-node/runner.mjs")")',
                      self.step(smoke, "Run the smoke test"))

    def test_every_version_without_a_cache_of_its_own_gets_the_shared_libraries(self):
        client = workflow("client.yml")
        without = [entry["mc"] for entry in client_matrix.mods(CI.parents[1]) if not entry["cache"]]
        self.assertTrue(without)
        libraries = job(client, "libraries")
        self.assertNotIn("CLIENT_VERSIONS", libraries)
        self.assertIn("./gradlew assemble test --test-dry-run", libraries)
        self.assertIn("./gradlew downloadMarkerClient -x downloadAssets", libraries)
        saved = self.step(libraries, "Keep them for the jobs of the versions without a cache")
        paths = saved.split("path: |\n")[1].split("key: ")[0]
        key = saved.split("key: ")[1].splitlines()[0]
        for name in ("mod", "smoke"):
            text = job(client, name)
            restored = self.step(text, "Restore the libraries of the versions without a cache")
            self.assertIn("if: ${{ !matrix.cache }}", restored, name)
            self.assertIn("path: |\n" + paths, restored, name)
            self.assertIn("key: " + key + "\n", restored, name)
            self.assertIn("restore-keys: client-libs-", restored, name)

    def test_the_client_run_builds_and_collects_the_mod_jars_as_the_release_does(self):
        client = job(workflow("client.yml"), "client-mods")
        released = job(workflow("release.yml"), "build-client-mods")
        tested = job(workflow("client.yml"), "mod")
        self.assertIn("retry-downloads.sh ./gradlew assemble --no-daemon", released)
        self.assertIn('./gradlew ":${MC}:assemble" ":${MC}:test" --test-dry-run', tested)
        self.assertIn("name: client-mod-jar-${{ matrix.mc }}", tested)
        self.assertIn("needs: [changes, mod]", client)
        self.assertIn("pattern: client-mod-jar-*", client)
        self.assertNotIn("gradlew", client)
        for text in (client, released):
            self.assertIn("release.py collect --version", text)
        self.assertIn("needs: [changes, jars, unit, driver, modules, launch-windows, contract-windows, mod, client-mods, smoke, launch]",
                      job(workflow("client.yml"), "client"))


def lab_forgotten(environment, root):
    master = environment.get("GITHUB_REF") == "refs/heads/master" or environment.get("GITHUB_BASE_REF") == "master"
    return master and (root / ".github/workflows/stage5-lab.yml").exists()


class Lab(unittest.TestCase):

    def test_the_temporary_lab_workflow_does_not_go_to_master(self):
        self.assertFalse(lab_forgotten(os.environ, CI.parents[1]),
                         "remove .github/workflows/stage5-lab.yml before this goes to master")

    def test_notices_the_lab_on_a_push_and_a_pull_request_to_master_only(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / ".github/workflows").mkdir(parents=True)
            (root / ".github/workflows/stage5-lab.yml").write_text("")
            self.assertTrue(lab_forgotten({"GITHUB_REF": "refs/heads/master"}, root))
            self.assertTrue(lab_forgotten({"GITHUB_BASE_REF": "master"}, root))
            self.assertFalse(lab_forgotten({"GITHUB_REF": "refs/heads/feat/real-client"}, root))


class Retry(unittest.TestCase):

    def run_it(self, says, fails):
        with tempfile.TemporaryDirectory() as directory:
            tries = Path(directory) / "tries"
            command = (f'echo x >> "$TRIES"; if [ "$(wc -l < "$TRIES")" -le {fails} ]; '
                       f'then echo "{says}"; exit 1; fi')
            done = subprocess.run(
                [shutil.which("bash"), (CI / "retry-downloads.sh").as_posix(), "bash", "-c", command],
                env={**os.environ, "TRIES": tries.as_posix(), "RETRY_WAITS": "0.1 0.1"},
                capture_output=True, text=True)
            return done.returncode, len(tries.read_text().split())

    def test_tries_again_after_a_download_that_failed(self):
        self.assertEqual((0, 2), self.run_it("Could not resolve com.mojang:minecraft", 1))

    def test_gives_up_after_the_last_wait(self):
        self.assertEqual((1, 3), self.run_it("Read timed out", 9))

    def test_does_not_try_a_compile_error_again(self):
        self.assertEqual((1, 1), self.run_it("error: cannot find symbol", 9))


if __name__ == "__main__":
    unittest.main()
