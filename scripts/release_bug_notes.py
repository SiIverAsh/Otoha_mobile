"""Select a release comparison tag and render its fix commits as Markdown."""

import argparse
import re
import subprocess
import sys
from typing import Final

HEADING: Final = "## Bug 修复"
START: Final = "<!-- otoha:bug-fixes:start -->"
END: Final = "<!-- otoha:bug-fixes:end -->"
FIX_SUBJECT: Final = re.compile(r"^fix(?:\([^()]+\))?!?:[ \t]+\S")
MANUAL_HEADING: Final = re.compile(r"^##[ \t]+Bug 修复[ \t]*\r?$", re.MULTILINE)
MANAGED_SECTION: Final = re.compile(
    rf"^{re.escape(START)}\r?\n.*?^{re.escape(END)}(?=\r?$)",
    re.MULTILINE | re.DOTALL,
)


def build_release_body(existing_body: str, subjects: list[str]) -> str:
    """Update the managed section while preserving manually written notes."""
    managed = MANAGED_SECTION.search(existing_body)
    if not managed and MANUAL_HEADING.search(existing_body):
        return existing_body

    fixes = [f"- {subject}" for subject in subjects if FIX_SUBJECT.match(subject)]
    lines = fixes or ["此版本没有标记为 `fix` 的提交。"]
    section = "\n".join([START, HEADING, "", *lines, END])
    if managed:
        return MANAGED_SECTION.sub(lambda _: section, existing_body, count=1)
    return section + ("\n\n" + existing_body if existing_body else "\n")


def previous_tag(revision: str, published_tags: set[str]) -> str:
    """Return the highest versioned, reachable prior release tag, if any."""
    reachable = subprocess.check_output(
        ["git", "tag", "--merged", revision, "--sort=-version:refname"], text=True
    )
    return next((tag for tag in reachable.splitlines() if tag in published_tags), "")


def main() -> None:
    """Read tags or Markdown from stdin and write the selected result."""
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("previous-tag").add_argument("revision")
    render = commands.add_parser("render")
    render.add_argument("revision")
    render.add_argument("previous_tag")
    args = parser.parse_args()

    if args.command == "previous-tag":
        print(previous_tag(args.revision, set(sys.stdin.read().splitlines())))
        return

    revisions = [args.revision]
    if args.previous_tag:
        revisions.append(f"^refs/tags/{args.previous_tag}")
    subjects = subprocess.check_output(
        ["git", "log", "--format=%s", *revisions, "--"], text=True
    ).splitlines()
    existing = sys.stdin.buffer.read().decode("utf-8")
    sys.stdout.write(build_release_body(existing, subjects))


if __name__ == "__main__":
    main()
