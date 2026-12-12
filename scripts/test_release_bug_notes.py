"""Regression tests for selecting and describing GitHub Release changes."""

import re
import unittest
from unittest.mock import patch

from release_bug_notes import build_release_body, previous_tag


class PreviousTagTests(unittest.TestCase):
    """Check the intersection of earlier releases and reachable Git tags."""

    def test_latest_published_ancestor_wins_over_higher_version(self) -> None:
        newest_first = ["v2.1.0", "v1.9.1", "v2.0.0"]
        with patch(
            "release_bug_notes.subprocess.check_output",
            return_value="v2.2.0\nv2.0.0\nv1.9.1\n",
        ):
            self.assertEqual(previous_tag("HEAD", newest_first), "v1.9.1")

    def test_skips_unpublished_and_unreachable_tags(self) -> None:
        revision = "refs/tags/v1.2.0"
        reachable = "v1.2.0\nv1.1.12\nv1.1.10\nv1.1.9\n"
        earlier_releases = ["v1.1.11", "v1.1.10", "v1.1.9"]
        with patch(
            "release_bug_notes.subprocess.check_output", return_value=reachable
        ) as git:
            selected = previous_tag(revision, earlier_releases)

        self.assertEqual(selected, "v1.1.10")
        git.assert_called_once_with(["git", "tag", "--merged", revision], text=True)

    def test_no_reachable_earlier_release_returns_empty_string(self) -> None:
        with patch(
            "release_bug_notes.subprocess.check_output", return_value="v1.2.0\n"
        ):
            self.assertEqual(previous_tag("refs/tags/v1.2.0", ["v1.1.0"]), "")


class ReleaseNotesTests(unittest.TestCase):
    """Check how feat and fix commits are presented alongside existing notes."""

    def test_no_space_after_colon_does_not_hide_a_change(self) -> None:
        body = build_release_body(
            "",
            [
                "feat(tags):maintain persistence of selected tags",
                "FIX(player)!:恢复播放队列",
                "feat：支持组合筛选",
            ],
        )
        features, fixes = body.split("## Bug 修复")
        self.assertIn("maintain persistence of selected tags", features)
        self.assertIn("支持组合筛选", features)
        self.assertIn("恢复播放队列", fixes)

    def test_plain_titles_and_other_changes_are_not_lost(self) -> None:
        subjects = [
            "Add dual-source search",
            "新增播放历史",
            "Fix playback after reconnecting",
            "修复字幕闪烁",
            "perf: reduce playback checkpoint overhead",
            "Polish work grids",
            "Release v1.5.3",
            "Merge remote-tracking branch 'origin/main'",
        ]
        body = build_release_body("", subjects)
        features, rest = body.split("## Bug 修复")
        fixes, other = rest.split("## 其他更新")
        self.assertIn("Add dual-source search", features)
        self.assertIn("新增播放历史", features)
        self.assertIn("Fix playback after reconnecting", fixes)
        self.assertIn("修复字幕闪烁", fixes)
        self.assertIn("reduce playback checkpoint overhead", other)
        self.assertIn("Polish work grids", other)
        self.assertNotIn("Release v1.5.3", body)
        self.assertNotIn("Merge remote-tracking", body)
        self.assertEqual(build_release_body(body, subjects), body)

    def test_empty_manual_headings_are_filled(self) -> None:
        original = "## 新增功能\n\n## Bug 修复\n\n## 说明\n\n支持覆盖安装。"
        subjects = ["feat: add playlists", "fix: restore playback"]
        updated = build_release_body(original, subjects)
        self.assertEqual(updated.count("## 新增功能"), 1)
        self.assertEqual(updated.count("## Bug 修复"), 1)
        self.assertIn("add playlists", updated)
        self.assertIn("restore playback", updated)
        self.assertIn("## 说明\n\n支持覆盖安装。", updated)
        self.assertEqual(build_release_body(updated, subjects), updated)

    def test_comment_and_compare_link_do_not_count_as_handwritten_notes(self) -> None:
        footer = "<!-- fill in later -->\r\n\r\n**Full Changelog**: v1...v2"
        original = "## 新功能\r\n\r\n" + footer
        updated = build_release_body(original, ["feat: add playlists"])
        self.assertIn("add playlists", updated)
        self.assertIn(footer, updated)
        self.assertEqual(build_release_body(updated, ["feat: add playlists"]), updated)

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

        features, rest = body.split("## Bug 修复")
        fixes, other = rest.split("## 其他更新")
        self.assertIn("## 新增功能", features)
        self.assertIn("- add playlists", features)
        self.assertIn("- **ui** · scroll long titles", features)
        self.assertIn("- **不兼容变更** · redesign library", features)
        self.assertIn("- **不兼容变更** · **player** · support sleep timer", features)
        self.assertIn("- restore playback", fixes)
        self.assertIn("- **ui** · keep the slider visible", fixes)
        self.assertIn("- **不兼容变更** · correct saved settings", fixes)
        self.assertIn("- **不兼容变更** · **player** · recover the queue", fixes)
        for subject in subjects[8:10]:
            self.assertNotIn(subject, features + fixes)
            self.assertIn(subject, other)
        self.assertNotIn("Release v1.2.0", body)

    def test_squashed_changes_are_listed_once_without_commit_metadata(self) -> None:
        messages = [
            (
                "feat: add playlists\n\n- feat: add playlists\n* fix(ui):stop flicker\n"
                "Fixes: #123\nCo-authored-by: User <user@example.com>\n[skip ci]"
            ),
            "fix(ui): stop flicker",
        ]
        body = build_release_body("", messages)
        features, fixes = body.split("## Bug 修复")
        self.assertEqual(features.count("add playlists"), 1)
        self.assertEqual(fixes.count("stop flicker"), 1)
        self.assertNotIn("## 其他更新", body)
        self.assertNotIn("#123", body)
        self.assertNotIn("example.com", body)
        self.assertNotIn("[skip ci]", body)

    def test_squashed_optimization_is_included(self) -> None:
        body = build_release_body("", ["feat: add search\n\n* perf: speed up search"])
        self.assertIn("## 其他更新\n\n- perf: speed up search", body)

    def test_refresh_removes_obsolete_other_changes(self) -> None:
        body = build_release_body("安装说明", ["perf: speed up playback"])
        updated = build_release_body(body, ["feat: add playlists"])
        self.assertNotIn("## 其他更新", updated)
        self.assertNotIn("speed up playback", updated)
        self.assertIn("安装说明", updated)
        self.assertEqual(build_release_body(updated, ["feat: add playlists"]), updated)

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

    def test_handwritten_new_feature_section_is_preserved_while_adding_bug_fixes(
        self,
    ) -> None:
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
        self.assertIn("本次未识别到新增功能。", visible_body)
        self.assertIn("## Bug 修复", visible_body)
        self.assertIn("本次未识别到问题修复。", visible_body)
        self.assertIn("## 其他更新\n\n- chore: bump dependencies", visible_body)

    def test_handwritten_fix_section_is_preserved_verbatim_when_both_manual(
        self,
    ) -> None:
        original = (
            "## 新增功能\n\n- 新增歌单。\n\n## Bug 修复\n\n- 修复播放器控件的抖动问题。"
        )

        updated = build_release_body(
            original, ["feat: add playlists", "fix: keep controls steady"]
        )

        self.assertEqual(updated, original)

    def test_upgrading_existing_release_with_only_managed_fixes_inserts_features(
        self,
    ) -> None:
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
        self.assertIn("- new playlist", updated)
        self.assertNotIn("old entry", updated)
        self.assertIn("- corrected entry", updated)
        self.assertIn("**Full Changelog**: v1...v2", updated)
        self.assertLess(updated.index("## 新增功能"), updated.index("## Bug 修复"))
        self.assertEqual(
            build_release_body(updated, ["feat: new playlist", "fix: corrected entry"]),
            updated,
        )


if __name__ == "__main__":
    unittest.main()
