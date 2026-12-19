"""Prints Android lint's findings by severity and issue, and adds them to the job summary.

Lint itself fails the build on errors (abortOnError); this only makes warnings visible.
"""
import collections, os, sys
import xml.etree.ElementTree as ET

path = sys.argv[1]
if not os.path.exists(path):
    print(f"No lint report at {path}")
    sys.exit(0)
root = ET.parse(path).getroot()
counts = collections.Counter()
for issue in root.iter("issue"):
    counts[(issue.get("severity"), issue.get("id"))] += 1
lines = [f"- {sev} `{iid}`: {n}" for (sev, iid), n in sorted(counts.items(), key=lambda kv: (kv[0][0] != "Error", -kv[1]))]
total = sum(counts.values())
print(f"Lint: {total} findings")
print("\n".join(lines))
summary = os.environ.get("GITHUB_STEP_SUMMARY")
if summary:
    with open(summary, "a") as f:
        f.write(f"### Lint: {total} findings\n\n" + "\n".join(lines) + "\n")
