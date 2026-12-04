"""Regression tests for extracting constant Kotlin patterns for ICU."""

import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path
from types import ModuleType
from typing import Final

SCRIPT: Final = Path(__file__).with_name("check-icu-regex.py")
SPEC: Final = importlib.util.spec_from_file_location("check_icu_regex", SCRIPT)
if SPEC is None or SPEC.loader is None:
    raise ImportError(f"Cannot load the ICU checker from {SCRIPT}")
CHECKER: ModuleType = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = CHECKER
SPEC.loader.exec_module(CHECKER)


class KotlinPatternTests(unittest.TestCase):
    """Check which Kotlin source expressions are passed on to ICU."""

    def setUp(self) -> None:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.source = Path(directory.name) / "Patterns.kt"

    def test_direct_reference_decodes_ordinary_constant(self) -> None:
        self.source.write_text(
            r'private const val CLOCK = "\\d{2}:\\d{2}"' "\n"
            "val clock = Regex(CLOCK, RegexOption.IGNORE_CASE)\n",
            encoding="utf-8",
        )
        self.assertEqual(CHECKER.patterns(self.source), [(2, r"\d{2}:\d{2}", 2)])

    def test_raw_pattern_expands_constants_and_preserves_backslashes(self) -> None:
        self.source.write_text(
            r'const val DIGITS = """\d+"""' "\n"
            r'const val WRAPPED = """\[${DIGITS}\]"""' "\n"
            r'val pattern = Regex("""^$WRAPPED\s+$DIGITS$""")' "\n",
            encoding="utf-8",
        )
        self.assertEqual(CHECKER.patterns(self.source), [(3, r"^\[\d+\]\s+\d+$", 0)])

    def test_runtime_values_and_expressions_are_rejected(self) -> None:
        for source in (
            'val runtime = "x"\nval pattern = Regex(runtime)',
            'val pattern = Regex("""${loadPattern()}""")',
            'const val BASE = "x"\nval pattern = Regex(BASE + "y")',
        ):
            with self.subTest(source=source):
                self.source.write_text(source, encoding="utf-8")
                with self.assertRaises(CHECKER.CheckError):
                    CHECKER.patterns(self.source)

    def test_concatenated_initializer_cannot_supply_a_partial_pattern(self) -> None:
        for argument in ("PATTERN", '"^$PATTERN$"'):
            with self.subTest(argument=argument):
                self.source.write_text(
                    'const val PATTERN = "a" + "b"\n'
                    f"val pattern = Regex({argument})\n",
                    encoding="utf-8",
                )
                with self.assertRaises(CHECKER.CheckError):
                    CHECKER.patterns(self.source)


if __name__ == "__main__":
    unittest.main()
