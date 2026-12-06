#!/usr/bin/env python3
"""Repository validation for FastShare CI.

Scans the files tracked by git and fails when it finds committed secrets, emoji,
the emulator host address in code, or oversized files. Standard library only; runs on Python 3.12 and later.

Usage: python scripts/ci/repo_validate.py [--root PATH]
"""

from __future__ import annotations

import argparse
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

MAX_BYTES = 5 * 1024 * 1024
KEYSTORE_SUFFIXES = (".jks", ".keystore", ".p12")

SECRET_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    ("private key header", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")),
    ("AWS access key id", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("GitHub token", re.compile(r"\b(?:ghp_|gho_|github_pat_)[A-Za-z0-9_]{20,}")),
]

# key=value in .properties with a non-empty value, e.g. storePassword=hunter2
PROPERTIES_PASSWORD = re.compile(r"(?i)^\s*[\w.-]*password\s*[=:]\s*\S")
# A quoted, non-interpolated literal assigned to a password in Gradle Kotlin DSL,
# e.g. storePassword = "hunter2". Environment lookups and variables are allowed.
KTS_PASSWORD = re.compile(r'(?i)password\w*\s*=\s*"[^"$]+"')

EMOJI = re.compile("[\U0001f300-\U0001faff\u2600-\u27bf\U0001f000-\U0001f2ff\ufe0f]")


@dataclass(frozen=True)
class Finding:
    path: str
    line: int | None
    rule: str
    detail: str

    def render(self) -> str:
        where = self.path if self.line is None else f"{self.path}:{self.line}"
        return f"{where}: {self.rule}: {self.detail}"


# Built by concatenation so this file passes its own scan.
EMULATOR_HOST = "10.0." + "2.2"
CODE_SUFFIXES = (".kt", ".kts", ".java", ".xml", ".py", ".gradle", ".toml", ".yml", ".yaml", ".sh", ".json")


def _git() -> str:
    git = shutil.which("git")
    if git is None:
        raise SystemExit("repo_validate: git not found on PATH")
    return git


def repo_root(start: Path) -> Path:
    out = subprocess.run(  # noqa: S603
        [_git(), "rev-parse", "--show-toplevel"], cwd=start, check=True, capture_output=True, text=True
    )
    return Path(out.stdout.strip())


def tracked_files(root: Path) -> list[str]:
    out = subprocess.run([_git(), "ls-files", "-z"], cwd=root, check=True, capture_output=True)  # noqa: S603
    return [p for p in out.stdout.decode("utf-8", "surrogateescape").split("\0") if p]


def scan_text(path: str, text: str) -> list[Finding]:
    findings: list[Finding] = []
    lower = path.lower()
    for lineno, line in enumerate(text.splitlines(), start=1):
        for rule, pattern in SECRET_PATTERNS:
            if pattern.search(line):
                findings.append(Finding(path, lineno, "secret", rule))
        if lower.endswith(".properties") and PROPERTIES_PASSWORD.search(line):
            findings.append(Finding(path, lineno, "secret", "password value in properties file"))
        if lower.endswith(".kts") and KTS_PASSWORD.search(line):
            findings.append(Finding(path, lineno, "secret", "password string literal in Gradle script"))
        if lower.endswith(CODE_SUFFIXES) and EMULATOR_HOST in line:
            findings.append(Finding(path, lineno, "host", "emulator host address literal in code"))
        points = sorted({f"U+{ord(m.group()):04X}" for m in EMOJI.finditer(line)})
        if points:
            findings.append(Finding(path, lineno, "emoji", ", ".join(points)))
    return findings


def scan_file(root: Path, path: str) -> list[Finding]:
    full = root / path
    if not full.is_file():
        return []  # tracked but deleted in the work tree, or a submodule
    findings: list[Finding] = []
    size = full.stat().st_size
    if size > MAX_BYTES:
        findings.append(Finding(path, None, "size", f"{size} bytes exceeds {MAX_BYTES}"))
    if path.lower().endswith(KEYSTORE_SUFFIXES):
        findings.append(Finding(path, None, "secret", "keystore file is tracked"))
    data = full.read_bytes()
    if b"\0" in data:
        return findings  # binary: content rules do not apply
    findings.extend(scan_text(path, data.decode("utf-8", "replace")))
    return findings


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Fail on secrets, emoji and oversized files in tracked files.")
    parser.add_argument("--root", type=Path, default=None, help="repository root (default: git top level)")
    args = parser.parse_args(argv)
    root = repo_root(args.root if args.root is not None else Path.cwd())
    paths = tracked_files(root)
    findings: list[Finding] = []
    for path in paths:
        findings.extend(scan_file(root, path))
    for finding in findings:
        sys.stdout.write(finding.render() + "\n")
    if findings:
        files = len({f.path for f in findings})
        sys.stdout.write(f"repo_validate: {len(findings)} problem(s) in {files} file(s)\n")
        return 1
    sys.stdout.write(f"repo_validate: OK, {len(paths)} tracked files scanned\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
