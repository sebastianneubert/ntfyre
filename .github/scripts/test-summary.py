"""Writes the JUnit results under a folder as tables into the summary of a GitHub Actions job.

usage: test-summary.py TITLE FOLDER. Fails if there is not a single test: that would look like success.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ElementTree

title, folder = sys.argv[1], sys.argv[2]
rows, failures, total = [], [], [0, 0, 0]
suites = []
for path in sorted(glob.glob(f"{folder}/**/TEST-*.xml", recursive=True)):
    root = ElementTree.parse(path).getroot()
    # Unit tests give one suite per file; the emulator wraps one per class in a <testsuites>.
    suites += [root] if root.tag == "testsuite" else root.findall("testsuite")
for suite in suites:
    cases = suite.findall("testcase")
    failed = skipped = 0
    for case in cases:
        problem = case.find("failure")
        if problem is None:
            problem = case.find("error")
        name = f"{case.get('classname', '').rsplit('.', 1)[-1]}.{case.get('name')}"
        if problem is not None:
            failed += 1
            text = (problem.get("message") or problem.text or "").strip()
            failures.append((name, "\n".join(text.splitlines()[:10])))
        elif case.find("skipped") is not None:
            skipped += 1
    passed = len(cases) - failed - skipped
    total = [total[0] + passed, total[1] + failed, total[2] + skipped]
    icon = "❌" if failed else "✅"
    rows.append(f"| {icon} {suite.get('name', '').rsplit('.', 1)[-1]} | {passed} | {failed} | {skipped} | {float(suite.get('time', 0)):.1f} s |")

lines = [f"## {title}", "", f"**{total[0]} passed, {total[1]} failed, {total[2]} skipped**", ""]
if rows:
    lines += ["| Class | Passed | Failed | Skipped | Time |", "|---|--:|--:|--:|--:|", *rows]
for name, text in failures:
    lines += ["", f"### ❌ {name}", "````", text, "````"]
report = "\n".join(lines) + "\n"
print(report)
if target := os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(target, "a", encoding="utf-8") as summary:
        summary.write(report)
if not sum(total):
    sys.exit("no test ran")
