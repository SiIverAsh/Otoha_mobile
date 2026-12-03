"""Regression tests for the Bug 修复 section of GitHub Releases."""

import re
import unittest
from unittest.mock import patch

from release_bug_notes import build_release_body, previous_tag


class PreviousTagTests(unittest.TestCase):
    """Check the intersection of earlier releases and reachable Git tags."""

    def test_highest_reachable_earlier_release_is_selected(self) -> None:
        revision = "refs/tags/v1.2.0"
        reachable = "v1.2.0\nv1.1.12\nv1.1.10\nv1.1.9\n"
        earlier_releases = {"v1.1.11", "v1.1.10", "v1.1.9"}
        with patch(
            "release_bug_notes.subprocess.check_output", return_value=reachable
        ) as git:
            selected = previous_tag(revision, earlier_releases)

        self.assertEqual(selected, "v1.1.10")
        git.assert_called_once_with(
            ["git", "tag", "--merged", revision, "--sort=-version:refname"], text=True
        )

    def test_no_reachable_earlier_release_returns_empty_string(self) -> None:
        with patch(
            "release_bug_notes.subprocess.check_output", return_value="v1.2.0\n"
        ):
            self.assertEqual(previous_tag("refs/tags/v1.2.0", {"v1.1.0"}), "")


class ReleaseBugNotesTests(unittest.TestCase):
    """Check how fix commits are presented alongside existing notes."""

    def test_only_fix_commit_subjects_appear(self) -> None:
        subjects = [
            "fix: restore playback",
            "fix(ui): keep the slider visible",
            "fix!: correct saved settings",
            "fix(player)!: recover the queue",
            "feat(ui): scroll long titles",
            "docs: explain fix: in a commit message",
            "Release v1.2.0",
        ]

        body = build_release_body("", subjects)

        self.assertIn("## Bug 修复", body)
        for subject in subjects[:4]:
            with self.subTest(subject=subject):
                self.assertIn(subject.split(": ", 1)[1], body)
        for subject in subjects[4:]:
            with self.subTest(subject=subject):
                self.assertNotIn(subject.split(": ", 1)[-1], body)

    def test_repeated_run_preserves_release_text_and_adds_section_once(self) -> None:
        original = "## 新功能\n\n支持定时停止播放。\n\n**Full Changelog**: v1...v2"
        subjects = ["fix: restore playback"]
        updated = build_release_body(original, subjects)

        self.assertIn(original, updated)
        self.assertEqual(updated.count("## Bug 修复"), 1)
        self.assertEqual(updated.count("restore playback"), 1)
        self.assertEqual(build_release_body(updated, subjects), updated)

    def test_no_fix_commits_produce_an_explicit_message(self) -> None:
        for subjects in ([], ["feat(player): add a timer"]):
            with self.subTest(subjects=subjects):
                body = build_release_body("", subjects)
                visible_body = re.sub(r"<!--.*?-->", "", body, flags=re.DOTALL)

                self.assertIn("## Bug 修复", visible_body)
                self.assertIn("fix", visible_body.lower())
                self.assertNotIn("add a timer", visible_body)

    def test_handwritten_fix_section_is_preserved_verbatim(self) -> None:
        original = "## Bug 修复\n\n- 修复播放器控件的抖动问题。\n\n## 致谢\n\n感谢测试。"

        updated = build_release_body(original, ["fix: keep controls steady"])

        self.assertEqual(updated, original)

    def test_updated_fix_list_replaces_only_the_generated_section(self) -> None:
        original = "**Full Changelog**: v1...v2"
        previous = build_release_body(original, ["fix: old entry"])

        updated = build_release_body(previous, ["fix: corrected entry"])

        self.assertNotIn("old entry", updated)
        self.assertIn("corrected entry", updated)
        self.assertIn(original, updated)
        self.assertEqual(updated.count("## Bug 修复"), 1)


if __name__ == "__main__":
    unittest.main()
