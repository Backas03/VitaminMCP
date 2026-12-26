import json
import re
import unittest
from pathlib import Path

import client_matrix

ROOT = Path(__file__).resolve().parents[2]
SOURCES = ROOT / "client/smoke/src/test/java"
PACKAGE = SOURCES / "moe/vitamin/minecraft/mcp/smoke"
TEST = re.compile(r"@(Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b")


def test_classes(sources):
    return sorted(file for file in Path(sources).rglob("*.java") if TEST.search(file.read_text(encoding="utf-8")))


def misplaced(classes, parts):
    listed = [name for names in parts.values() for name in names]
    found = [f"{name} is in no part" for name in classes if name not in listed]
    found += [f"{name} is in more than one part" for name in sorted(set(listed)) if listed.count(name) > 1]
    found += [f"{name} is in a part and is no test class" for name in listed if name not in classes]
    return found


def parts():
    return json.loads((ROOT / "client/ci/smoke-parts.json").read_text(encoding="utf-8"))


class SmokeParts(unittest.TestCase):

    def test_every_test_class_of_the_smoke_driver_is_in_exactly_one_part(self):
        files = test_classes(SOURCES)
        self.assertEqual([], [str(file) for file in files if file.parent != PACKAGE])
        self.assertEqual([], misplaced([file.stem for file in files], parts()))

    def test_names_a_class_that_no_part_has(self):
        self.assertEqual(["NewTest is in no part"], misplaced(["ATest", "NewTest"], {"one": ["ATest"]}))

    def test_names_a_class_that_two_parts_have(self):
        self.assertEqual(["ATest is in more than one part"],
                         misplaced(["ATest"], {"one": ["ATest"], "two": ["ATest"]}))

    def test_names_a_class_that_is_gone(self):
        self.assertEqual(["GoneTest is in a part and is no test class"], misplaced([], {"one": ["GoneTest"]}))

    def test_the_release_waits_for_every_part(self):
        self.assertEqual([f"Smoke driver tests ({part})" for part in parts()],
                         [name for name in client_matrix.FIXED_JOBS if name.startswith("Smoke driver tests")])


if __name__ == "__main__":
    unittest.main()
