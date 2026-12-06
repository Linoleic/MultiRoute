import pathlib
import tempfile
import unittest

from validate_xposed_docs import validate_xposed_docs


class ValidateXposedDocsTest(unittest.TestCase):
    def test_repo_xposed_docs_are_valid(self) -> None:
        docs_dir = pathlib.Path(__file__).resolve().parents[2] / "xposed-repo"
        self.assertEqual([], validate_xposed_docs(docs_dir))

    def test_rejects_relative_markdown_and_badge_links(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "SUMMARY").write_text("Short summary\n", encoding="utf-8")
            (root / "README.md").write_text(
                "[![Badge](badge.svg)](LICENSE)\nSee [EN](README_EN.md) and [ok](https://example.com).\n",
                encoding="utf-8",
            )
            errors = validate_xposed_docs(root)
            self.assertEqual(1, len(errors))
            self.assertIn("LICENSE", errors[0])
            self.assertIn("README_EN.md", errors[0])
            self.assertIn("badge.svg", errors[0])

    def test_rejects_empty_too_many_lines_or_oversized_summary(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            (root / "README.md").write_text("[ok](https://example.com)\n", encoding="utf-8")

            (root / "SUMMARY").write_text("   \n", encoding="utf-8")
            self.assertTrue(any("empty" in e for e in validate_xposed_docs(root)))

            (root / "SUMMARY").write_text("1\n2\n3\n4\n5\n", encoding="utf-8")
            self.assertTrue(any("lines" in e for e in validate_xposed_docs(root)))

            (root / "SUMMARY").write_text("x" * 261, encoding="utf-8")
            self.assertTrue(any("length" in e for e in validate_xposed_docs(root)))


if __name__ == "__main__":
    unittest.main()
