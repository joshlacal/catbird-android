#!/usr/bin/env python3
"""Check the .tsv files exported alongside Compose fixture screenshots."""
import argparse
import csv
import itertools
import pathlib
import sys
from dataclasses import dataclass


@dataclass(frozen=True)
class Target:
    node_id: str
    ancestors: tuple[str, ...]
    label: str
    role: str
    x: float
    y: float
    right: float
    bottom: float
    tolerance: float
    clipped: bool

    @property
    def width(self):
        return self.right - self.x

    @property
    def height(self):
        return self.bottom - self.y


def primary_action(target):
    # Feed actions can announce a count after a comma. Use exact labels so a
    # post whose body contains the word "reply" never becomes a toolbar action.
    label = target.label.lower().partition(",")[0].strip()
    if target.role == "Tab" and label in {"home", "search", "chats", "notifications", "profile"}:
        return True
    if label.startswith("react with "):
        return True
    return label in {
        "reply", "repost", "like", "unlike", "quote", "quote post", "bookmark",
        "remove bookmark", "share", "compose", "new post", "send", "send message",
        "attach", "add attachment", "attach media", "add media", "add emoji", "add reaction",
    }


def read_targets(path):
    with path.open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            if row["placed"] != "true" or row["enabled"] != "true":
                continue
            target = Target(
                row["id"], tuple(row["ancestors"].split("/")), row["label"] or row["tag"],
                row["role"], *(float(row[key]) for key in ("x", "y", "right", "bottom")),
                0.51 / float(row["density"]), row["clipped"] == "true",
            )
            if target.width > 0 and target.height > 0:
                yield target


def neighboring_gap(a, b):
    if a.node_id in b.ancestors or b.node_id in a.ancestors:
        return None
    # Compare horizontal siblings with at least half their height in common.
    shared_height = min(a.bottom, b.bottom) - max(a.y, b.y)
    if shared_height >= min(a.height, b.height) / 2:
        return "horizontal", max(a.x - b.right, b.x - a.right)
    shared_width = min(a.right, b.right) - max(a.x, b.x)
    if shared_width >= min(a.width, b.width) / 2:
        return "vertical", max(a.y - b.bottom, b.y - a.bottom)
    return None


def audit(path, output):
    targets = list(read_targets(path))
    findings = []
    clipped_small = 0
    for target in targets:
        if min(target.width, target.height) < 48 - target.tolerance:
            if target.clipped:
                clipped_small += 1
            else:
                findings.append(("target", target.label or target.role, "", round(target.width, 2), round(target.height, 2)))
    controls = [target for target in targets if not target.clipped and primary_action(target)]
    pairs = 0
    for a, b in itertools.combinations(controls, 2):
        neighbor = neighboring_gap(a, b)
        if neighbor is not None:
            axis, gap = neighbor
            pairs += 1
            if gap < 8 - max(a.tolerance, b.tolerance):
                findings.append(("gap", a.label, b.label, round(gap, 2), axis))
    output.writerow([path, "summary", "visible targets", len(targets), "primary pairs", pairs, "clipped small", clipped_small])
    for finding in findings:
        output.writerow([path, *finding])
    return len(findings)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paths", nargs="+", type=pathlib.Path, help="capture TSVs or their parent directories")
    args = parser.parse_args()
    files = sorted({p for arg in args.paths for p in (arg.rglob("*.tsv") if arg.is_dir() else [arg])})
    if not files:
        parser.error("No captured touch target tables found")
    output = csv.writer(sys.stdout, delimiter="\t", lineterminator="\n")
    counts = [audit(path, output) for path in files]
    return int(any(counts))


if __name__ == "__main__":
    sys.exit(main())
