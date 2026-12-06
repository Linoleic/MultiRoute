"""Validate Xposed-Modules-Repo SUMMARY and README.md files before syncing."""

from __future__ import annotations

import pathlib
import re
import sys

MAX_SUMMARY_LINES = 4
MAX_SUMMARY_CHARS = 260

_MD_LINK_RE = re.compile(r"\[(?:[^\[\]]|\[[^\]]*\])*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
_HTML_ATTR_RE = re.compile(r"""(?:href|src)\s*=\s*["']([^"']+)["']""", re.IGNORECASE)


def _extract_links(markdown: str) -> list[str]:
    targets = _MD_LINK_RE.findall(markdown)
    # Also catch nested badge image URLs like [![alt](img)](link)
    targets.extend(re.findall(r"!\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)", markdown))
    targets.extend(_HTML_ATTR_RE.findall(markdown))
    return targets


def validate_xposed_docs(docs_dir: pathlib.Path) -> list[str]:
    errors: list[str] = []
    summary_path = docs_dir / "SUMMARY"
    readme_path = docs_dir / "README.md"

    if not summary_path.is_file():
        errors.append(f"Missing SUMMARY file: {summary_path}")
    else:
        try:
            summary_text = summary_path.read_text(encoding="utf-8")
        except UnicodeDecodeError as exc:
            errors.append(f"SUMMARY is not valid UTF-8: {exc}")
            summary_text = ""
        stripped = summary_text.strip()
        if not stripped:
            errors.append("SUMMARY must not be empty.")
        else:
            non_empty_lines = [line for line in stripped.splitlines() if line.strip()]
            if len(non_empty_lines) > MAX_SUMMARY_LINES:
                errors.append(
                    f"SUMMARY has {len(non_empty_lines)} non-empty lines (max {MAX_SUMMARY_LINES})."
                )
            if len(stripped) > MAX_SUMMARY_CHARS:
                errors.append(
                    f"SUMMARY length is {len(stripped)} chars (max {MAX_SUMMARY_CHARS})."
                )

    if not readme_path.is_file():
        errors.append(f"Missing README.md file: {readme_path}")
    else:
        try:
            readme_text = readme_path.read_text(encoding="utf-8")
        except UnicodeDecodeError as exc:
            errors.append(f"README.md is not valid UTF-8: {exc}")
            readme_text = ""
        if not readme_text.strip():
            errors.append("README.md must not be empty.")
        else:
            bad_links = [
                url
                for url in _extract_links(readme_text)
                if not (url.startswith("https://") or url.startswith("http://"))
            ]
            if bad_links:
                errors.append(
                    "README.md contains non-absolute links (LSPosed RepoItemFragment requires https://): "
                    + ", ".join(sorted(set(bad_links)))
                )

    return errors


def main(argv: list[str]) -> int:
    target = pathlib.Path(argv[1]) if len(argv) > 1 else pathlib.Path("xposed-repo")
    errors = validate_xposed_docs(target)
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    summary_len = len((target / "SUMMARY").read_text(encoding="utf-8").strip())
    link_count = len(_extract_links((target / "README.md").read_text(encoding="utf-8")))
    print(f"OK: {target} validated (SUMMARY {summary_len} chars, {link_count} absolute links).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
