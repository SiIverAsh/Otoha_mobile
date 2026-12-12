"""Select the previous published release and summarize its successor."""

import argparse
import re
import subprocess
import sys
from dataclasses import dataclass
from typing import Final


@dataclass(frozen=True)
class _Section:
    marker: str
    title: str
    empty_message: str = ""


FEATURES: Final = _Section("features", "新增功能", "本次未识别到新增功能。")
FIXES: Final = _Section("bug-fixes", "Bug 修复", "本次未识别到问题修复。")
OTHER: Final = _Section("other", "其他更新")
CONVENTIONAL: Final = re.compile(
    r"^(?P<kind>feat|feature|fix|bugfix|hotfix|perf|refactor|docs|ci|test|build|chore|style|revert)"
    r"(?:\((?P<scope>[^()]+)\))?(?P<breaking>!)?"
    r"[:：]\s*(?P<description>\S.*)$",
    re.IGNORECASE,
)
FEATURE_TITLE: Final = re.compile(
    r"^(?:(?:add|introduce|implement|support|enable)\b|新增|添加|增加|支持)",
    re.IGNORECASE,
)
FIX_TITLE: Final = re.compile(
    r"^(?:(?:fix|fixes|fixed|resolve|resolved)\b|修复|修正|解决)", re.IGNORECASE
)
AUTOMATED_TITLE: Final = re.compile(
    r"^(?:Release v\d+\.\d+\.\d+$|Merge (?:pull request|branch|remote-tracking branch) )"
)


def _conventional_change(match: re.Match[str]) -> tuple[_Section, str]:
    kind = match["kind"].lower()
    if kind in {"feat", "feature"}:
        section = FEATURES
    elif kind in {"fix", "bugfix", "hotfix"}:
        section = FIXES
    else:
        return OTHER, match[0]

    description = match["description"]
    if match["scope"]:
        description = f"**{match['scope']}** · {description}"
    if match["breaking"]:
        description = f"**不兼容变更** · {description}"
    return section, description


def _classify(title: str) -> tuple[_Section, str]:
    if match := CONVENTIONAL.fullmatch(title):
        return _conventional_change(match)
    if FEATURE_TITLE.match(title):
        return FEATURES, title
    if FIX_TITLE.match(title):
        return FIXES, title
    return OTHER, title


def _collect_changes(messages: list[str]) -> dict[_Section, list[str]]:
    changes: dict[_Section, list[str]] = {FEATURES: [], FIXES: [], OTHER: []}
    for message in messages:
        title, _, body = message.strip().partition("\n")
        if title and not AUTOMATED_TITLE.match(title):
            section, description = _classify(title)
            changes[section].append(description)

        # Squash commits can list several changes. Keep prose and Git
        # trailers (including author email addresses) out of the notes.
        for line in body.splitlines():
            item = line.strip().removeprefix("- ").removeprefix("* ")
            if match := CONVENTIONAL.fullmatch(item):
                section, description = _conventional_change(match)
                changes[section].append(description)
    return changes


def _update_section(
    body: str, section: _Section, changes: list[str], insert_at: int
) -> str:
    start = f"<!-- otoha:{section.marker}:start -->"
    end = f"<!-- otoha:{section.marker}:end -->"
    heading = f"## {section.title}"
    items = "\n".join(f"- {item}" for item in dict.fromkeys(changes))
    contents = items or section.empty_message
    block = f"{start}\n{heading}\n\n{contents}\n{end}" if contents else ""

    managed = re.search(
        rf"^{start}\r?\n.*?^{end}(?=\r?$)", body, re.MULTILINE | re.DOTALL
    )
    if managed:
        return body[: managed.start()] + block + body[managed.end() :]

    titles = "新增功能|新功能" if section == FEATURES else section.title
    manual = re.search(rf"^##[ \t]+(?:{titles})[ \t]*(?=\r?$)", body, re.MULTILINE)
    if manual:
        rest = re.sub(r"<!--.*?-->", "", body[manual.end() :], flags=re.DOTALL)
        rest = rest.lstrip()
        if not block or (
            rest and not rest.startswith(("# ", "## ", "**Full Changelog**"))
        ):
            return body
        return body[: manual.start()] + block + body[manual.end() :]

    if not block:
        return body
    if insert_at:
        return body[:insert_at] + "\n\n" + block + body[insert_at:]
    return block + ("\n\n" + body if body else "\n")


def build_release_body(existing_body: str, messages: list[str]) -> str:
    """Refresh automatic sections without replacing handwritten notes."""
    body = existing_body
    insert_at = 0
    for section, changes in _collect_changes(messages).items():
        body = _update_section(body, section, changes, insert_at)
        end = f"<!-- otoha:{section.marker}:end -->"
        position = body.find(end)
        if position >= 0:
            insert_at = position + len(end)
    return body


def previous_tag(revision: str, published_tags: list[str]) -> str:
    """Pick the first reachable tag in newest-first publication order."""
    reachable = subprocess.check_output(["git", "tag", "--merged", revision], text=True)
    ancestors = set(reachable.splitlines())
    return next((tag for tag in published_tags if tag in ancestors), "")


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
        print(previous_tag(args.revision, sys.stdin.read().splitlines()))
        return

    revisions = [args.revision]
    if args.previous_tag:
        revisions.append(f"^refs/tags/{args.previous_tag}")
    messages = subprocess.check_output(
        ["git", "log", "-z", "--format=%B", *revisions, "--"], text=True
    ).split("\0")
    existing = sys.stdin.buffer.read().decode("utf-8")
    sys.stdout.write(build_release_body(existing, messages))


if __name__ == "__main__":
    main()
