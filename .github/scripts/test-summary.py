#!/usr/bin/env python3
# Writes the results of the JUnit XML reports in a directory to the job summary of a
# GitHub Actions run, one row per test class. Outside GitHub Actions it prints to stdout.
# Exits 1 when the directory holds no report or no test was run, so a job that silently
# stops running its tests does not stay green.
# Usage: test-summary.py <title> <directory with TEST-*.xml files>
import glob
import os
import sys
import xml.etree.ElementTree as ET

title, directory = sys.argv[1], sys.argv[2]

rows = []
total = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0, "time": 0.0}
for report in sorted(glob.glob(os.path.join(directory, "TEST-*.xml"))):
    suite = ET.parse(report).getroot()
    row = {
        "tests": int(suite.get("tests", 0)),
        "failures": int(suite.get("failures", 0)),
        "errors": int(suite.get("errors", 0)),
        "skipped": int(suite.get("skipped", 0)),
        "time": float(suite.get("time", 0)),
    }
    for key in total:
        total[key] += row[key]
    rows.append((suite.get("name", report).rsplit(".", 1)[-1], row))


def line(name, row):
    passed = row["tests"] - row["failures"] - row["errors"] - row["skipped"]
    return (
        f"| {name} | {row['tests']} | {passed} | {row['failures']} | {row['errors']} "
        f"| {row['skipped']} | {row['time']:.1f} |"
    )


out = [f"### {title}", ""]
if rows:
    out += ["| Test class | Tests | Passed | Failed | Errors | Skipped | Time, s |", "|---|--:|--:|--:|--:|--:|--:|"]
    out += [line(name, row) for name, row in rows]
    out.append(line("**Total**", total))
else:
    out.append(f"No test reports found in `{directory}`.")

summary = os.environ.get("GITHUB_STEP_SUMMARY")
with open(summary, "a", encoding="utf-8") if summary else sys.stdout as target:
    target.write("\n".join(out) + "\n\n")

sys.exit(0 if total["tests"] > 0 else 1)
