import contextlib
import io
import runpy
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import mutants

PACKAGE = "com/astrovm/gripmaxxer"


class Parts(unittest.TestCase):
    def test_every_line_is_in_exactly_one_part(self):
        with tempfile.TemporaryDirectory() as root:
            sources = Path(root)
            (sources / PACKAGE / "ui").mkdir(parents=True)
            (sources / PACKAGE / "B.kt").write_text("b1\nb2\n")
            (sources / PACKAGE / "A.kt").write_text("a1\na2\na3\n")
            (sources / PACKAGE / "ui/C.kt").write_text("c1\n")
            (sources / PACKAGE / "notes.txt").write_text("not code\n")
            lines = mutants.all_lines(sources)
        self.assertEqual(
            lines,
            [
                f"{PACKAGE}/A.kt:1",
                f"{PACKAGE}/A.kt:2",
                f"{PACKAGE}/A.kt:3",
                f"{PACKAGE}/B.kt:1",
                f"{PACKAGE}/B.kt:2",
                f"{PACKAGE}/ui/C.kt:1",
            ],
        )
        for n in (1, 4, 6, 9, 64):
            parts = [mutants.part(lines, k, n) for k in range(n)]
            self.assertEqual(sum(parts, []), lines, n)
            self.assertLessEqual(max(map(len, parts)) - min(map(len, parts)), 1, n)

    def test_the_real_sources_split_into_64_parts_that_cover_every_line_once(self):
        lines = mutants.all_lines()
        self.assertGreater(len(lines), 64)
        parts = [mutants.part(lines, k, 64) for k in range(64)]
        self.assertEqual(sum(parts, []), lines)
        self.assertLessEqual(max(map(len, parts)) - min(map(len, parts)), 1)

    def test_a_part_out_of_range_is_refused(self):
        for k in (-1, 4):
            with self.assertRaises(ValueError):
                mutants.part(["a"], k, 4)


class Diff(unittest.TestCase):
    def test_changed_lines_come_from_the_new_side_of_each_hunk(self):
        diff = f"""diff --git a/app/src/main/java/{PACKAGE}/A.kt b/app/src/main/java/{PACKAGE}/A.kt
--- a/app/src/main/java/{PACKAGE}/A.kt
+++ b/app/src/main/java/{PACKAGE}/A.kt
@@ -3 +3,2 @@ fun f()
-old
+new
+newer
@@ -10,2 +11,0 @@ fun g()
-gone
-gone too
@@ -20,0 +20 @@ fun h()
+added
diff --git a/app/src/main/java/{PACKAGE}/gone.kt b/app/src/main/java/{PACKAGE}/gone.kt
--- a/app/src/main/java/{PACKAGE}/gone.kt
+++ /dev/null
@@ -1,2 +0,0 @@
-x
-y
diff --git a/app/src/main/java/{PACKAGE}/notes.md b/app/src/main/java/{PACKAGE}/notes.md
--- a/app/src/main/java/{PACKAGE}/notes.md
+++ b/app/src/main/java/{PACKAGE}/notes.md
@@ -1 +1 @@
-a
+b
diff --git a/app/src/main/java/{PACKAGE}/ui/B.kt b/app/src/main/java/{PACKAGE}/ui/B.kt
--- a/app/src/main/java/{PACKAGE}/ui/B.kt
+++ b/app/src/main/java/{PACKAGE}/ui/B.kt
@@ -0,0 +1,2 @@
+one
+two
"""
        self.assertEqual(
            mutants.parse_diff(diff),
            [f"{PACKAGE}/A.kt:3", f"{PACKAGE}/A.kt:4", f"{PACKAGE}/A.kt:20", f"{PACKAGE}/ui/B.kt:1", f"{PACKAGE}/ui/B.kt:2"],
        )

    def test_a_branch_is_diffed_from_where_it_left_its_base(self):
        with tempfile.TemporaryDirectory() as root:
            repo = Path(root)
            source = repo / mutants.SOURCES / PACKAGE
            source.mkdir(parents=True)

            def git(*args):
                # Not this machine's commit hooks: one that checks the message refuses "base".
                subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "core.hooksPath=/dev/null", *args], cwd=repo, check=True, capture_output=True)

            git("init", "-q", "-b", "main")
            (source / "A.kt").write_text("a1\na2\na3\n")
            (source / "Other.kt").write_text("o1\n")
            git("add", ".")
            git("commit", "-q", "-m", "base")
            git("checkout", "-q", "-b", "branch")
            (source / "A.kt").write_text("a1\nchanged\na3\nadded\n")
            git("commit", "-qam", "branch")
            git("checkout", "-q", "main")
            (source / "Other.kt").write_text("o1\no2\n")
            git("commit", "-qam", "main moved on")
            git("checkout", "-q", "branch")
            self.assertEqual(mutants.changed_lines("main", repo), [f"{PACKAGE}/A.kt:2", f"{PACKAGE}/A.kt:4"])


class Lived(unittest.TestCase):
    def report(self, xml):
        file = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False)
        self.addCleanup(Path(file.name).unlink)
        file.write(xml)
        file.close()
        return Path(file.name)

    def test_same_line_mutants_remain_distinct(self):
        report = self.report("""<mutations>
          <mutation status="SURVIVED"><sourceFile>A.kt</sourceFile><mutatedClass>pkg.A</mutatedClass><mutatedMethod>read</mutatedMethod><methodDescription>()V</methodDescription><lineNumber>10</lineNumber><indexes><index>2</index></indexes><blocks><block>0</block></blocks><description>changed boundary</description></mutation>
          <mutation status="SURVIVED"><sourceFile>A.kt</sourceFile><mutatedClass>pkg.A</mutatedClass><mutatedMethod>read</mutatedMethod><methodDescription>()V</methodDescription><lineNumber>10</lineNumber><indexes><index>4</index></indexes><blocks><block>0</block></blocks><description>changed boundary</description></mutation>
        </mutations>""")
        self.assertEqual(len(set(mutants.lived(report)[0])), 2)

    def test_what_no_test_caught_is_listed_by_file_and_line(self):
        report = self.report(
            """<mutations>
          <mutation status='KILLED'><sourceFile>A.kt</sourceFile><lineNumber>3</lineNumber><description>killed</description></mutation>
          <mutation status='SURVIVED'><sourceFile>B.kt</sourceFile><lineNumber>10</lineNumber><description>negated conditional</description></mutation>
          <mutation status='NO_COVERAGE'><sourceFile>A.kt</sourceFile><lineNumber>12</lineNumber><description>removed call</description></mutation>
          <mutation status='TIMED_OUT'><sourceFile>A.kt</sourceFile><lineNumber>2</lineNumber><description>loop</description></mutation>
          <mutation status='MEMORY_ERROR'><sourceFile>A.kt</sourceFile><lineNumber>1</lineNumber><description>oom</description></mutation>
        </mutations>"""
        )
        rows, total = mutants.lived(report)
        self.assertEqual(total, 5)
        self.assertEqual(
            rows,
            [
                "A.kt:1  memory error: oom [class=None method=NoneNone mutator=None index= block=]",
                "A.kt:2  timed out: loop [class=None method=NoneNone mutator=None index= block=]",
                "A.kt:12  no coverage: removed call [class=None method=NoneNone mutator=None index= block=]",
                "B.kt:10  survived: negated conditional [class=None method=NoneNone mutator=None index= block=]",
            ],
        )

    def test_every_change_that_was_not_killed_is_listed(self):
        statuses = ["RUN_ERROR", "NON_VIABLE", "NOT_STARTED", "STARTED"]
        report = self.report(
            "<mutations><mutation status='KILLED'><sourceFile>A.kt</sourceFile><lineNumber>1</lineNumber><description>k</description></mutation>"
            + "".join(f"<mutation status='{s}'><sourceFile>B.kt</sourceFile><lineNumber>{i + 1}</lineNumber><description>d</description></mutation>" for i, s in enumerate(statuses))
            + "</mutations>"
        )
        rows, total = mutants.lived(report)
        self.assertEqual(total, 5)
        self.assertEqual([row.split(": ")[0] for row in rows], [f"B.kt:{i + 1}  {s.lower().replace('_', ' ')}" for i, s in enumerate(statuses)])

    def test_lines_are_sorted_as_numbers(self):
        report = self.report(
            """<mutations>
          <mutation status='SURVIVED'><sourceFile>A.kt</sourceFile><lineNumber>10</lineNumber><description>b</description></mutation>
          <mutation status='SURVIVED'><sourceFile>A.kt</sourceFile><lineNumber>9</lineNumber><description>a</description></mutation>
        </mutations>"""
        )
        self.assertEqual(mutants.lived(report)[0], ["A.kt:9  survived: a [class=None method=NoneNone mutator=None index= block=]", "A.kt:10  survived: b [class=None method=NoneNone mutator=None index= block=]"])

    def test_no_report_is_nothing_to_change(self):
        self.assertEqual(mutants.lived(Path("/nonexistent/mutations.xml")), ([], 0))


class Finish(unittest.TestCase):
    def test_the_tally_and_what_lived_are_written_for_the_comment(self):
        with tempfile.TemporaryDirectory() as root:
            out = Path(root) / "nested"
            with contextlib.redirect_stdout(io.StringIO()):
                mutants.finish(["A.kt:1  survived: x", "B.kt:2  timed out: y"], 5, out)
            self.assertEqual((out / "lived.txt").read_text(), "A.kt:1  survived: x\nB.kt:2  timed out: y\n")
            self.assertEqual((out / "tally.txt").read_text(), "3 of 5\n")
            with contextlib.redirect_stdout(io.StringIO()):
                mutants.finish([], 0, out)
            self.assertEqual((out / "lived.txt").read_text(), "")
            self.assertEqual((out / "tally.txt").read_text(), "0 of 0\n")


class Run(unittest.TestCase):
    """main() end to end, with a fake Gradle that writes the report PIT would."""

    def run_main(self, argv, report):
        root = Path(tempfile.mkdtemp())
        self.addCleanup(lambda: subprocess.run(["rm", "-rf", str(root)]))
        fake = root / "gradle.sh"
        saved = (mutants.LINES, mutants.REPORT)
        mutants.LINES, mutants.REPORT = root / "build/lines.txt", root / "build/reports/mutations.xml"
        self.addCleanup(lambda: setattr(mutants, "LINES", saved[0]) or setattr(mutants, "REPORT", saved[1]))
        fake.write_text(
            f'echo "$@" > {root}/args\n'
            f'cp "${{2#-PmutateLines=}}" {root}/lines-seen\n'
            + (f'mkdir -p {mutants.REPORT.parent}\ncat > {mutants.REPORT} <<EOF\n{report}\nEOF\n' if report else "")
        )
        self.printed = io.StringIO()
        with contextlib.redirect_stdout(self.printed):
            status = mutants.main([*argv, "--gradle", f"sh {fake}", "--out", str(root / "out")])
        return root, status

    def test_a_part_runs_pit_on_its_lines_and_writes_the_results(self):
        report = "<mutations><mutation status='SURVIVED'><sourceFile>A.kt</sourceFile><lineNumber>3</lineNumber><description>d</description></mutation><mutation status='KILLED'><sourceFile>A.kt</sourceFile><lineNumber>4</lineNumber><description>e</description></mutation></mutations>"
        root, status = self.run_main(["part", "0", "64"], report)
        self.assertEqual(status, 0)
        self.assertEqual((root / "args").read_text().split()[:2], [":app:pitestDebug", f"-PmutateLines={root}/build/lines.txt"])
        self.assertIn("-PmutateVerbose=true", (root / "args").read_text())
        self.assertEqual((root / "lines-seen").read_text().splitlines(), mutants.part(mutants.all_lines(), 0, 64))
        self.assertEqual((root / "out/lived.txt").read_text(), "A.kt:3  survived: d [class=None method=NoneNone mutator=None index= block=]\n")
        self.assertEqual((root / "out/tally.txt").read_text(), "1 of 2\n")

    def test_pit_finding_nothing_to_change_counts_as_all_caught(self):
        root, status = self.run_main(["part", "1", "64"], "")
        self.assertEqual(status, 0)
        self.assertEqual((root / "out/lived.txt").read_text(), "")
        self.assertEqual((root / "out/tally.txt").read_text(), "0 of 0\n")

    def test_a_broken_run_fails(self):
        root = Path(tempfile.mkdtemp())
        self.addCleanup(lambda: subprocess.run(["rm", "-rf", str(root)]))
        saved = (mutants.LINES, mutants.REPORT)
        mutants.LINES, mutants.REPORT = root / "lines.txt", root / "mutations.xml"
        self.addCleanup(lambda: setattr(mutants, "LINES", saved[0]) or setattr(mutants, "REPORT", saved[1]))
        with contextlib.redirect_stdout(io.StringIO()), mock.patch("mutants.time.sleep") as sleep, self.assertRaises(subprocess.CalledProcessError):
            mutants.main(["part", "0", "64", "--gradle", "false"])
        sleep.assert_not_called()

    def test_the_script_runs_from_the_command_line(self):
        printed = io.StringIO()
        with contextlib.redirect_stdout(printed), mock.patch("sys.argv", ["mutants.py", "part", "--help"]), self.assertRaises(SystemExit) as exit:
            runpy.run_path(mutants.__file__, run_name="__main__")
        self.assertEqual(exit.exception.code, 0)
        self.assertIn("how many parts", printed.getvalue())

    def test_a_branch_that_changed_no_kotlin_runs_nothing(self):
        printed = io.StringIO()
        # A Gradle that fails, so the test fails if it runs.
        with contextlib.redirect_stdout(printed), mock.patch("mutants.changed_lines", return_value=[]) as changed:
            status = mutants.main(["diff", "HEAD~3", "--gradle", "false"])
        changed.assert_called_once_with("HEAD~3")
        self.assertEqual(status, 0)
        self.assertEqual(printed.getvalue(), "No Kotlin lines changed in the app.\n0 of 0 changes caught by a test.\n")

    def test_a_diff_runs_pit_on_the_changed_lines(self):
        report = "<mutations><mutation status='KILLED'><sourceFile>A.kt</sourceFile><lineNumber>4</lineNumber><description>e</description></mutation></mutations>"
        lines = ["com/astrovm/gripmaxxer/A.kt:4", "com/astrovm/gripmaxxer/A.kt:5", "com/astrovm/gripmaxxer/ui/B.kt:1"]
        with mock.patch("mutants.changed_lines", return_value=lines) as changed:
            root, status = self.run_main(["diff"], report)
        changed.assert_called_once_with("origin/main")
        self.assertEqual(status, 0)
        self.assertEqual((root / "lines-seen").read_text().splitlines(), lines)
        self.assertEqual((root / "out/tally.txt").read_text(), "1 of 1\n")
        self.assertIn("3 changed lines in 2 files.\n", self.printed.getvalue())


class Refused(unittest.TestCase):
    """A repository that refuses a download, with a fake Gradle that fails the way the weekly run did."""

    # From the log of part 44 of run 47527968269.
    REFUSAL = (
        "FAILURE: Build failed with an exception.\n"
        "> Could not GET 'https://repo.maven.apache.org/maven2/org/bouncycastle/bc-jdk18on-bom/1.80.2/bc-jdk18on-bom-1.80.2.pom'.\n"
        "   > Received status code 429 from server: Too Many Requests\n"
        "> There are 11 more failures with identical causes.\n"
        "BUILD FAILED in 39s\n"
    )
    REPORT = "<mutations><mutation status='KILLED'><sourceFile>A.kt</sourceFile><lineNumber>4</lineNumber><description>e</description></mutation></mutations>"

    def run_main(self, failures, message, then=None):
        """main() with a Gradle that fails [failures] times with [message], then writes PIT's report,
        or fails with [then] when that is given."""
        root = Path(tempfile.mkdtemp())
        self.addCleanup(lambda: subprocess.run(["rm", "-rf", str(root)]))
        saved = (mutants.LINES, mutants.REPORT)
        mutants.LINES, mutants.REPORT = root / "build/lines.txt", root / "build/reports/mutations.xml"
        self.addCleanup(lambda: setattr(mutants, "LINES", saved[0]) or setattr(mutants, "REPORT", saved[1]))
        (root / "message").write_text(message)
        fake = root / "gradle.sh"
        (root / "then").write_text(then or "")
        fake.write_text(
            f'echo run >> {root}/runs\n'
            f'if [ "$(wc -l < {root}/runs)" -le {failures} ]; then cat {root}/message >&2; exit 1; fi\n'
            + (f'cat {root}/then >&2; exit 1\n' if then else f'mkdir -p {mutants.REPORT.parent}\ncat > {mutants.REPORT} <<EOF\n{self.REPORT}\nEOF\n')
        )
        self.printed = io.StringIO()
        with contextlib.redirect_stdout(self.printed), mock.patch("mutants.time.sleep") as sleep:
            try:
                status = mutants.main(["part", "0", "64", "--gradle", f"sh {fake}", "--out", str(root / "out")])
            except subprocess.CalledProcessError as error:
                status = error
        runs = len((root / "runs").read_text().splitlines())
        return root, status, runs, [call.args[0] for call in sleep.call_args_list]

    def test_a_refused_run_starts_again_and_reports(self):
        root, status, runs, waits = self.run_main(2, self.REFUSAL)
        self.assertEqual(status, 0)
        self.assertEqual(runs, 3)
        self.assertEqual((root / "out/tally.txt").read_text(), "1 of 1\n")
        # Longer each time, and spread so 16 jobs don't come back together.
        self.assertEqual(len(waits), 2)
        self.assertTrue(30 <= waits[0] < 60, waits)
        self.assertTrue(60 <= waits[1] < 90, waits)
        self.assertIn("Received status code 429 from server", self.printed.getvalue())
        said = [line for line in self.printed.getvalue().splitlines() if line.startswith("A repository refused")]
        self.assertEqual([line.split(" starts in ")[0] for line in said], ["A repository refused a download. Try 2 of 4", "A repository refused a download. Try 3 of 4"])

    def test_the_waits_differ_between_jobs(self):
        with mock.patch("mutants.random.randrange", return_value=29) as spread:
            _, status, _, waits = self.run_main(2, self.REFUSAL)
        self.assertEqual((status, waits), (0, [59, 89]))
        spread.assert_called_with(30)

    def test_a_server_error_starts_again_too(self):
        _, status, runs, waits = self.run_main(1, "> Received status code 503 from server: Service Unavailable\n")
        self.assertEqual((status, runs, len(waits)), (0, 2, 1))

    def test_a_repository_that_keeps_refusing_fails_the_run(self):
        root, status, runs, waits = self.run_main(99, self.REFUSAL)
        self.assertIsInstance(status, subprocess.CalledProcessError)
        self.assertEqual(status.returncode, 1)
        self.assertEqual(runs, 4)
        self.assertEqual(len(waits), 3)
        for wait, shortest in zip(waits, (30, 60, 120)):
            self.assertTrue(shortest <= wait < shortest + 30, waits)
        self.assertFalse((root / "out").exists())

    def test_another_failure_after_a_refusal_is_not_tried_again(self):
        _, status, runs, waits = self.run_main(1, self.REFUSAL, then="e: file:///app/src/main/java/A.kt:3:5 Unresolved reference 'x'.\n")
        self.assertIsInstance(status, subprocess.CalledProcessError)
        self.assertEqual((runs, len(waits)), (2, 1))

    def test_any_other_failure_is_not_tried_again(self):
        for message in (
            "e: file:///app/src/main/java/A.kt:3:5 Unresolved reference 'x'.\n",
            "> Received status code 404 from server: Not Found\n",
            "> Received status code 401 from server: Unauthorized\n",
        ):
            _, status, runs, waits = self.run_main(99, message)
            self.assertIsInstance(status, subprocess.CalledProcessError, message)
            self.assertEqual((runs, waits), (1, []), message)


if __name__ == "__main__":
    unittest.main()
