import json
import os
import signal
import socket
import subprocess
import sys
import threading
import time
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE.parent))

import stand_in

MINECRAFT = "1.21.8"
LOADER = "0.20.1"


def say(text):
    print(text, flush=True)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as file:
            file.write(f"- {text}\n")


def java(version):
    arch = "ARM64" if os.environ.get("RUNNER_ARCH") == "ARM64" else "X64"
    return Path(os.environ[f"JAVA_HOME_{version}_{arch}"]) / "bin" / ("java.exe" if stand_in.WINDOWS else "java")


class Server:

    def __init__(self, work):
        directory = work / "server"
        directory.mkdir()
        pin = json.loads((ROOT / "client/ci/paper.json").read_text(encoding="utf-8"))[MINECRAFT]
        stand_in.download(f"https://fill-data.papermc.io/v1/objects/{pin['sha256']}/{pin['file']}",
                          directory / "paper.jar", pin["sha256"])
        with socket.socket() as free:
            free.bind(("127.0.0.1", 0))
            self.port = free.getsockname()[1]
        (directory / "eula.txt").write_text("eula=true\n")
        (directory / "server.properties").write_text(
            f"server-ip=127.0.0.1\nserver-port={self.port}\nonline-mode=false\nlevel-type=flat\n"
            "spawn-protection=0\nview-distance=4\n")
        self.lines = []
        self.changed = threading.Condition()
        self.process = subprocess.Popen([str(java(21)), "-Xmx1G", "-jar", "paper.jar", "nogui"], cwd=directory,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                        text=True, errors="replace")
        threading.Thread(target=self.read, daemon=True).start()
        if not self.wait("Done (", 300):
            print("\n".join(self.lines[-40:]), flush=True)
            raise SystemExit("the server did not start")

    def read(self):
        for line in self.process.stdout:
            with self.changed:
                self.lines.append(line.rstrip())
                self.changed.notify_all()

    def wait(self, text, seconds):
        with self.changed:
            return self.changed.wait_for(lambda: any(text in line for line in self.lines), seconds)

    def stop(self):
        if self.process.poll() is None:
            self.process.stdin.write("stop\n")
            self.process.stdin.flush()
            try:
                self.process.wait(60)
            except subprocess.TimeoutExpired:
                self.process.kill()


def joins_when_asked_directly(program, data, server):
    instance = data / "instances/lab-direct"
    (instance / "minecraft").mkdir(parents=True)
    (instance / "instance.cfg").write_text("InstanceType=OneSix\nname=lab\nOverrideMemory=true\nMaxMemAlloc=2048\n")
    (instance / "mmc-pack.json").write_text(json.dumps({"formatVersion": 1, "components": [
        {"uid": "net.minecraft", "version": MINECRAFT},
        {"uid": "net.fabricmc.intermediary", "version": MINECRAFT},
        {"uid": "net.fabricmc.fabric-loader", "version": LOADER}]}))
    (instance / "minecraft/options.txt").write_text(
        "onboardAccessibility:false\nskipMultiplayerWarning:true\njoinedFirstServer:true\n")
    began = time.monotonic()
    launcher = subprocess.Popen([str(program), "--launch", "lab-direct", "--server", f"127.0.0.1:{server.port}"],
                                cwd=data, start_new_session=not stand_in.WINDOWS, stdin=subprocess.DEVNULL,
                                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        joined = server.wait(f"{stand_in.PLAYER} joined the game", 420)
        marked = "lastLaunchTime" in stand_in.settings(instance / "instance.cfg")
        say(f"direct: joined={joined} seconds={time.monotonic() - began:.0f} lastLaunchTime={marked} "
            f"launcherStillOpen={launcher.poll() is None}")
        return joined and marked
    finally:
        if stand_in.WINDOWS:
            subprocess.run(["taskkill", "/T", "/F", "/PID", str(launcher.pid)], stdout=subprocess.DEVNULL)
        else:
            try:
                os.killpg(launcher.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        launcher.wait(60)


def product_trial(program, work, jar, port):
    if stand_in.WINDOWS:
        say("product launcher: not run on Windows, the runner has high integrity and the launcher refuses to start "
            "anything with these rights")
        return True
    return starts_through_the_launcher_of_the_product(program, work, jar, port)


def starts_through_the_launcher_of_the_product(program, work, jar, port):
    mod = work / "empty-mod.jar"
    with zipfile.ZipFile(mod, "w") as packed:
        packed.writestr("fabric.mod.json", json.dumps(
            {"schemaVersion": 1, "id": "vitaminmcp-lab-empty", "version": "1.0.0", "environment": "client"}))
    try:
        done = subprocess.run([str(java(21)), "-cp", str(jar), str(HERE / "Begin.java"), str(program), str(mod),
                               str(port)], capture_output=True, text=True, timeout=600)
        say(f"product launcher: exit={done.returncode} {done.stdout.strip()} {done.stderr.strip()[-2000:]}")
        return done.returncode == 0
    finally:
        stand_in.end_started(program.parent)


def main():
    work = Path(sys.argv[1]).resolve()
    jar = Path(sys.argv[2]).resolve()
    work.mkdir(parents=True)
    stand_in.run(["prepare", "--work", str(work), "--loader", LOADER, "--minecraft", MINECRAFT])
    data = work / "launcher"
    program = data / ("MultiMC.exe" if stand_in.WINDOWS else "MultiMC")
    server = Server(work)
    passed = False
    for part in stand_in.NOT_IMITATED:
        say(f"not imitated: {part}")
    try:
        passed = joins_when_asked_directly(program, data, server)
        (data / stand_in.STARTED).unlink(missing_ok=True)
        passed = product_trial(program, work, jar, server.port) and passed
        return 0 if passed else 1
    finally:
        server.stop()
        log = data / stand_in.LOG
        if not passed and log.exists():
            print("\n".join(log.read_text(encoding="utf-8", errors="replace").splitlines()[-80:]), flush=True)


if __name__ == "__main__":
    sys.exit(main())
