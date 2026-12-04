"""Regression tests for the 新增功能 and Bug 修复 sections of GitHub Releases."""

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


class ReleaseNotesTests(unittest.TestCase):
    """Check how feat and fix commits are presented alongside existing notes."""

    def test_feat_and_fix_commit_subjects_appear_in_separate_sections(self) -> None:
        subjects = [
            "feat: add playlists",
            "feat(ui): scroll long titles",
            "feat!: redesign library",
            "feat(player)!: support sleep timer",
            "fix: restore playback",
            "fix(ui): keep the slider visible",
            "fix!: correct saved settings",
            "fix(player)!: recover the queue",
            "docs: explain fix: and feat: in a commit message",
            "chore(git): merge branch",
            "Release v1.2.0",
        ]

        body = build_release_body("", subjects)

        self.assertIn("## 新增功能", body)
        self.assertIn("## Bug 修复", body)
        self.assertLess(body.index("## 新增功能"), body.index("## Bug 修复"))

        for subject in subjects[:8]:
            with self.subTest(subject=subject):
                self.assertIn(f"- {subject}", body)
        for subject in subjects[8:]:
            with self.subTest(subject=subject):
                self.assertNotIn(subject, body)

    def test_repeated_run_preserves_release_text_and_adds_sections_once(self) -> None:
        original = "## 说明\n\n支持覆盖安装。\n\n**Full Changelog**: v1...v2"
        subjects = ["feat(library): add playlists", "fix: restore playback"]
        updated = build_release_body(original, subjects)

        self.assertIn(original, updated)
        self.assertEqual(updated.count("## 新增功能"), 1)
        self.assertEqual(updated.count("## Bug 修复"), 1)
        self.assertEqual(updated.count("add playlists"), 1)
        self.assertEqual(updated.count("restore playback"), 1)
        self.assertEqual(build_release_body(updated, subjects), updated)

    def test_handwritten_new_feature_section_is_preserved_while_adding_bug_fixes(self) -> None:
        original = "## 新功能\n\n支持定时停止播放。\n\n**Full Changelog**: v1...v2"
        subjects = ["feat(player): add a timer", "fix: restore playback"]
        updated = build_release_body(original, subjects)

        self.assertIn(original, updated)
        self.assertNotIn("## 新增功能", updated)
        self.assertNotIn("add a timer", updated)
        self.assertEqual(updated.count("## Bug 修复"), 1)
        self.assertIn("restore playback", updated)
        self.assertEqual(build_release_body(updated, subjects), updated)

    def test_empty_feat_or_fix_commits_produce_explicit_messages(self) -> None:
        body = build_release_body("", ["chore: bump dependencies"])
        visible_body = re.sub(r"<!--.*?-->", "", body, flags=re.DOTALL)

        self.assertIn("## 新增功能", visible_body)
        self.assertIn("feat", visible_body.lower())
        self.assertIn("## Bug 修复", visible_body)
        self.assertIn("fix", visible_body.lower())
        self.assertNotIn("bump dependencies", visible_body)

    def test_handwritten_fix_section_is_preserved_verbatim_when_both_manual(self) -> None:
        original = "## 新增功能\n\n- 新增歌单。\n\n## Bug 修复\n\n- 修复播放器控件的抖动问题。"

        updated = build_release_body(
            original, ["feat: add playlists", "fix: keep controls steady"]
        )

        self.assertEqual(updated, original)

    def test_upgrading_existing_release_with_only_managed_fixes_inserts_features(self) -> None:
        legacy = (
            "<!-- otoha:bug-fixes:start -->\n"
            "## Bug 修复\n\n"
            "- fix: old entry\n"
            "<!-- otoha:bug-fixes:end -->\n\n"
            "**Full Changelog**: v1...v2"
        )
        updated = build_release_body(
            legacy, ["feat: new playlist", "fix: corrected entry"]
        )

        self.assertIn("## 新增功能", updated)
        self.assertIn("- feat: new playlist", updated)
        self.assertNotIn("old entry", updated)
        self.assertIn("- fix: corrected entry", updated)
        self.assertIn("**Full Changelog**: v1...v2", updated)
        self.assertLess(updated.index("## 新增功能"), updated.index("## Bug 修复"))
        self.assertEqual(
            build_release_body(updated, ["feat: new playlist", "fix: corrected entry"]),
            updated,
        )


if __name__ == "__main__":
    unittest.main()
