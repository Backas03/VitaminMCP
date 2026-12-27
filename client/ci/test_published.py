import ast
import re
import unittest
from pathlib import Path

import published_record as named

CI = Path(__file__).resolve().parent
SOURCE = (CI / "published.py").read_text(encoding="utf-8")


def templates():
    found = []
    for node in ast.walk(ast.parse(SOURCE)):
        if not isinstance(node, ast.Call) or not node.args:
            continue
        called = node.func.id if isinstance(node.func, ast.Name) else getattr(node.func, "attr", "")
        if called not in ("record", "works"):
            continue
        name = node.args[0]
        if isinstance(name, ast.Attribute):
            found.append(re.escape(getattr(named, name.attr)))
            continue
        parts = name.values if isinstance(name, ast.JoinedStr) else [name]
        if not all(isinstance(part, (ast.Constant, ast.FormattedValue)) for part in parts):
            continue
        pattern = "".join(re.escape(part.value) if isinstance(part, ast.Constant) else ".+" for part in parts)
        found.append(pattern)
    return found


def every_required():
    lists = [named.required("files"), named.required("prepare-launch"), named.required("launch")]
    for game in (True, False):
        lists += [named.required("install", "bot-runner-linux-x64", game), named.required("play", None, game)]
    return {name for names in lists for name in names}


def passed(names):
    return {name: {"passed": True} for name in names}


class Record(unittest.TestCase):

    def test_every_required_name_is_one_the_script_can_record(self):
        patterns = [re.compile(pattern, re.DOTALL) for pattern in templates()]
        unmatched = [name for name in every_required() if not any(pattern.fullmatch(name) for pattern in patterns)]
        self.assertEqual([], unmatched)
        self.assertEqual([], [pattern.pattern for pattern in patterns if pattern.fullmatch("any step: any words")])

    def test_passes_when_every_named_check_ran_and_passed(self):
        names = named.required("launch")
        self.assertEqual([], named.problems(names, passed(names)))

    def test_is_red_for_a_check_that_did_not_run(self):
        names = named.required("launch")
        results = passed(names)
        del results[named.STARTING]
        self.assertEqual([f"did not run: {named.STARTING}"], named.problems(names, results))

    def test_is_red_for_a_check_whose_result_is_broken(self):
        names = named.required("launch")
        results = passed(names)
        results[named.MOD_IS_PINNED] = {"passed": False}
        self.assertEqual([named.MOD_IS_PINNED], named.problems(names, results))

    def test_is_red_for_a_check_the_list_does_not_know(self):
        results = passed([*named.required("launch"), "new"])
        self.assertEqual(["not in the list of the checks: new"], named.problems(named.required("launch"), results))


class Control(unittest.TestCase):

    def test_the_new_mod_writes_no_control_line_and_the_old_one_a_false_one(self):
        self.assertTrue(named.control_is_off("allowed=127.0.0.1\n", "4.1.0"))
        self.assertFalse(named.control_is_off("control=true\n", "4.1.0"))
        self.assertFalse(named.control_is_off("control=false\n", "4.1.0"))
        self.assertTrue(named.control_is_off("a=1\ncontrol=false\n", "4.0.0"))
        self.assertFalse(named.control_is_off("a=1\n", "4.0.0"))

    def test_the_line_of_the_guide_is_added_or_takes_the_place_of_the_old_one(self):
        self.assertEqual("a=1\ncontrol=true\n", named.with_control_allowed("a=1\n"))
        self.assertEqual("a=1\nb=2\ncontrol=true\n", named.with_control_allowed("a=1\ncontrol=false\nb=2\n"))


class Launch(unittest.TestCase):

    def test_accepts_only_the_wait_that_sends_the_person_to_multimc(self):
        asked = "MultiMC was asked. " + named.ASKS_FOR_A_LOOK
        self.assertIsNone(named.answer_fault(False, "t", "waiting_for_launcher", asked))
        self.assertIsNotNone(named.answer_fault(True, "launch_failed", None, ""))
        self.assertIsNotNone(named.answer_fault(False, "t", "not_taken", asked))
        self.assertIsNotNone(named.answer_fault(False, "t", "waiting_for_launcher", "MultiMC was asked."))

    def test_sees_our_instance_start_only_with_the_address_of_a_ticket(self):
        log = 'D <> Instance "vitaminmcp-a" launching\nD    Launching with server "x.vitaminmcp.invalid:1"\n'
        self.assertTrue(named.shows_start(log, "vitaminmcp-a"))
        self.assertFalse(named.shows_start(log, "vitaminmcp-b"))
        self.assertFalse(named.shows_start(log.split("\n")[0], "vitaminmcp-a"))

    def test_reads_what_to_install_on_linux_from_the_guide(self):
        guide = "   ```bash\n   sudo apt install libqt5core5a libqt5svg5\n   ```\n"
        self.assertEqual(["libqt5core5a", "libqt5svg5"], named.apt_packages(guide))
        self.assertEqual([], named.apt_packages("nothing"))

    def test_the_guide_of_this_tree_says_what_is_quoted_and_names_the_packages(self):
        guide = (CI.parents[1] / "INSTALL.md").read_text(encoding="utf-8")
        self.assertEqual([], [sentence for sentence in named.QUOTED if sentence not in guide])
        self.assertIn("libqt5core5a", named.apt_packages(guide))

    def test_counts_multimc_itself_and_not_the_shell_that_waits_for_it(self):
        listed = "7 /w/M/MultiMC -d /w/M\n8 sh -c x sh /w/M/MultiMC\n9 /w/M/bin/MultiMC\n"
        self.assertEqual([7, 9], named.multimc_in(listed, "/w/M"))

    def test_says_that_a_release_is_not_published_yet(self):
        self.assertIsNone(named.not_published("200", "200"))
        self.assertIn("is not published yet", named.not_published("404", "404"))
        self.assertIn("is not published yet", named.not_published("200", "404"))
        self.assertIn("not known", named.not_published("403", "200"))

    def test_every_job_waits_for_the_release(self):
        workflow = (CI.parents[1] / ".github/workflows/published.yml").read_text(encoding="utf-8")
        self.assertEqual(3, len(re.findall(r"(?m)^    needs: ready$", workflow)))


if __name__ == "__main__":
    unittest.main()
