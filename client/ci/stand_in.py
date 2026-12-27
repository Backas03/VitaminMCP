import argparse
import hashlib
import json
import os
import platform
import re
import shlex
import shutil
import signal
import subprocess
import sys
import tarfile
import time
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
CONFIG = "stand-in.json"
LOG = "stand-in.log"
STARTED = "stand-in.started"
GAMES = "stand-in.games"
HOLD = "stand-in.hold"
NOT_IMITATED = (
    "a launcher that is already open: MultiMC hands the request to it, here every call is a process of its own",
    "two requests for one instance: MultiMC does not start a running instance again, here a second game starts",
    "how --server reaches the game: here portablemc --join-server, or --server and --port through a version of its own "
    "when the settings ask for the old form, which is not how MultiMC is known to build its command line",
    "MinMemAlloc, the Java settings and every other setting of the launcher and the instance",
)
SETTINGS = "multimc.cfg"
RELEASE = "https://github.com/mindstorm38/portablemc/releases/download/v5.0.6/"
PLAYER = "lab_player"
UUID = "0f9b7a52-3c41-4d8e-9a6b-1c2d3e4f5a6b"
SECRET = re.compile(rb"(?i)access_?token|arguments:")
LAUNCHED = re.compile(rb"\bLaunched\b")
WINDOWS = os.name == "nt"
MAC = sys.platform == "darwin"


def settings(file):
    values = {}
    for line in Path(file).read_text(encoding="utf-8").splitlines():
        name, separator, value = line.partition("=")
        if separator:
            values[name.strip()] = value.strip()
    return values


def mark_launched(instance, millis):
    file = instance / "instance.cfg"
    lines = [line for line in file.read_text(encoding="utf-8").splitlines() if not line.startswith("lastLaunchTime=")]
    written = file.with_name("instance.cfg.tmp")
    written.write_text("\n".join(lines + [f"lastLaunchTime={millis}"]) + "\n", encoding="utf-8")
    os.replace(written, file)


def game_folder(instance):
    plain, dotted = instance / "minecraft", instance / ".minecraft"
    return plain if plain.is_dir() and not dotted.is_dir() else dotted


def memory_of(data, instance):
    own = settings(instance / "instance.cfg")
    chosen = own if own.get("OverrideMemory") == "true" else settings(data / SETTINGS)
    return chosen.get("MaxMemAlloc", chosen.get("MaxMemoryAlloc", "1024"))


def started(data):
    file = data / STARTED
    words = file.read_text(encoding="utf-8").split() if file.exists() else []
    return [int(word) for word in words if word.isdecimal() and int(word) > 1]


def end_started(data, end=None, own=None):
    end = end or (lambda group: os.killpg(group, signal.SIGKILL))
    own = os.getpgrp() if own is None else own
    for group in started(data):
        if group == own:
            continue
        try:
            end(group)
        except ProcessLookupError:
            pass
        except PermissionError:
            note(data, f"left process group {group} alone, it belongs to somebody else now")


def write_options(folder, options):
    file = folder / "options.txt"
    kept = file.read_text(encoding="utf-8").splitlines() if file.exists() else []
    names = {option.partition(":")[0] for option in options}
    lines = [line for line in kept if line.partition(":")[0] not in names] + options
    file.write_text("\n".join(lines) + "\n", encoding="utf-8")


def with_old_server_arguments(main, version, host, port):
    loader = next((folder.name for folder in sorted((main / "versions").iterdir())
                   if folder.name.startswith("fabric-") and f"-{version}-" in f"{folder.name}-"), None)
    if loader is None:
        raise ValueError(f"no installed Fabric version of Minecraft {version} in {main}")
    name = f"server-arguments-{version}"
    (main / "versions" / name).mkdir(exist_ok=True)
    (main / "versions" / name / f"{name}.json").write_text(json.dumps(
        {"id": name, "inheritsFrom": loader, "arguments": {"game": ["--server", host, "--port", port]}}),
        encoding="utf-8")
    return name


def game_command(config, instance, server, memory):
    pack = json.loads((instance / "mmc-pack.json").read_text(encoding="utf-8"))
    versions = {entry["uid"]: entry["version"] for entry in pack["components"] if not entry.get("disabled")}
    minecraft = versions["net.minecraft"]
    if int(minecraft.split(".")[0]) < 26 and "net.fabricmc.intermediary" not in versions:
        raise ValueError(f"Minecraft {minecraft} with Fabric needs the net.fabricmc.intermediary component")
    version = f"fabric:{minecraft}:{versions['net.fabricmc.fabric-loader']}"
    host, _, port = (server or "").rpartition(":")
    old_form = server and config.get("form") == "server"
    if old_form:
        version = with_old_server_arguments(Path(config["main"]), minecraft, host, port)
    command = list(config["portablemc"]) + [
        "--main-dir", config["main"], "start", version,
        "--mc-dir", str(game_folder(instance)), "--jvm-policy", "mojang",
        "--username", config.get("username", PLAYER), "--uuid", UUID, f"--jvm-arg=-Xmx{memory}M"]
    command += [f"--jvm-arg={argument}" for argument in config.get("jvm", [])]
    if server and not old_form:
        command += ["--join-server", host, "--join-server-port", port]
    return command


def note(data, text):
    with open(data / LOG, "a", encoding="utf-8") as log:
        log.write(f"stand-in: {text}\n")


def launch(data, arguments):
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("--dir")
    parser.add_argument("--launch", required=True)
    parser.add_argument("--server")
    given = parser.parse_args(arguments)
    data = Path(given.dir) if given.dir else data
    with open(data / STARTED, "a", encoding="utf-8") as file:
        file.write(f"{getattr(os, 'getpgrp', os.getpid)()}\n")
    config = json.loads((data / CONFIG).read_text(encoding="utf-8"))
    instances = data / settings(data / SETTINGS).get("InstanceDir", "instances")
    instance = instances / given.launch
    if Path(given.launch).name != given.launch or not (instance / "instance.cfg").is_file():
        note(data, f"there is no instance {given.launch!r}")
        return 0
    try:
        command = game_command(config, instance, given.server, memory_of(data, instance))
    except ValueError as refused:
        note(data, str(refused))
        return 1
    folder = game_folder(instance)
    if not folder.is_dir():
        note(data, f"made the game folder {folder.name}, as MultiMC does before it starts the game")
    (folder / "server-resource-packs").mkdir(parents=True, exist_ok=True)
    if config.get("options"):
        write_options(folder, config["options"])
    while (data / HOLD).exists():
        time.sleep(0.1)
    game = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            env={**os.environ, **config.get("environment", {})})
    record(data, f"started {game.pid}")
    with open(data / LOG, "ab") as log:
        for line in game.stdout:
            if SECRET.search(line):
                continue
            if LAUNCHED.search(line):
                mark_launched(instance, int(time.time() * 1000))
            log.write(line)
            log.flush()
    code = game.wait()
    record(data, f"ended {game.pid} {code}")
    return code


def record(data, line):
    with open(data / GAMES, "a", encoding="utf-8") as file:
        file.write(line + "\n")


def download(url, file, digest):
    for wait in (30, 90, 0):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "vitaminmcp-ci"})
            with urllib.request.urlopen(request, timeout=120) as answer, open(file, "wb") as out:
                shutil.copyfileobj(answer, out)
            break
        except OSError:
            if not wait:
                raise
            time.sleep(wait)
    found = hashlib.sha256(Path(file).read_bytes()).hexdigest()
    if found != digest:
        raise SystemExit(f"{url} has digest {found}")


def portablemc_archive(system, machine):
    if system == "Windows":
        return "portablemc-5.0.6-windows-x86_64-msvc.zip"
    if system == "Darwin":
        return f"portablemc-5.0.6-macos-{'aarch64' if machine == 'arm64' else 'x86_64'}.tar.gz"
    return "portablemc-5.0.6-linux-x86_64-gnu.tar.gz"


def fetch_portablemc(work):
    name = portablemc_archive(platform.system(), platform.machine())
    archive = work / name
    download(RELEASE + name, archive, json.loads((HERE / "portablemc.json").read_text(encoding="utf-8"))[name])
    out = work / "portablemc"
    if name.endswith(".zip"):
        with zipfile.ZipFile(archive) as packed:
            packed.extractall(out)
    else:
        with tarfile.open(archive) as packed:
            packed.extractall(out, filter="data")
    binary = next(out.rglob("portablemc.exe" if WINDOWS else "portablemc"))
    binary.chmod(0o755)
    return binary


def install(binary, main, scratch, minecraft, loader):
    main.mkdir(parents=True, exist_ok=True)
    scratch.mkdir(parents=True, exist_ok=True)
    command = [str(binary), "--main-dir", str(main), "start", f"fabric:{minecraft}:{loader}",
               "--mc-dir", str(scratch), "--jvm-policy", "mojang", "--dry"]
    for wait in (60, 180, 0):
        done = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        if done.returncode == 0:
            return
        shown = [line for line in done.stdout.splitlines() if not SECRET.search(line)]
        print(b"\n".join(shown[-30:]).decode(errors="replace"), flush=True)
        if not wait:
            raise SystemExit("the game could not be installed")
        time.sleep(wait)


def graphics(work, main):
    jvm = []
    environment = {}
    if WINDOWS:
        environment["GALLIUM_DRIVER"] = "llvmpipe"
        libraries = list(Path(os.environ["MESA_DIR"]).glob("*.dll"))
        runtimes = {file.parent for file in (main / "jvm").rglob("javaw.exe")}
        if not libraries or not runtimes:
            raise SystemExit("Mesa or the Java of the game was not found")
        for runtime in runtimes:
            for library in libraries:
                shutil.copy(library, runtime)
    elif MAC:
        natives = "natives-macos-arm64" if platform.machine() == "arm64" else "natives-macos"
        jar = next((main / "libraries/org/lwjgl/lwjgl-glfw").rglob(f"lwjgl-glfw-*-{natives}.jar"))
        home = work / "home"
        cached = home / ".gradle/caches/modules-2/files-2.1/org.lwjgl/lwjgl-glfw"
        cached.mkdir(parents=True, exist_ok=True)
        shutil.copy(jar, cached / jar.name)
        out = work / "glfw"
        subprocess.run(["bash", str(HERE / "wrap-glfw.sh"), str(out)], check=True,
                       env={**os.environ, "HOME": str(home)})
        jvm.append(f"-Dorg.lwjgl.glfw.libname={out / 'libglfw.dylib'}")
    else:
        environment.update({"LIBGL_ALWAYS_SOFTWARE": "1", "GALLIUM_DRIVER": "llvmpipe"})
    return jvm, environment


def make_program(data):
    script = data / "stand_in.py"
    shutil.copy(HERE / "stand_in.py", script)
    if not WINDOWS:
        program = data / "MultiMC"
        program.write_text(f"#!/bin/sh\nexec {shlex.join([sys.executable, str(script), '--data', str(data)])} \"$@\"\n",
                           encoding="utf-8")
        program.chmod(0o755)
        return program
    program = data / "MultiMC.exe"
    (data / "stand-in.txt").write_text(f"{sys.executable}\n{script}\n--data\n{data}\n", encoding="utf-8")
    compiler = Path(os.environ["SystemRoot"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    subprocess.run([str(compiler), "/nologo", "/target:winexe", f"/out:{program}", str(HERE / "stand_in.cs")],
                   check=True)
    return program


def write_data(data, portablemc, main, jvm, environment):
    (data / "instances").mkdir(parents=True, exist_ok=True)
    (data / SETTINGS).write_text("InstanceDir=instances\n", encoding="utf-8")
    (data / CONFIG).write_text(json.dumps(
        {"portablemc": portablemc, "main": str(main), "jvm": jvm, "environment": environment}, indent=2),
        encoding="utf-8")


def prepare(arguments):
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("--work", required=True)
    parser.add_argument("--loader", required=True)
    parser.add_argument("--minecraft", required=True, action="append")
    given = parser.parse_args(arguments)
    work = Path(given.work).resolve()
    work.mkdir(parents=True, exist_ok=True)
    binary = fetch_portablemc(work)
    main = work / "main"
    for minecraft in given.minecraft:
        install(binary, main, work / "install-only", minecraft, given.loader)
    data = work / "launcher"
    data.mkdir(exist_ok=True)
    write_data(data, [str(binary)], main, *graphics(work, main))
    print(make_program(data), flush=True)
    return 0


def run(arguments):
    if arguments[:1] == ["prepare"]:
        return prepare(arguments[1:])
    if arguments[:1] == ["--data"]:
        return launch(Path(arguments[1]), arguments[2:])
    raise SystemExit("usage: stand_in.py prepare ... or --data <folder> --launch <instance> [--server <address>]")


if __name__ == "__main__":
    sys.exit(run(sys.argv[1:]))
