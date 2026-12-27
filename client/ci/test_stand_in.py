import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import stand_in

FAKE = """import json, sys
from pathlib import Path
Path(sys.argv[1]).write_text(json.dumps(sys.argv[2:]))
print("[  OK  ] Loaded version")
print("Arguments:")
print("    --accessToken abc")
print("[  OK  ] Launched", flush=True)
print("[12:00:00] [Render thread/INFO]: Setting user: lab_player")
"""


class StandInTest(unittest.TestCase):

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.data = Path(directory.name) / "a launcher & (1)"
        self.data.mkdir()
        self.asked = self.data / "asked.json"
        fake = self.data / "fake.py"
        fake.write_text(FAKE)
        stand_in.write_data(self.data, [sys.executable, str(fake), str(self.asked)], self.data / "main",
                            ["-Dlab=1"], {})
        self.instance = self.data / "instances/ours"
        self.instance.mkdir()
        (self.instance / "instance.cfg").write_text("InstanceType=OneSix\nname=Ours\nOverrideMemory=true\nMaxMemAlloc=2048\n")
        (self.instance / "mmc-pack.json").write_text(json.dumps({"formatVersion": 1, "components": [
            {"uid": "net.minecraft", "version": "1.21.8"},
            {"uid": "net.fabricmc.intermediary", "version": "1.21.8"},
            {"uid": "net.fabricmc.fabric-loader", "version": "0.20.1"}]}))

    def configure(self, **more):
        file = self.data / stand_in.CONFIG
        file.write_text(json.dumps({**json.loads(file.read_text()), **more}))

    def launch(self, *arguments):
        return subprocess.run([sys.executable, str(Path(stand_in.__file__)), "--data", str(self.data), *arguments],
                              capture_output=True, text=True, timeout=60)

    def test_starts_the_game_of_the_instance_at_the_address(self):
        done = self.launch("--launch", "ours", "--server", "abc.vitaminmcp.invalid:1")
        self.assertEqual(0, done.returncode, done.stderr)
        asked = json.loads(self.asked.read_text())
        self.assertIn("fabric:1.21.8:0.20.1", asked)
        self.assertEqual(str(self.instance / ".minecraft"), asked[asked.index("--mc-dir") + 1])
        self.assertEqual(["--join-server", "abc.vitaminmcp.invalid", "--join-server-port", "1"], asked[-4:])
        self.assertIn("--jvm-arg=-Xmx2048M", asked)
        self.assertIn("--jvm-arg=-Dlab=1", asked)

    def test_prefers_the_dot_minecraft_folder_as_multimc_does(self):
        (self.instance / "minecraft").mkdir()
        (self.instance / ".minecraft").mkdir()
        self.assertEqual(self.instance / ".minecraft", stand_in.game_folder(self.instance))

    def test_takes_the_minecraft_folder_when_it_is_the_only_one(self):
        (self.instance / "minecraft").mkdir()
        self.assertEqual(self.instance / "minecraft", stand_in.game_folder(self.instance))

    def test_makes_the_missing_game_folder_as_multimc_does_and_says_so(self):
        self.launch("--launch", "ours")
        self.assertTrue((self.instance / ".minecraft/server-resource-packs").is_dir())
        self.assertIn("made the game folder", (self.data / stand_in.LOG).read_text())

    def test_takes_the_memory_of_the_launcher_without_the_override_of_the_instance(self):
        (self.instance / "instance.cfg").write_text("InstanceType=OneSix\nMaxMemAlloc=2048\n")
        self.launch("--launch", "ours")
        self.assertIn("--jvm-arg=-Xmx1024M", json.loads(self.asked.read_text()))

    def test_takes_the_memory_the_launcher_is_set_to(self):
        (self.instance / "instance.cfg").write_text("InstanceType=OneSix\nOverrideMemory=false\nMaxMemAlloc=2048\n")
        (self.data / stand_in.SETTINGS).write_text("InstanceDir=instances\nMaxMemAlloc=1500\n")
        self.launch("--launch", "ours")
        self.assertIn("--jvm-arg=-Xmx1500M", json.loads(self.asked.read_text()))

    def test_refuses_an_instance_below_26_without_intermediary(self):
        (self.instance / "mmc-pack.json").write_text(json.dumps({"formatVersion": 1, "components": [
            {"uid": "net.minecraft", "version": "1.21.8"},
            {"uid": "net.fabricmc.fabric-loader", "version": "0.20.1"}]}))
        done = self.launch("--launch", "ours")
        self.assertEqual(1, done.returncode, done.stderr)
        self.assertFalse(self.asked.exists())
        self.assertIn("intermediary", (self.data / stand_in.LOG).read_text())

    def test_needs_no_intermediary_from_26_on(self):
        (self.instance / "mmc-pack.json").write_text(json.dumps({"formatVersion": 1, "components": [
            {"uid": "net.minecraft", "version": "26.1.2"},
            {"uid": "net.fabricmc.fabric-loader", "version": "0.20.1"}]}))
        done = self.launch("--launch", "ours")
        self.assertEqual(0, done.returncode, done.stderr)
        self.assertTrue(self.asked.exists())

    def test_takes_the_data_folder_multimc_is_given(self):
        done = subprocess.run([sys.executable, str(Path(stand_in.__file__)), "--data", str(self.data / "elsewhere"),
                               "--dir", str(self.data), "--launch", "ours"], capture_output=True, text=True,
                              timeout=60)
        self.assertEqual(0, done.returncode, done.stderr)
        self.assertTrue(self.asked.is_file())

    def test_writes_when_the_game_was_started(self):
        self.launch("--launch", "ours")
        written = stand_in.settings(self.instance / "instance.cfg")
        self.assertGreater(int(written["lastLaunchTime"]), 0)
        self.assertEqual("Ours", written["name"])

    def test_keeps_no_access_token_and_prints_nothing(self):
        done = self.launch("--launch", "ours")
        log = (self.data / stand_in.LOG).read_text()
        self.assertNotIn("accessToken", log)
        self.assertNotIn("Arguments:", log)
        self.assertIn("Setting user: lab_player", log)
        self.assertEqual("", done.stdout)

    def test_ignores_a_name_it_does_not_know(self):
        for name in ("theirs", "../instances/ours"):
            done = self.launch("--launch", name, "--server", "a:1")
            self.assertEqual(0, done.returncode, done.stderr)
        self.assertFalse(self.asked.exists())
        self.assertIn("there is no instance", (self.data / stand_in.LOG).read_text())

    def test_records_the_process_group_it_runs_in(self):
        self.launch("--launch", "ours")
        self.assertEqual(1, len(stand_in.started(self.data)))

    def test_ends_the_groups_it_recorded_and_no_other(self):
        (self.data / stand_in.STARTED).write_text("41\n42\n7\n")
        ended = []
        stand_in.end_started(self.data, ended.append, 7)
        self.assertEqual([41, 42], ended)

    def test_ends_no_group_that_is_not_a_number_above_one(self):
        (self.data / stand_in.STARTED).write_text("0\n1\n-1\n-42\nsoon\n4.5\n\u00b2\n42\n", encoding="utf-8")
        ended = []
        stand_in.end_started(self.data, ended.append, 7)
        self.assertEqual([42], ended)

    def test_leaves_a_group_of_somebody_else_and_says_so(self):
        (self.data / stand_in.STARTED).write_text("41\n42\n")
        ended = []

        def end(group):
            if group == 41:
                raise PermissionError
            ended.append(group)

        stand_in.end_started(self.data, end, 7)
        self.assertEqual([42], ended)
        self.assertIn("41", (self.data / stand_in.LOG).read_text())

    def test_writes_the_options_it_is_given_over_those_of_the_instance(self):
        self.configure(options=["overrideWidth:1280", "onboardAccessibility:false"])
        folder = self.instance / "minecraft"
        folder.mkdir()
        (folder / "options.txt").write_text("overrideWidth:800\nsoundCategory_master:0.0\n")
        self.launch("--launch", "ours")
        self.assertEqual(["soundCategory_master:0.0", "overrideWidth:1280", "onboardAccessibility:false"],
                         (folder / "options.txt").read_text().splitlines())

    def test_gives_the_address_as_server_and_port_when_asked_for_the_old_form(self):
        self.configure(form="server")
        version = self.data / "main/versions/fabric-1.21.8-0.20.1"
        version.mkdir(parents=True)
        self.launch("--launch", "ours", "--server", "abc.vitaminmcp.invalid:1")
        asked = json.loads(self.asked.read_text())
        self.assertNotIn("--join-server", asked)
        name = asked[asked.index("start") + 1]
        written = json.loads((self.data / "main/versions" / name / f"{name}.json").read_text())
        self.assertEqual("fabric-1.21.8-0.20.1", written["inheritsFrom"])
        self.assertEqual(["--server", "abc.vitaminmcp.invalid", "--port", "1"], written["arguments"]["game"])

    def test_names_the_player_as_its_settings_say(self):
        self.configure(username="MarkerClient")
        self.launch("--launch", "ours")
        asked = json.loads(self.asked.read_text())
        self.assertEqual("MarkerClient", asked[asked.index("--username") + 1])

    def test_records_which_game_it_started_and_how_it_ended(self):
        self.launch("--launch", "ours")
        lines = (self.data / stand_in.GAMES).read_text().splitlines()
        self.assertEqual(["started", "ended"], [line.split()[0] for line in lines])
        self.assertEqual("0", lines[1].split()[2])

    def test_starts_no_game_while_it_is_held(self):
        (self.data / stand_in.HOLD).write_text("")
        held = subprocess.Popen([sys.executable, str(Path(stand_in.__file__)), "--data", str(self.data),
                                 "--launch", "ours"])
        self.addCleanup(held.kill)
        with self.assertRaises(subprocess.TimeoutExpired):
            held.wait(2)
        self.assertFalse(self.asked.exists())
        (self.data / stand_in.HOLD).unlink()
        self.assertEqual(0, held.wait(60))
        self.assertTrue(self.asked.exists())

    def test_has_a_pinned_archive_for_every_runner(self):
        pinned = json.loads((stand_in.HERE / "portablemc.json").read_text(encoding="utf-8"))
        for system, machine in (("Linux", "x86_64"), ("Windows", "AMD64"), ("Darwin", "arm64"), ("Darwin", "x86_64")):
            self.assertRegex(pinned[stand_in.portablemc_archive(system, machine)], "^[0-9a-f]{64}$")


if __name__ == "__main__":
    unittest.main()
