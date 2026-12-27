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
        (self.instance / "instance.cfg").write_text("InstanceType=OneSix\nname=Ours\nMaxMemAlloc=2048\n")
        (self.instance / "mmc-pack.json").write_text(json.dumps({"formatVersion": 1, "components": [
            {"uid": "net.minecraft", "version": "1.21.8"},
            {"uid": "net.fabricmc.intermediary", "version": "1.21.8"},
            {"uid": "net.fabricmc.fabric-loader", "version": "0.20.1"}]}))

    def launch(self, *arguments):
        return subprocess.run([sys.executable, str(Path(stand_in.__file__)), "--data", str(self.data), *arguments],
                              capture_output=True, text=True, timeout=60)

    def test_starts_the_game_of_the_instance_at_the_address(self):
        done = self.launch("--launch", "ours", "--server", "abc.vitaminmcp.invalid:1")
        self.assertEqual(0, done.returncode, done.stderr)
        asked = json.loads(self.asked.read_text())
        self.assertIn("fabric:1.21.8:0.20.1", asked)
        self.assertEqual(str(self.instance / "minecraft"), asked[asked.index("--mc-dir") + 1])
        self.assertEqual(["--join-server", "abc.vitaminmcp.invalid", "--join-server-port", "1"], asked[-4:])
        self.assertIn("--jvm-arg=-Xmx2048M", asked)
        self.assertIn("--jvm-arg=-Dlab=1", asked)

    def test_prefers_the_dot_minecraft_folder_as_multimc_does(self):
        (self.instance / ".minecraft").mkdir()
        self.assertEqual(self.instance / ".minecraft", stand_in.game_folder(self.instance))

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

    def test_has_a_pinned_archive_for_every_runner(self):
        pinned = json.loads((stand_in.HERE / "portablemc.json").read_text(encoding="utf-8"))
        for system, machine in (("Linux", "x86_64"), ("Windows", "AMD64"), ("Darwin", "arm64"), ("Darwin", "x86_64")):
            self.assertRegex(pinned[stand_in.portablemc_archive(system, machine)], "^[0-9a-f]{64}$")


if __name__ == "__main__":
    unittest.main()
