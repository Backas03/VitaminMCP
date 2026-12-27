import argparse
import importlib.util
import json
import os
import shutil
import sys
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

import client_matrix

ASSETS = [
    "VitaminMCP.jar",
    "mcp-server.jar",
    "runners/bot-runner-linux-x64",
    "runners/bot-runner-linux-arm64",
    "runners/bot-runner-darwin-x64",
    "runners/bot-runner-darwin-arm64",
    "runners/bot-runner-win-x64.exe",
    "assets/bot-runner-viewer-win-x64.tgz",
]
TEST_PLUGIN = "moe/vitamin/minecraft/mcp/testplugin/"


class Refused(Exception):
    pass


def mod_jar(version):
    return f"vitaminmcp-client-mod-{version}.jar"


def collect(root, tag, out):
    out = Path(out)
    for version in client_matrix.versions(root):
        libs = Path(root) / "client/client-mod/versions" / version / "build/libs"
        built = [f for f in libs.glob("*.jar") if not f.stem.endswith(("-sources", "-dev"))]
        if len(built) != 1:
            raise Refused(f"expected one mod jar for {version} in {libs}, found {[f.name for f in built]}")
        require_version(built[0], tag, version)
        out.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(built[0], out / mod_jar(version))


def require_version(jar, tag, minecraft):
    with zipfile.ZipFile(jar) as archive:
        if "fabric.mod.json" not in archive.namelist():
            raise Refused(f"{jar.name} is not a Fabric mod")
        mod = json.loads(archive.read("fabric.mod.json"))
    if mod["version"] != tag:
        raise Refused(f"{jar.name} is version {mod['version']}, the release is {tag}")
    accepts = mod.get("depends", {}).get("minecraft")
    if accepts != minecraft:
        raise Refused(f"{jar.name} is named for Minecraft {minecraft} and accepts {accepts}")


def no_test_plugin(dist):
    for file in sorted(Path(dist).rglob("*")):
        if not file.is_file():
            continue
        inside = []
        if file.suffix == ".jar":
            with zipfile.ZipFile(file) as archive:
                inside = archive.namelist()
        if "test-plugin" in file.name or any(name.startswith(TEST_PLUGIN) for name in inside):
            raise Refused(f"{file.name} carries the test plugin, which is never published")


def check(root, tag, dist):
    dist = Path(dist)
    versions = client_matrix.versions(root)
    expected = [mod_jar(version) for version in versions]
    folder = dist / "client-mods"
    found = sorted(f.name for f in folder.iterdir()) if folder.is_dir() else []
    if sorted(expected) != found:
        raise Refused(f"the mod folders ask for {sorted(expected)}, the release has {found}")
    for version, name in zip(versions, expected):
        require_version(folder / name, tag, version)
    assets = ASSETS + [f"client-mods/{name}" for name in expected]
    missing = [asset for asset in assets if not (dist / asset).is_file()]
    if missing:
        raise Refused(f"not built: {', '.join(missing)}")
    no_test_plugin(dist)
    return assets


def expected_jobs(root):
    file = Path(root) / "client/ci/client_matrix.py"
    if not file.is_file():
        raise Refused(f"the released source has the client mod and no {file}")
    spec = importlib.util.spec_from_file_location("released_client_matrix", file)
    released = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(released)
    try:
        return released.expected_jobs(root)
    except released.Refused as refused:
        raise Refused(str(refused))


def jobs_of(repo, run, fetch):
    jobs = []
    page = 1
    while True:
        answer = fetch(f"/repos/{repo}/actions/runs/{run}/jobs?filter=latest&per_page=30&page={page}")
        jobs += answer["jobs"]
        if not answer["jobs"] or len(jobs) >= answer["total_count"]:
            return jobs
        page += 1


def proof(root, repo, commit, fetch):
    if not client_matrix.versions(root):
        return None
    expected = expected_jobs(root)
    answer = fetch(f"/repos/{repo}/actions/workflows/client.yml/runs?head_sha={commit}&branch=master&per_page=100")
    wrong = []
    for run in answer["workflow_runs"]:
        if (run["head_sha"] != commit or run["head_branch"] != "master" or run["conclusion"] != "success"
                or run["event"] not in ("push", "workflow_dispatch")):
            continue
        jobs = jobs_of(repo, run["id"], fetch)
        passed = {job["name"] for job in jobs if job["conclusion"] == "success"}
        others = [f"{job['name']} was {job['conclusion']}" for job in jobs if job["conclusion"] != "success"]
        missing = [f"{name} did not pass" for name in expected if name not in passed]
        if not others and not missing:
            return run["id"]
        wrong.append(f"run {run['id']}: " + "; ".join((others + missing)[:5]))
    raise Refused(f"there is no successful Client run of {commit} on master with every job run"
                  + "".join(f"\n{line}" for line in wrong))


def github(path):
    request = urllib.request.Request("https://api.github.com" + path, headers={
        "Accept": "application/vnd.github+json",
        "Authorization": "Bearer " + os.environ["GH_TOKEN"],
        "X-GitHub-Api-Version": "2022-11-28",
    })
    for wait in (5, 15, 30, 60, None):
        try:
            with urllib.request.urlopen(request, timeout=60) as answer:
                return json.load(answer)
        except (urllib.error.URLError, TimeoutError) as failed:
            if wait is None or isinstance(failed, urllib.error.HTTPError) and failed.code < 500:
                raise
            time.sleep(wait)


def main(arguments):
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["versions", "proof", "collect", "check", "no-test-plugin"])
    parser.add_argument("--root", default=".")
    parser.add_argument("--version")
    parser.add_argument("--dist", default="build/dist")
    parser.add_argument("--repo")
    parser.add_argument("--commit")
    given = parser.parse_args(arguments)
    try:
        if given.command == "versions":
            print(f"count={len(client_matrix.versions(given.root))}")
        elif given.command == "proof":
            run = proof(given.root, given.repo, given.commit, github)
            print("this source has no client mod, so no Client run is asked for" if run is None
                  else f"proved by Client run {run}")
        elif given.command == "collect":
            collect(given.root, given.version, Path(given.dist) / "client-mods")
        elif given.command == "check":
            print("\n".join(check(given.root, given.version, given.dist)))
        else:
            no_test_plugin(given.dist)
    except (Refused, client_matrix.Refused) as refused:
        print(f"::error::{refused}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
