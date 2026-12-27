import base64
import hashlib
import http.client
import io
import json
import os
import platform
import re
import shutil
import socket
import struct
import subprocess
import sys
import tarfile
import threading
import time
import uuid
import zipfile
import zlib
from pathlib import Path

import published_record as named
from published_record import ASSETS, BOT, MCP_PORT, MINECRAFT, MOD, NATIVE_BOT, QUOTED, RUNNERS, VERSION

LOADER_AT_LEAST = (0, 20, 1)
REPOSITORY = "Backas03/VitaminMCP"
TEST_PLUGIN = "moe/vitamin/minecraft/mcp/testplugin"
AGENT = "vitaminmcp-ci"
HOST, PORT = "127.0.0.1", 25565
PLAYER = "Stranger"
PLUGIN_VERSION = os.environ.get("OLD_PLUGIN") or VERSION
MOD_VERSION = os.environ.get("OLD_MOD") or VERSION
OPTIONS = {"onboardAccessibility": "false", "skipMultiplayerWarning": "true", "joinedFirstServer": "true",
           "tutorialStep": "none", "fullscreen": "false", "overrideWidth": "1280", "overrideHeight": "720",
           "guiScale": "2", "fov": "0.0", "renderDistance": "4", "mipmapLevels": "0", "enableVsync": "false",
           "soundCategory_master": "0.0"}
SYSTEM = {"linux": "linux", "win32": "windows", "darwin": "osx"}.get(sys.platform)
QUOTED = ["Fabric API is not needed", "Install Fabric Loader 0.20.1 or later", "beside `mcp-server.jar`",
          "the one `bot-runner-*` for your system",
          "set `read-only: false` in\n`plugins/VitaminMCP/config.yml` and restart the server",
          "`control=true` in the mod's `config/vitaminmcp-client.properties`"]
OPTIONS = {"onboardAccessibility": "false", "skipMultiplayerWarning": "true", "joinedFirstServer": "true",
           "tutorialStep": "none", "fullscreen": "false", "overrideWidth": "1280", "overrideHeight": "720",
           "guiScale": "2", "fov": "0.0", "renderDistance": "4", "mipmapLevels": "0", "enableVsync": "false",
           "soundCategory_master": "0.0"}

if os.environ.get("GITHUB_ACTIONS") != "true":
    raise SystemExit("this installs into the home folder and opens a game window, so it only runs in GitHub Actions")

HERE = Path(__file__).resolve().parent
WORKSPACE = Path(os.environ["GITHUB_WORKSPACE"]).resolve()
WORK = Path(os.environ["RUNNER_TEMP"]).resolve() / "published"
OUT = WORKSPACE / "published-out"
RELEASE_FILE = WORK / "release.json"
DOWNLOADS = WORK / "release"
SERVER = WORK / "server"
CACHE = WORK / "npm-cache"
STATE = Path.home() / ".vitaminmcp"
LAUNCHER = WORK / "multimc"
GAME = {"win32": Path(os.environ.get("APPDATA", "")) / ".minecraft",
        "darwin": Path.home() / "Library/Application Support/minecraft"}.get(sys.platform, Path.home() / ".minecraft")
JAVA = str(Path(os.environ.get("JAVA_HOME", "")) / "bin" / ("java.exe" if sys.platform == "win32" else "java"))

results, notes, secrets, programs = {}, [], set(), []
release = json.loads(RELEASE_FILE.read_text()) if RELEASE_FILE.is_file() else {}


class Stopped(Exception):
    pass


def redacted(text):
    for secret in secrets:
        text = text.replace(secret, "<token>")
    return re.sub(r"(config\.yml: )\S+", r"\1<token>", text)


def record(name, good, answer):
    answer = redacted(str(answer))
    results[name] = {"passed": bool(good), "answer": answer[:4000]}
    print(f"{'passed' if good else 'FAILED'}: {name}: {answer[:700]}", flush=True)


def note(text):
    text = redacted(text)
    notes.append(text)
    print(f"note: {text}", flush=True)


def digest(file, algorithm="sha256"):
    with Path(file).open("rb") as stream:
        return hashlib.file_digest(stream, algorithm).hexdigest()


def is_released(file, name):
    return Path(file).is_file() and digest(file) == release[name]["sha256"]


def fetch(files):
    missing = files
    for _ in range(4):
        config = []
        for file, (url, _, _) in missing.items():
            file.parent.mkdir(parents=True, exist_ok=True)
            config += [f'url = "{url}"', f'output = "{file.as_posix()}"']
        subprocess.run(["curl", "-fsSL", "-A", AGENT, "--parallel", "--parallel-max", "24", "--connect-timeout", "20",
                        "--speed-limit", "10000", "--speed-time", "30", "--retry", "5", "--retry-all-errors",
                        "--remove-on-error", "--config", "-"], input="\n".join(config).encode())
        missing = {file: wanted for file, wanted in missing.items()
                   if not file.is_file() or digest(file, wanted[1]) != wanted[2]}
        if not missing:
            return
    raise Stopped(f"{len(missing)} files did not come with their checksum, one is {next(iter(missing.values()))}")


def authorization(url):
    if url.startswith("https://api.github.com/") and os.environ.get("GITHUB_TOKEN"):
        return [f'header = "Authorization: Bearer {os.environ["GITHUB_TOKEN"]}"']
    return []


def text_of(url):
    config = [f'url = "{url}"', *authorization(url)]
    answer = subprocess.run(["curl", "-fsSL", "-A", AGENT, "--connect-timeout", "20", "--max-time", "120",
                             "--retry", "5", "--retry-all-errors", "--config", "-"], input="\n".join(config).encode(),
                            stdout=subprocess.PIPE)
    if answer.returncode:
        raise Stopped(f"{url} did not answer")
    return answer.stdout.decode("utf-8")


def json_of(url):
    return json.loads(text_of(url))


def read_release():
    tag = json_of(f"https://api.github.com/repos/{REPOSITORY}/releases/tags/{VERSION}")
    for asset in tag["assets"]:
        kind, checksum = asset["digest"].split(":")
        if kind != "sha256":
            raise Stopped(f"{asset['name']} has a {kind} and no sha256")
        release[asset["name"]] = {"sha256": checksum, "url": asset["browser_download_url"]}
    for old, name in ((PLUGIN_VERSION, "VitaminMCP.jar"), (MOD_VERSION, MOD)):
        if old != VERSION:
            assets = json_of(f"https://api.github.com/repos/{REPOSITORY}/releases/tags/{old}")["assets"]
            asset = next(asset for asset in assets if asset["name"] == name)
            release[name] = {"sha256": asset["digest"].split(":")[1], "url": asset["browser_download_url"]}
    WORK.mkdir(parents=True, exist_ok=True)
    RELEASE_FILE.write_text(json.dumps(release))
    return tag


def released(*names):
    fetch({DOWNLOADS / name: (release[name]["url"], "sha256", release[name]["sha256"]) for name in names})
    for name in names:
        record(f"{name} has the checksum of the release", is_released(DOWNLOADS / name, name), release[name]["sha256"])


def test_plugin_in(archive, where):
    found = []
    for entry in archive.namelist():
        if TEST_PLUGIN in entry or TEST_PLUGIN.replace("/", ".") in entry:
            found.append(f"{where}!{entry}")
        if entry.endswith((".jar", ".zip")):
            with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as inner:
                found += test_plugin_in(inner, f"{where}!{entry}")
    return found


def test_plugin_in_jar(file):
    with zipfile.ZipFile(file) as archive:
        return test_plugin_in(archive, Path(file).name)


def package():
    entry = json_of(f"https://registry.npmjs.org/vitaminmcp/{VERSION}")
    kind, checksum = entry["dist"]["integrity"].split("-", 1)
    file = WORK / "vitaminmcp.tgz"
    fetch({file: (entry["dist"]["tarball"], kind, base64.b64decode(checksum).hex())})
    with tarfile.open(file) as archive:
        return {member.name.removeprefix("package/"): archive.extractfile(member).read()
                for member in archive.getmembers() if member.isfile()}


def guards():
    changed = WORK / "changed" / "VitaminMCP.jar"
    changed.parent.mkdir(parents=True)
    shutil.copyfile(DOWNLOADS / "VitaminMCP.jar", changed)
    inner = io.BytesIO()
    with zipfile.ZipFile(inner, "w") as archive:
        archive.writestr(f"{TEST_PLUGIN}/TestPlugin.class", b"")
    with zipfile.ZipFile(changed, "a") as archive:
        archive.writestr("META-INF/jars/inner.jar", inner.getvalue())
    record("a jar that is not the one of the release is refused", not is_released(changed, "VitaminMCP.jar"),
           digest(changed))
    found = test_plugin_in_jar(changed)
    record("a test plugin inside a jar in a jar is found", len(found) == 1, found)


def files():
    tag = read_release()
    record("the release is public and complete", not tag["draft"] and not tag["prerelease"] and set(release) == ASSETS,
           sorted(set(release) ^ ASSETS) or f"{len(release)} files")
    latest = json_of(f"https://api.github.com/repos/{REPOSITORY}/releases/latest")["tag_name"]
    record("the links to the latest release lead to it", latest == VERSION, latest)
    released(*sorted(release))
    guards()
    for name in sorted(name for name in release if name.endswith(".jar")):
        found = test_plugin_in_jar(DOWNLOADS / name)
        record(f"{name} holds nothing of the test plugin", not found, found or "nothing")
    with tarfile.open(DOWNLOADS / "bot-runner-viewer-win-x64.tgz") as archive:
        found = [name for name in archive.getnames() if TEST_PLUGIN in name]
        record("the viewer holds nothing of the test plugin", not found, found or "nothing")

    versions = json_of("https://api.modrinth.com/v2/project/vitaminmcp/version")
    listed = [file for entry in versions if entry["version_number"] == VERSION for file in entry["files"]]
    record("Modrinth has one file for it", [file["filename"] for file in listed] == ["VitaminMCP.jar"], listed)
    copy = WORK / "modrinth" / "VitaminMCP.jar"
    fetch({copy: (listed[0]["url"], "sha512", listed[0]["hashes"]["sha512"])})
    sums = {kind: (digest(copy, kind), digest(DOWNLOADS / "VitaminMCP.jar", kind)) for kind in ("sha256", "sha512")}
    record("the plugin of Modrinth is the plugin of GitHub", all(one == other for one, other in sums.values()), sums)

    contents = package()
    stamped = json.loads(contents["checksums.json"])
    pinned = {**stamped["jars"], **stamped["assets"]}
    record("npm pins the files of the release", stamped["version"] == VERSION and "mcp-server.jar" in pinned
           and all(release[name]["sha256"] == checksum for name, checksum in pinned.items()), pinned)
    record("npm carries the bot runner and nothing of the test plugin", "runner/runner.mjs" in contents and not any(
        TEST_PLUGIN in name or TEST_PLUGIN.encode() in data for name, data in contents.items()), sorted(contents))
    tags = json_of("https://registry.npmjs.org/-/package/vitaminmcp/dist-tags")
    record("npx -y vitaminmcp without a version runs it too", tags["latest"] == VERSION, tags)
    found = json_of("https://registry.modelcontextprotocol.io/v0/servers?search=vitaminmcp&version=latest")["servers"]
    listed = [(entry["server"]["name"], package["identifier"], package["version"])
              for entry in found for package in entry["server"]["packages"]]
    record("the MCP registry names that package", listed == [(f"io.github.{REPOSITORY.split('/')[0]}/vitaminmcp",
                                                              "vitaminmcp", VERSION)], listed)

    guide = text_of(f"https://raw.githubusercontent.com/{REPOSITORY}/{VERSION}/INSTALL.md")
    gone = [sentence for sentence in QUOTED if sentence not in guide]
    record("INSTALL.md at the tag says what this check follows", not gone, gone or f"{len(QUOTED)} sentences")


def allowed(rules, features=()):
    verdict = not rules
    for rule in rules:
        system = rule.get("os", {})
        if (system.get("name", SYSTEM) == SYSTEM and "arch" not in system
                and all((name in features) == wanted for name, wanted in rule.get("features", {}).items())):
            verdict = rule["action"] == "allow"
    return verdict


def profiles():
    fabric = next((GAME / "versions").glob(f"fabric-loader-*-{MINECRAFT}/*.json"))
    return json.loads(fabric.read_text()), json.loads((GAME / "versions" / MINECRAFT / f"{MINECRAFT}.json").read_text())


def libraries(fabric, vanilla):
    chosen = {}
    for library in fabric["libraries"] + vanilla["libraries"]:
        group, artifact, version, *classifier = library["name"].split(":")
        key = (group, artifact, *classifier)
        if key in chosen or not allowed(library.get("rules", [])):
            continue
        known = library.get("downloads", {}).get("artifact")
        path = known["path"] if known else "/".join(
            [*group.split("."), artifact, version, "-".join([artifact, version, *classifier]) + ".jar"])
        chosen[key] = (GAME / "libraries" / path, known)
    return chosen.values()


def install_game():
    if GAME.exists():
        raise Stopped(f"{GAME} is there already, so this is not a new client")
    GAME.mkdir(parents=True)
    installer = next(entry for entry in json_of("https://meta.fabricmc.net/v2/versions/installer") if entry["stable"])
    jar = WORK / "fabric-installer.jar"
    fetch({jar: (installer["url"], "sha256", text_of(installer["url"] + ".sha256").strip())})
    subprocess.run([JAVA, "-Djava.awt.headless=true", "-jar", str(jar), "client", "-dir", str(GAME), "-mcversion",
                    MINECRAFT, "-noprofile"], check=True, cwd=WORK, env=environment())

    manifest = json_of("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    entry = next(version for version in manifest["versions"] if version["id"] == MINECRAFT)
    folder = GAME / "versions" / MINECRAFT
    fetch({folder / f"{MINECRAFT}.json": (entry["url"], "sha1", entry["sha1"])})
    fabric, vanilla = profiles()
    index, logging = vanilla["assetIndex"], vanilla["logging"]["client"]["file"]
    game = vanilla["downloads"]["client"]
    index_file = GAME / "assets/indexes" / f"{index['id']}.json"
    fetch({folder / f"{MINECRAFT}.jar": (game["url"], "sha1", game["sha1"]),
           index_file: (index["url"], "sha1", index["sha1"]),
           GAME / "assets/log_configs" / logging["id"]: (logging["url"], "sha1", logging["sha1"]),
           **{file: (known["url"], "sha1", known["sha1"]) for file, known in libraries(fabric, vanilla) if known}})
    absent = [str(file) for file, _ in libraries(fabric, vanilla) if not file.is_file()]
    if absent:
        raise Stopped(f"the Fabric installer did not leave {absent}")
    objects = {entry["hash"] for entry in json.loads(index_file.read_text())["objects"].values()}
    fetch({GAME / "assets/objects" / name[:2] / name: (f"https://resources.download.minecraft.net/{name[:2]}/{name}",
                                                       "sha1", name) for name in objects})
    loader = fabric["id"].split("-")[2]
    record("the Fabric installer gave a loader that INSTALL.md accepts",
           tuple(int(part) for part in loader.split(".")) >= LOADER_AT_LEAST, fabric["id"])

    (GAME / "mods").mkdir()
    shutil.copyfile(DOWNLOADS / MOD, GAME / "mods" / MOD)
    if os.environ.get("FABRIC_API") == "true":
        found = json_of("https://api.modrinth.com/v2/project/fabric-api/version?game_versions=%5B%22" + MINECRAFT
                        + "%22%5D&loaders=%5B%22fabric%22%5D")
        file = next(file for entry in found if entry["version_type"] == "release" for file in entry["files"]
                    if file["primary"])
        fetch({GAME / "mods" / file["filename"]: (file["url"], "sha512", file["hashes"]["sha512"])})
    (GAME / "options.txt").write_text("".join(f"{key}:{value}\n" for key, value in OPTIONS.items()))


def install():
    record("nothing of VitaminMCP is on this machine", not STATE.exists() and not CACHE.exists(), STATE)
    jars = [str(file) for file in WORKSPACE.rglob("*.jar")]
    record("the checkout holds no jar", not jars, jars or "none")
    read_release()
    playing = os.environ["GAME"] == "true"
    released("VitaminMCP.jar", "mcp-server.jar", RUNNERS[sys.platform, platform.machine().lower()],
             *([MOD] if playing else []))
    lay_out_server()
    if playing:
        install_game()


def lay_out_server():
    paper = json.loads((HERE / "paper.json").read_text())[MINECRAFT]
    fetch({SERVER / "paper.jar": (f"https://fill-data.papermc.io/v1/objects/{paper['sha256']}/{paper['file']}",
                                  "sha256", paper["sha256"])})
    (SERVER / "plugins").mkdir()
    shutil.copyfile(DOWNLOADS / "VitaminMCP.jar", SERVER / "plugins" / "VitaminMCP.jar")
    (SERVER / "eula.txt").write_text("eula=true\n")
    (SERVER / "server.properties").write_text("\n".join([
        f"server-ip={HOST}", f"server-port={PORT}", "online-mode=false", "gamemode=creative", "difficulty=peaceful",
        "level-type=minecraft\\:flat", "generate-structures=false", "spawn-protection=0", "view-distance=6", ""]))


def environment():
    kept = {key: value for key, value in os.environ.items()
            if not key.startswith("VITAMINMCP_") and key != "GITHUB_TOKEN"}
    return {**kept, "npm_config_cache": str(CACHE)}


class Program:

    def __init__(self, name, command, folder, extra=None):
        self.name = name
        self.lines, self.errors = [], []
        self.news = threading.Condition()
        self.ended = False
        self.process = subprocess.Popen(command, cwd=folder, env={**environment(), **(extra or {})}, stdin=subprocess.PIPE,
                                        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding="utf-8",
                                        errors="replace", bufsize=1)
        programs.append(self)
        threading.Thread(target=self.follow, args=(self.process.stdout, self.lines), daemon=True).start()
        threading.Thread(target=self.follow, args=(self.process.stderr, self.errors), daemon=True).start()

    def follow(self, stream, lines):
        for line in stream:
            with self.news:
                lines.append(line.rstrip("\r\n"))
                self.news.notify_all()
        if lines is self.lines:
            with self.news:
                self.ended = True
                self.news.notify_all()

    def write(self, line):
        self.process.stdin.write(line + "\n")
        self.process.stdin.flush()

    def until(self, wanted, seconds, what, since=0, beside=()):
        end = time.monotonic() + seconds
        with self.news:
            while True:
                while since < len(self.lines):
                    since += 1
                    if wanted(self.lines[since - 1]):
                        return self.lines[since - 1]
                gone = [program.name for program in (self, *beside) if program.ended]
                if gone:
                    raise Stopped(f"{gone[0]} ended before {what}")
                if time.monotonic() > end:
                    raise Stopped(f"{what} did not come within {seconds} s")
                self.news.wait(1)

    def closed(self, seconds):
        try:
            self.process.wait(seconds)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()

    def close(self):
        if self.process.poll() is None:
            self.process.terminate()
            self.closed(30)


def poll(what, seconds, attempt):
    end = time.monotonic() + seconds
    while True:
        answer = attempt()
        if answer:
            return answer
        if time.monotonic() > end:
            raise Stopped(f"{what} did not come within {seconds} s")
        threading.Event().wait(1)


def properties(file):
    lines = [line for line in file.read_text(encoding="utf-8").splitlines() if "=" in line and line[0] not in "#!"]
    return {key: value.replace("\\", "") for key, value in (line.split("=", 1) for line in lines)}


def learn_secrets():
    config = SERVER / "plugins/VitaminMCP/config.yml"
    if config.is_file():
        secrets.update(found for found in re.findall(r'(?m)^auth-token: *["\']?([^"\'\s]+)', config.read_text("utf-8")))
    for file in [*STATE.glob("agents/*.properties"), *STATE.glob("clients/*.properties")]:
        secrets.update(value for key, value in properties(file).items() if key == "token" and value)


class Server(Program):

    def __init__(self, name):
        super().__init__(name, [JAVA, "-Xmx2G", "-jar", str(SERVER / "paper.jar"), "nogui"], SERVER)
        self.until(lambda line: "Done (" in line, 600, "the start of the server")
        self.config = SERVER / "plugins/VitaminMCP/config.yml"
        learn_secrets()
        jars = sorted(file.name for file in (SERVER / "plugins").glob("*.jar"))
        record(f"{name}: plugins/ has the plugin of the release and no other", jars == ["VitaminMCP.jar"]
               and is_released(SERVER / "plugins/VitaminMCP.jar", "VitaminMCP.jar"), jars)
        kept = properties(STATE / "agents" / f"{MCP_PORT}.properties")
        record(f"{name}: the agent is the plugin that was installed", kept.get("version") == PLUGIN_VERSION,
               kept.get("version"))

    def said(self, sentence):
        return any(re.search(sentence, line) for line in self.lines)

    def does(self, command, answer, seconds=60):
        since = len(self.lines)
        self.write(command)
        return self.until(lambda line: re.search(answer, line), seconds, f"the server's answer to {command}", since)

    def stop(self):
        self.write("stop")
        self.closed(120)


def start_game(server, name):
    fabric, vanilla = profiles()
    natives = WORK / "natives"
    natives.mkdir(exist_ok=True)
    logging = vanilla["logging"]["client"]
    jars = [str(file) for file, _ in libraries(fabric, vanilla)]
    values = {
        "auth_player_name": PLAYER, "auth_access_token": "0", "clientid": "0", "auth_xuid": "0", "user_type": "legacy",
        "auth_uuid": str(uuid.UUID(bytes=hashlib.md5(f"OfflinePlayer:{PLAYER}".encode()).digest(), version=3)),
        "version_name": fabric["id"], "version_type": "release", "game_directory": str(GAME),
        "assets_root": str(GAME / "assets"), "assets_index_name": vanilla["assetIndex"]["id"],
        "natives_directory": str(natives), "launcher_name": AGENT, "launcher_version": "1",
        "classpath": os.pathsep.join([*jars, str(GAME / "versions" / MINECRAFT / f"{MINECRAFT}.jar")]),
        "quickPlayMultiplayer": f"{HOST}:{PORT}", "path": str(GAME / "assets/log_configs" / logging["file"]["id"])}

    def filled(arguments):
        for argument in arguments:
            if isinstance(argument, dict):
                if allowed(argument["rules"], ["is_quick_play_multiplayer"]):
                    value = argument["value"]
                    yield from filled(value if isinstance(value, list) else [value])
            else:
                yield re.sub(r"\$\{(\w+)}", lambda found: values[found.group(1)], argument)

    command = [os.environ.get("GAME_JAVA") or JAVA, "-Xmx2G", *os.environ.get("GAME_JVM_ARGS", "").splitlines(),
               *filled(vanilla["arguments"]["jvm"] + fabric["arguments"]["jvm"] + [logging["argument"]]),
               fabric["mainClass"], *filled(vanilla["arguments"]["game"] + fabric["arguments"]["game"])]
    since = len(server.lines)
    game = Program(name, command, GAME)
    server.until(lambda line: f"{PLAYER} joined the game" in line, 900, f"{PLAYER} on the server", since, [game])
    return game


def close_game(game):
    if sys.platform == "win32":
        subprocess.run(["taskkill", "/PID", str(game.process.pid)])
    else:
        game.process.terminate()
    game.closed(60)


def mod_answers(handshake, route, method="GET"):
    connection = http.client.HTTPConnection("127.0.0.1", int(handshake["port"]), timeout=20)
    try:
        connection.request(method, route, headers={"Authorization": f"Bearer {handshake['token']}"})
        answer = connection.getresponse()
        return answer.status, json.loads(answer.read())
    finally:
        connection.close()


def mod_in_play():
    learn_secrets()
    for file in STATE.glob("clients/*.properties"):
        handshake = properties(file)
        try:
            status, hello = mod_answers(handshake, "/v1/hello")
        except (OSError, http.client.HTTPException):
            continue
        if status == 200 and hello["phase"] == "play":
            return handshake, hello
    return None


class Mcp(Program):

    def __init__(self, name, command, folder, extra=None):
        super().__init__(name, command, folder, extra)
        self.number = 0
        failed, said = self.ask("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                               "clientInfo": {"name": "stranger", "version": "1"}}, 600)
        record(f"{name}: the MCP server is {VERSION}",
               not failed and said.get("serverInfo", {}).get("version") == VERSION, said)
        self.send({"method": "notifications/initialized"})

    def send(self, message):
        self.write(json.dumps({"jsonrpc": "2.0", **message}))

    def ask(self, method, params, seconds=300):
        self.number += 1
        number, answer, since = self.number, {}, len(self.lines)
        self.send({"id": number, "method": method, "params": params})

        def mine(line):
            if not line.startswith("{"):
                return False
            answer.clear()
            answer.update(json.loads(line))
            return answer.get("id") == number and "method" not in answer

        self.until(mine, seconds, f"the answer to {method}", since)
        return "error" in answer, answer.get("error") or answer["result"]

    def call(self, tool, arguments):
        failed, answer = self.ask("tools/call", {"name": tool, "arguments": arguments})
        if failed:
            return True, json.dumps(answer), []
        text = "\n".join(block["text"] for block in answer["content"] if block["type"] == "text")
        return bool(answer.get("isError")), text, [block for block in answer["content"] if block["type"] == "image"]

    def works(self, name, tool, arguments, *wanted):
        failed, text, _ = self.call(tool, arguments)
        record(name, not failed and all(word in text for word in wanted), text)
        return {} if failed else json.loads(text)

    def stop(self):
        self.process.stdin.close()
        self.closed(60)


def command_lines():
    if sys.platform == "win32":
        command = ["powershell", "-NoProfile", "-NonInteractive", "-Command",
                   "Get-CimInstance Win32_Process | ForEach-Object { [Console]::Out.WriteLine($_.CommandLine) }"]
    else:
        command = ["ps", "-axww", "-o", "args="]
    return subprocess.run(command, stdout=subprocess.PIPE, text=True, errors="replace", check=True).stdout.splitlines()


def runs_only(step, jar, runner, runner_is_released):
    end = time.monotonic() + 30
    while True:
        lines = command_lines()
        jars, runners = ({Path(found) for line in lines for found in re.findall(wanted, line)} for wanted in (
            r'[^\s"]*mcp-server[^\s"]*\.jar', r'[^\s"]*(?:runner\.mjs|bot-runner-[^\s"]*)'))
        if (jars, runners) == ({jar}, {runner}) or time.monotonic() > end:
            break
        threading.Event().wait(1)
    record(f"{step}: the only MCP server that runs is the one of the release",
           jars == {jar} and is_released(jar, "mcp-server.jar"), sorted(map(str, jars)))
    record(f"{step}: the only bot runner that runs is the published one", runners == {runner} and runner_is_released,
           sorted(map(str, runners)))


def picture(data):
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise Stopped("the screenshot is not a PNG")
    at, packed = 8, b""
    while at < len(data):
        size, kind = struct.unpack(">I4s", data[at:at + 8])
        chunk = data[at + 8:at + 8 + size]
        if kind == b"IHDR":
            width, height, depth, colour, _, _, interlaced = struct.unpack(">IIBBBBB", chunk)
        elif kind == b"IDAT":
            packed += chunk
        at += size + 12
    if depth != 8 or colour not in (2, 6) or interlaced:
        raise Stopped(f"the screenshot has depth {depth}, colour type {colour} and interlace {interlaced}")
    step = 3 if colour == 2 else 4
    raw, length = zlib.decompress(packed), width * step
    rows, above = [], bytearray(length)
    for number in range(height):
        start = number * (length + 1)
        way, row = raw[start], bytearray(raw[start + 1:start + 1 + length])
        for index in range(length if way else 0):
            left = row[index - step] if index >= step else 0
            up, corner = above[index], above[index - step] if index >= step else 0
            if way == 1:
                guess = left
            elif way == 2:
                guess = up
            elif way == 3:
                guess = (left + up) // 2
            else:
                near = left + up - corner
                guess = min((left, up, corner), key=lambda value: abs(near - value))
            row[index] = (row[index] + guess) & 255
        rows.append(row)
        above = row
    return width, height, step, rows


def colour_at(image, across, down):
    width, height, step, rows = image
    x, y = int(width * across), int(height * down)
    spots = [rows[line][column * step:column * step + 3]
             for line in range(y - 8, y + 9) for column in range(x - 8, x + 9)]
    return tuple(sum(spot[channel] for spot in spots) // len(spots) for channel in range(3))


def shows_the_scene(image):
    blue, red = colour_at(image, 0.3, 0.4), colour_at(image, 0.7, 0.4)
    sky, grass = colour_at(image, 0.3, 0.08), colour_at(image, 0.25, 0.76)
    good = (blue[2] > 2 * max(blue[:2]) and red[0] > 2 * max(red[1:]) and sky[2] > 120 and sky[2] >= sky[0]
            and grass[1] > 1.1 * grass[0] and grass[1] > 1.3 * grass[2])
    return good, {"blue wall": blue, "red wall": red, "sky": sky, "grass": grass}


def look(mcp):
    asked, end = 0, time.monotonic() + 180
    while True:
        asked += 1
        failed, text, images = mcp.call("client_inspect", {})
        facts = {} if failed else json.loads(text)
        again = "no_client" in text if failed else not facts["settled"]
        if not again or time.monotonic() > end:
            return failed, f"asked {asked} times: {text}", facts, images
        threading.Event().wait(1)


def screenshot(mcp, name):
    failed, text, facts, images = look(mcp)
    record(f"{name}: client_inspect answers with a settled picture", not failed and facts["settled"] and images, text)
    if failed:
        raise Stopped(f"{name} did not come")
    data = Path(facts["file"]).read_bytes()
    (OUT / f"{name}.png").write_bytes(data)
    image = picture(data)
    width, height, step, rows = image
    record(f"{name}: it has the size it says", (width, height) == (facts["width"], facts["height"]) and width >= 640
           and height >= 360 and facts["phase"] == "play" and not facts["screen"], f"{width}x{height} {facts['phase']}")
    colours = {bytes(row[at:at + 3]) for row in rows for at in range(0, len(row), step)}
    record(f"{name}: it has many colours", len(colours) >= 32, f"{len(colours)} colours")
    good, seen = shows_the_scene(image)
    record(f"{name}: it shows the wall, the sky and the grass that the server has", good, seen)


def build_the_scene(server):
    for command, answer in {"gamerule doDaylightCycle false": "doDaylightCycle", "time set 6000": "Set the time",
                            "weather clear": "weather",
                            f"tp {PLAYER} 0.0 -60 5.0 0 0": f"Teleported {PLAYER}"}.items():
        server.does(command, answer)
    for command in ("fill -9 -60 10 -1 -58 10 red_concrete", "fill 0 -60 10 9 -58 10 blue_concrete"):
        poll(f"the wall of {command}", 60, lambda: "Successfully" in server.does(
            command, "Successfully filled|not loaded|No blocks were filled|Incorrect|Unknown"))


def connect(mcp, step, read_only):
    failed, text, _ = mcp.call("session_start", {})
    learn_secrets()
    answer = {} if failed else json.loads(text)
    record(f"{step}: session_start needs no arguments", not failed and answer["bots"]["available"], text)
    if failed:
        raise Stopped("session_start was refused")
    record(f"{step}: the bot runner is {VERSION} without a warning", answer["bots"].get("runnerVersion") == VERSION
           and "runnerWarning" not in answer["bots"], answer["bots"])
    mcp.works(f"{step}: server_info names the plugin", "server_info", {},
              f'"name":"VitaminMCP","version":"{PLUGIN_VERSION}"', f'"readOnly":{str(read_only).lower()}')
    return answer


def connect_with_game(mcp, step, read_only):
    handshake, hello = poll("the game in play", 300, mod_in_play)
    answer = connect(mcp, step, read_only)
    clients = answer.get("clients", [])
    warned = len(clients) == 1 and (clients[0].get("modWarning") is None if MOD_VERSION == VERSION
                                    else MOD_VERSION in clients[0].get("modWarning", ""))
    record(f"{step}: the game is listed with the modWarning that its mod calls for", warned
           and clients[0].get("player") == PLAYER and clients[0].get("phase") == "play", clients)
    record(f"{step}: the mod is the one that was installed",
           hello["modVersion"] == handshake["mod-version"] == MOD_VERSION, hello)
    mods = sorted(file.name for file in (GAME / "mods").glob("*.jar") if not file.name.startswith("fabric-api-"))
    record(f"{step}: mods/ has the mod of the release and nothing else of ours", mods == [MOD]
           and is_released(GAME / "mods" / MOD, MOD), sorted(file.name for file in (GAME / "mods").iterdir()))
    return handshake


def first_screenshot(server, mcp):
    log = (GAME / "logs/latest.log").read_text(encoding="utf-8", errors="replace")
    build_the_scene(server)
    handshake = connect_with_game(mcp, "by default", True)
    screenshot(mcp, "first-screenshot")
    record("by default: the game's log has the line of INSTALL.md",
           f"Control server listening on 127.0.0.1:{handshake['port']}" in log,
           [line for line in log.splitlines() if "vitaminmcp" in line.lower()][:10])
    runner = next(iter(CACHE.glob("_npx/*/node_modules/vitaminmcp/runner/runner.mjs")), Path("none"))
    installed = {name: (runner.parents[1] / name).read_bytes() == data for name, data in package().items()}
    record("by default: the package that npx installed is the one of npm", all(installed.values()), installed)
    runs_only("by default", STATE / "jars" / VERSION / "mcp-server.jar", runner, installed.get("runner/runner.mjs"))
    failed, text, _ = mcp.call("client_act", {"steps": [{"action": "jump"}]})
    record("by default: control is refused", failed and re.search("read_only|control_disabled", text), text)

    status, hello = mod_answers(handshake, "/v1/hello")
    record("the mod answers its own route", status == 200, hello)
    for method, route in (("GET", "/harness/state"), ("POST", "/harness/input"), ("POST", "/harness/quit")):
        status, answer = mod_answers(handshake, route, method)
        record(f"{method} {route} answers 404", status == 404, f"{status} {answer}")


def switch_on(file, before, after):
    text = file.read_text(encoding="utf-8")
    found = len(re.findall(f"(?m)^{re.escape(before)}", text))
    record(f"{file.name} has {before} by default", found == 1, f"{found} times")
    file.write_text(re.sub(f"(?m)^{re.escape(before)}", after, text), encoding="utf-8")


def allow_control(file):
    text = file.read_text(encoding="utf-8")
    record(f"{file.name} does not allow control by default", named.control_is_off(text, MOD_VERSION), text)
    file.write_text(named.with_control_allowed(text), encoding="utf-8")


def control(server, mcp):
    word = uuid.uuid4().hex[:8]
    connect_with_game(mcp, "with control", False)
    server.does(f"tp {PLAYER} 0.5 -60 7.5 0 0", f"Teleported {PLAYER}")
    failed, text, _, _ = look(mcp)
    record("with control: the game has settled again", not failed, text)
    since = len(server.lines)
    mcp.works(f"{mcp.name}: client_act", "client_act", {"steps": [
        {"action": "chat", "message": f"hello-{word}"}, {"action": "break_block", "x": 1, "y": -59, "z": 10}]})
    heard = server.until(lambda line: f"<{PLAYER}> hello-{word}" in line, 60, "the chat on the server", since)
    record("with control: what client_act typed is in the server's console", heard, heard)
    server.does(f"execute if block 1 -59 10 air run say gone-{word}", rf"\] gone-{word}")
    record("with control: the block that client_act broke is gone on the server", True, "air at 1 -59 10")
    failed, text, facts, _ = look(mcp)
    record("with control: a picture afterwards", not failed, text)
    (OUT / "after-control.png").write_bytes(Path(facts["file"]).read_bytes())


def bot_joins(server, mcp, step, name):
    since = len(server.lines)
    mcp.works(f"{mcp.name}: bot_spawn", "bot_spawn", {"name": name}, name)
    joined = server.until(lambda line: f"{name} joined the game" in line, 120, f"{name} on the server", since)
    record(f"{step}: {name} joined", joined, joined)


def by_hand(server):
    folder = WORK / "by-hand"
    folder.mkdir()
    name = RUNNERS[sys.platform, platform.machine().lower()]
    jar, runner = folder / "mcp-server.jar", folder / name
    shutil.copyfile(DOWNLOADS / "mcp-server.jar", jar)
    shutil.copyfile(DOWNLOADS / name, runner)
    mcp = Mcp("jars", [JAVA, "-jar", str(jar)], WORK)
    if sys.platform != "win32":
        runner.chmod(0o755)
    connect(mcp, "from the jars", False)
    runs_only("from the jars", jar, runner, is_released(runner, name))
    bot_joins(server, mcp, "from the jars", NATIVE_BOT)
    mcp.stop()


def attempt(name, part, *arguments):
    try:
        part(*arguments)
        return True
    except Exception as stopped:
        record(f"{name} ran to its end", False, f"{type(stopped).__name__}: {stopped}")
        return False


def tools_of(mcp):
    failed, answer = mcp.ask("tools/list", {})
    if failed:
        raise Stopped(f"tools/list was refused: {answer}")
    return [tool["name"] for tool in answer["tools"]]


def with_npx(server):
    game = start_game(server, "game-by-default")
    folder = WORK / "away"
    folder.mkdir()
    mcp = Mcp("npx", [shutil.which("npx"), "-y", f"vitaminmcp@{VERSION}"], folder)
    failed, prompts = mcp.ask("prompts/list", {})
    record("npx: the setup prompt of the README is there", not failed and "setup" in [
        prompt["name"] for prompt in prompts.get("prompts", [])], prompts)
    record("npx: client_launch is not listed when it was not switched on", "client_launch" not in tools_of(mcp),
           tools_of(mcp))
    attempt("the first screenshot", first_screenshot, server, mcp)
    close_game(game)
    allow_control(GAME / "config/vitaminmcp-client.properties")
    return mcp


def with_control(server, mcp):
    game = start_game(server, "game-with-control")
    attempt("control", control, server, mcp)
    attempt("the bot of npx", bot_joins, server, mcp, "npx", BOT)
    close_game(game)


def play():
    server = Server("server-by-default")
    for sentence in named.SERVER_LINES:
        record(f"the server prints the line of INSTALL.md: {sentence}", server.said(sentence), "in the console")
    kept = []
    if os.environ["GAME"] == "true":
        attempt("the way up to the first screenshot", lambda: kept.append(with_npx(server)))
    server.stop()
    switch_on(server.config, "read-only: true", "read-only: false")
    server = Server("server-for-bots")
    for mcp in kept:
        attempt("the way with control", with_control, server, mcp)
        mcp.stop()
    attempt("the bot of the jars", by_hand, server)
    server.stop()


def data_folder(program):
    return program.parents[2] / "Data" if sys.platform == "darwin" else program.parent


def program_in(folder):
    wanted = {"win32": "MultiMC.exe", "darwin": "Contents/MacOS/MultiMC"}.get(sys.platform, "MultiMC")
    found = sorted((file for file in folder.rglob(Path(wanted).name)
                    if file.is_file() and file.as_posix().endswith(wanted)), key=lambda file: len(file.parts))
    if not found:
        raise Stopped(f"there is no {wanted} under {folder}")
    return found[0]


def prepare_launch():
    record("nothing of VitaminMCP is on this machine", not STATE.exists() and not CACHE.exists(), STATE)
    read_release()
    released("VitaminMCP.jar", MOD)
    lay_out_server()
    url, checksum = named.MULTIMC[sys.platform]
    archive = WORK / url.rsplit("/", 1)[1]
    fetch({archive: (url, "sha256", checksum)})
    if url.endswith(".zip"):
        with zipfile.ZipFile(archive) as packed:
            packed.extractall(LAUNCHER)
    else:
        with tarfile.open(archive) as packed:
            packed.extractall(LAUNCHER, filter="tar")
    guide = text_of(f"https://raw.githubusercontent.com/{REPOSITORY}/{VERSION}/INSTALL.md")
    packages = named.apt_packages(guide)
    record("INSTALL.md names what MultiMC needs on Linux", packages, packages)
    if sys.platform == "linux":
        subprocess.run(["sudo", "apt-get", "update"], check=True)
        subprocess.run(["sudo", "apt-get", "install", "-y", *packages], check=True)


def multimc_processes(program):
    if sys.platform == "win32":
        listed = subprocess.run(["tasklist", "/FI", "IMAGENAME eq MultiMC.exe", "/FO", "CSV", "/NH"],
                                stdout=subprocess.PIPE, text=True, errors="replace").stdout
        return [int(line.split('","')[1]) for line in listed.splitlines() if line.startswith('"MultiMC.exe"')]
    listed = subprocess.run(["ps", "-axww", "-o", "pid=,command="], stdout=subprocess.PIPE, text=True,
                            errors="replace").stdout
    return named.multimc_in(listed, str(program.parent))


def close_multimc(program):
    for pid in multimc_processes(program):
        if sys.platform == "win32":
            subprocess.run(["taskkill", "/T", "/F", "/PID", str(pid)])
        else:
            try:
                os.kill(pid, 9)
            except ProcessLookupError:
                pass
    poll("the end of MultiMC", 60, lambda: not multimc_processes(program))


def log_of(data):
    log = data / "MultiMC-0.log"
    return log.read_text(encoding="utf-8", errors="replace") if log.is_file() else ""


def open_once(program):
    data = data_folder(program)
    data.mkdir(parents=True, exist_ok=True)
    java = Path(JAVA).with_name("javaw.exe") if sys.platform == "win32" else Path(JAVA)
    (data / "multimc.cfg").write_text("".join(f"{key}={value}\n" for key, value in (
        ("Language", "en_US"), ("Theme", "system"), ("UpdateTier", "stable"), ("AutoUpdate", "false"),
        ("LastHostname", socket.gethostname()), ("JavaPath", java.as_posix()))), encoding="utf-8")
    with (OUT / "multimc-by-hand.log").open("w") as output:
        subprocess.Popen([str(program)], cwd=data, stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT)
    try:
        poll("the main window of MultiMC", 180, lambda: "Main window shown" in log_of(data))
    finally:
        record(named.SHOWN, "Main window shown" in log_of(data), log_of(data)[-1500:])
        close_multimc(program)


def sent_to_multimc(mcp, program):
    session = connect(mcp, "launch", False).get("session")
    failed, text, _ = mcp.call("client_launch", {"session": session})
    answer = {} if failed else json.loads(text)
    fault = named.answer_fault(failed, text, answer.get("status"), answer.get("message", ""))
    record(named.ANSWERS, fault is None, fault or text)
    data = data_folder(program)
    mods = poll("the client mod in the instance", 60,
                lambda: list(data.glob(f"instances/vitaminmcp-{MINECRAFT}-fabric-*/minecraft/mods/{MOD}")))
    installed = mods[0]
    stamped = json.loads(package()["checksums.json"])
    pinned = {**stamped["jars"], **stamped["assets"]}.get(MOD)
    record(named.MOD_IS_PINNED, digest(installed) == pinned, f"{digest(installed)} pinned {pinned}")
    record(named.MOD_IS_RELEASED, is_released(installed, MOD), f"{digest(installed)} released {release[MOD]['sha256']}")
    changed = WORK / "changed-mod.jar"
    changed.write_bytes(installed.read_bytes() + b"changed")
    record(named.CHANGED_MOD, not is_released(changed, MOD) and digest(changed) != pinned, digest(changed))
    instance = installed.parents[2].name
    try:
        poll("our instance in the log of MultiMC", 120, lambda: named.shows_start(log_of(data), instance))
    finally:
        record(named.STARTING, named.shows_start(log_of(data), instance),
               [line for line in log_of(data).splitlines() if "aunch" in line][:20])
    mcp.call("client_launch", {"session": session, "stop": True})


def launch():
    server = Server("server-by-default")
    server.stop()
    switch_on(server.config, "read-only: true", "read-only: false")
    server = Server("server-for-launch")
    program = program_in(LAUNCHER)
    folder = WORK / "away"
    folder.mkdir()
    npx = [shutil.which("npx"), "-y", f"vitaminmcp@{VERSION}"]
    try:
        open_once(program)
        plain = Mcp("npx-plain", npx, folder)
        listed = tools_of(plain)
        record(named.NOT_LISTED, listed and "client_launch" not in listed, listed)
        plain.stop()
        mcp = Mcp("npx-launch", npx, folder,
                  {"VITAMINMCP_CLIENT_LAUNCH": "true", "VITAMINMCP_CLIENT_LAUNCHER": str(program)})
        listed = tools_of(mcp)
        record(named.LISTED, "client_launch" in listed, listed)
        attempt("the start through MultiMC", sent_to_multimc, mcp, program)
        mcp.stop()
    finally:
        close_multimc(program)
        shutil.copytree(data_folder(program), OUT / "multimc", dirs_exist_ok=True,
                        ignore=lambda where, names: [name for name in names
                                                     if Path(where, name).is_dir() or not name.endswith(".log")])
        server.stop()


def status_of(url):
    return subprocess.run(["curl", "-s", "-o", os.devnull, "-w", "%{http_code}", "-A", AGENT, "--connect-timeout",
                           "20", "--max-time", "60", "--retry", "3", "--config", "-"],
                          input="\n".join([f'url = "{url}"', *authorization(url)]).encode(),
                          stdout=subprocess.PIPE).stdout.decode()


def ready():
    missing = named.not_published(
        status_of(f"https://api.github.com/repos/{REPOSITORY}/releases/tags/{VERSION}"),
        status_of(f"https://registry.npmjs.org/vitaminmcp/{VERSION}"))
    if missing:
        print(f"::error::{missing}", flush=True)
    return 1 if missing else 0


def save(command):
    learn_secrets()
    for program in programs:
        program.close()
        for kind, lines in (("log", program.lines), ("errors.log", program.errors)):
            (OUT / f"{program.name}.{kind}").write_text(redacted("\n".join(line[:20000] for line in lines)), "utf-8")
    for file in [GAME / "logs/latest.log", *GAME.glob("crash-reports/*")]:
        if file.is_file():
            (OUT / f"minecraft-{file.name}").write_text(redacted(file.read_text("utf-8", "replace")), "utf-8")
    wanted = named.required(command, RUNNERS.get((sys.platform, platform.machine().lower())),
                            os.environ.get("GAME") == "true")
    failed = named.problems(wanted, results)
    (OUT / f"{command}.json").write_text(redacted(json.dumps({"checks": results, "notes": notes}, indent=2)), "utf-8")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        summary.write(f"### {command}: {len(results)} checks ran, {len(failed)} problems\n")
        summary.writelines(f"- failed: {name}\n" for name in failed)
        summary.writelines(f"- the documents: {text}\n" for text in notes)
    print(f"{len(results)} checks, {len(failed)} failed: {failed}", flush=True)
    return 1 if failed or not results else 0


if __name__ == "__main__":
    if sys.argv[1] == "ready":
        sys.exit(ready())
    OUT.mkdir(parents=True, exist_ok=True)
    chosen = {"files": files, "install": install, "play": play, "prepare-launch": prepare_launch,
              "launch": launch}[sys.argv[1]]
    attempt(sys.argv[1], chosen)
    sys.exit(save(sys.argv[1]))
