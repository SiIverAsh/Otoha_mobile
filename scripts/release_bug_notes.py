"""Select a release comparison tag and render its feat and fix commits as Markdown."""

import argparse
import re
import subprocess
import sys
from typing import Final

FEAT_HEADING: Final = "## 新增功能"
FEAT_START: Final = "<!-- otoha:features:start -->"
FEAT_END: Final = "<!-- otoha:features:end -->"
FEAT_SUBJECT: Final = re.compile(r"^feat(?:\([^()]+\))?!?:[ \t]+\S")
MANUAL_FEAT_HEADING: Final = re.compile(r"^##[ \t]+(?:新增功能|新功能)[ \t]*\r?$", re.MULTILINE)
MANAGED_FEAT_SECTION: Final = re.compile(
    rf"^{re.escape(FEAT_START)}\r?\n.*?^{re.escape(FEAT_END)}(?=\r?$)",
    re.MULTILINE | re.DOTALL,
)

HEADING: Final = "## Bug 修复"
START: Final = "<!-- otoha:bug-fixes:start -->"
END: Final = "<!-- otoha:bug-fixes:end -->"
FIX_SUBJECT: Final = re.compile(r"^fix(?:\([^()]+\))?!?:[ \t]+\S")
MANUAL_HEADING: Final = re.compile(r"^##[ \t]+Bug 修复[ \t]*\r?$", re.MULTILINE)
MANAGED_SECTION: Final = re.compile(
    rf"^{re.escape(START)}\r?\n.*?^{re.escape(END)}(?=\r?$)",
    re.MULTILINE | re.DOTALL,
)


def _render_section(
    start: str,
    end: str,
    heading: str,
    items: list[str],
    empty_message: str,
) -> str:
    lines = items or [empty_message]
    return "\n".join([start, heading, "", *lines, end])


def build_release_body(existing_body: str, subjects: list[str]) -> str:
    """Update the managed feat and fix sections while preserving manually written notes."""
    feats = [f"- {subject}" for subject in subjects if FEAT_SUBJECT.match(subject)]
    fixes = [f"- {subject}" for subject in subjects if FIX_SUBJECT.match(subject)]

    feat_section = _render_section(
        FEAT_START,
        FEAT_END,
        FEAT_HEADING,
        feats,
        "此版本没有标记为 `feat` 的提交。",
    )
    fix_section = _render_section(
        START,
        END,
        HEADING,
        fixes,
        "此版本没有标记为 `fix` 的提交。",
    )

    body = existing_body
    managed_feat = MANAGED_FEAT_SECTION.search(body)
    manual_feat = not managed_feat and bool(MANUAL_FEAT_HEADING.search(body))

    managed_fix = MANAGED_SECTION.search(body)
    manual_fix = not managed_fix and bool(MANUAL_HEADING.search(body))

    prepend_blocks: list[str] = []

    if managed_feat:
        body = MANAGED_FEAT_SECTION.sub(lambda _: feat_section, body, count=1)
    elif not manual_feat:
        prepend_blocks.append(feat_section)

    if managed_fix:
        body = MANAGED_SECTION.sub(lambda _: fix_section, body, count=1)
    elif not manual_fix:
        if MANAGED_FEAT_SECTION.search(body):
            body = MANAGED_FEAT_SECTION.sub(
                lambda m: m.group(0) + "\n\n" + fix_section, body, count=1
            )
        else:
            prepend_blocks.append(fix_section)

    if prepend_blocks:
        prefix = "\n\n".join(prepend_blocks)
        body = prefix + ("\n\n" + body if body else "\n")

    return body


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
