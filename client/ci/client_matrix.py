import json
import os
import re
import sys
from pathlib import Path

BASE = ["1.21.1", "1.21.8", "26.1.2"]
LINUX = "ubuntu-24.04"
SYSTEMS = [LINUX, "windows-2025", "macos-15", "macos-15-intel"]
CHECKS = ["capture", "control", "attach", "refusals", "pairing", "proxy", "proxy-bungee", "diagnose", "act"]
LAUNCHES = ["launch", "launch-ends", "launch-person"]
PICTURES = ["capture", "control", "attach"]
OTHER_SYSTEMS_VERSIONS = ["1.21.8", "26.1.2"]
PRODUCT = "1.21.8"
FIXED_JOBS = [
    "Look for client changes",
    "Jars the game jobs drive",
    "Judge and driver tests",
    "Contract tests on Windows",
    "Smoke driver tests (act guards)",
    "Smoke driver tests (act human guards)",
    "Smoke driver tests (act plan)",
    "Smoke driver tests (pairing and terrain)",
    "Smoke driver tests (the rest)",
    "Module and launcher tests on ubuntu-24.04",
    "Module and launcher tests on windows-2025",
    "Module and launcher tests on macos-15",
    "Launch helper and rights on Windows",
    "Build the client mod jars",
    "Client gate",
]


class Refused(Exception):
    pass


def order(version):
    return [int(part) for part in version.split(".")]


def versions(root):
    mod = Path(root) / "client/client-mod"
    if not mod.is_dir():
        return []
    folders = mod / "versions"
    found = [f for f in folders.iterdir() if f.is_dir()] if folders.is_dir() else []
    if not found:
        raise Refused(f"{mod} has no version folder")
    broken = sorted(f.name for f in found if not (f / "gradle.properties").is_file())
    if broken:
        raise Refused(f"no gradle.properties in the version folder {', '.join(broken)}")
    return sorted((f.name for f in found), key=order)


def runs(system, mc, check):
    linux = system.startswith("ubuntu")
    if check in PICTURES:
        return linux or mc in OTHER_SYSTEMS_VERSIONS
    if check == "act":
        return linux or mc == PRODUCT
    if check == "diagnose":
        return linux or (mc == PRODUCT and system.startswith("windows"))
    if check in ("pairing", "proxy"):
        return linux and mc in BASE
    if check == "proxy-bungee":
        return linux and mc == PRODUCT
    return linux


def known_names(root, mc, checks):
    for asked, there, what in ((mc, versions(root), "mod folder for"), (checks, CHECKS + LAUNCHES, "check")):
        unknown = [name for name in asked or [] if name not in there]
        if unknown:
            raise Refused(f"there is no {what} {', '.join(unknown)}")


def smoke(root, full, os=None, mc=None, checks=None, shards=None):
    known_names(root, mc, checks)
    known = versions(root)
    chosen = mc or [version for version in known if full or version in BASE]
    entries = [
        {"os": system, "mc": version, "check": check, "shard": shard, "cache": version in BASE}
        for system in os or SYSTEMS
        for version in chosen
        for check in CHECKS if not checks or check in checks
        for shard in shards or [1]
        if runs(system, version, check)
    ]
    if not entries:
        raise Refused("these choices give no game job")
    return entries


def launches(root, full, os=None, mc=None, checks=None):
    known_names(root, mc, checks)
    known = versions(root)
    linux = [version for version in known if full or version in BASE]
    others = [version for version in OTHER_SYSTEMS_VERSIONS if version in known]
    product = [PRODUCT] if PRODUCT in known else []
    entries = []
    for system in SYSTEMS:
        windows = system.startswith("windows")
        played = linux if system == LINUX else product if windows else others
        entries += [{"os": system, "mc": version, "check": "launch"} for version in played]
        entries += [{"os": system, "mc": version, "check": check}
                    for check in LAUNCHES[1:] for version in product]
    return [entry for entry in entries
            if (not os or entry["os"] in os) and (not mc or entry["mc"] in mc)
            and (not checks or entry["check"] in checks)]


def mods(root):
    return [{"mc": version, "cache": version in BASE} for version in versions(root)]


def expected_jobs(root):
    return (FIXED_JOBS
            + [f"Mod tests {entry['mc']}" for entry in mods(root)]
            + [f"{e['check']} {e['mc']} on {e['os']} ({e['shard']})" for e in smoke(root, full=True)]
            + [f"{e['check']} {e['mc']} on {e['os']}" for e in launches(root, full=True)])


def read(root, name):
    return json.loads((Path(root) / name).read_text(encoding="utf-8"))


def problems(root):
    paper = read(root, "client/ci/paper.json")
    formats = read(root, "client/test-pack/pack-formats.json")["formats"]
    named = read(root, "client/test-pack/marker-spec.json")["versions"]
    found = []
    for version in versions(root):
        if version not in paper:
            found.append(f"{version} has no Paper server in client/ci/paper.json")
        if version not in formats:
            found.append(f"{version} has no format in client/test-pack/pack-formats.json")
        if version not in named:
            found.append(f"{version} is not among the versions of client/test-pack/marker-spec.json")
    return found


def differences(root):
    file = Path(root) / "versions.yaml"
    if not file.is_file():
        return []
    listed = re.findall(r'^\s*- id:\s*"?([^"\s]+)', file.read_text(encoding="utf-8"), re.MULTILINE)
    folders = versions(root)
    return ([f"{v} has a mod folder and is not in versions.yaml" for v in folders if v not in listed]
            + [f"{v} is in versions.yaml and has no mod folder" for v in listed if v not in folders])


def chosen(name):
    value = os.environ.get(name, "").strip()
    return json.loads(value) if value else None


def main(root="."):
    try:
        for difference in differences(root):
            print(f"::warning::{difference}", file=sys.stderr)
        found = problems(root)
        for problem in found:
            print(f"::error::{problem}", file=sys.stderr)
        if found:
            return 1
        event = os.environ.get("GITHUB_EVENT_NAME", "")
        full = (event == "workflow_dispatch"
                or (event == "push" and os.environ.get("GITHUB_REF") == "refs/heads/master"))
        wanted = chosen("WANTED_OS"), chosen("WANTED_MC"), chosen("WANTED_CHECK")
        launched = launches(root, full, *wanted)
        only_launch = bool(wanted[2]) and not set(wanted[2]) & set(CHECKS)
        entries = [] if only_launch and launched else smoke(root, full, *wanted, chosen("WANTED_SHARDS"))
    except (Refused, ValueError) as refused:
        print(f"::error::{refused}", file=sys.stderr)
        return 1
    for key, asked in zip(("os", "mc", "check"), wanted):
        given = {entry[key] for entry in entries + launched}
        for name in asked or []:
            if name not in given:
                print(f"::warning::{name} does not run with these choices", file=sys.stderr)
    print(f"smoke={json.dumps(entries, separators=(',', ':'))}")
    print(f"mods={json.dumps(mods(root), separators=(',', ':'))}")
    print(f"launch={json.dumps(launched, separators=(',', ':'))}")
    return 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
