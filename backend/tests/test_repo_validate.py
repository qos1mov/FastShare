"""Tests for scripts/ci/repo_validate.py, run against throwaway git repositories.

Fake secrets are built by concatenation so this file itself passes the scan.
"""

from __future__ import annotations

import importlib.util
import shutil
import subprocess
import sys
from pathlib import Path
from types import ModuleType

import pytest

SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "ci" / "repo_validate.py"


def _load() -> ModuleType:
    spec = importlib.util.spec_from_file_location("repo_validate", SCRIPT)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    sys.modules["repo_validate"] = module
    spec.loader.exec_module(module)
    return module


rv = _load()
GIT = shutil.which("git")


def _repo(root: Path, files: dict[str, bytes], untracked: dict[str, bytes] | None = None) -> Path:
    assert GIT is not None
    subprocess.run([GIT, "init", "-q", str(root)], check=True)  # noqa: S603
    for name, data in {**files, **(untracked or {})}.items():
        target = root / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    if files:
        subprocess.run([GIT, "add", "--", *files], cwd=root, check=True)  # noqa: S603
    return root


def _run(root: Path, capsys: pytest.CaptureFixture[str]) -> tuple[int, str]:
    code = rv.main(["--root", str(root)])
    return code, capsys.readouterr().out


CLEAN = {
    "README.md": b"# Project\nPlain text with arrows -> and box chars.\n",
    "android/app/build.gradle.kts": b'storePassword = System.getenv("FASTSHARE_KEYSTORE_PASSWORD")\n'
    b"keyPassword = keyPasswordFromEnv\n",
    "android/gradle.properties": b"org.gradle.jvmargs=-Xmx4g\nandroid.useAndroidX=true\n",
}


def test_clean_tree_passes(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    code, out = _run(_repo(tmp_path, CLEAN), capsys)
    assert code == 0, out
    assert "OK, 3 tracked files scanned" in out


@pytest.mark.parametrize(
    ("content", "rule"),
    [
        ("-----BEGIN " + "RSA PRIVATE KEY-----", "private key header"),
        ("-----BEGIN " + "PRIVATE KEY-----", "private key header"),
        ("aws = AKIA" + "ABCDEFGHIJKLMNOP", "AWS access key id"),
        ("token: gh" + "p_" + "a" * 36, "GitHub token"),
        ("token: gh" + "o_" + "B" * 36, "GitHub token"),
        ("token: github" + "_pat_" + "C1" * 20, "GitHub token"),
    ],
    ids=["rsa-key", "pkcs8-key", "aws", "ghp", "gho", "github-pat"],
)
def test_secret_patterns_trigger(tmp_path: Path, capsys: pytest.CaptureFixture[str], content: str, rule: str) -> None:
    code, out = _run(_repo(tmp_path, {"config/app.txt": f"line one\n{content}\n".encode()}), capsys)
    assert code == 1
    assert f"config/app.txt:2: secret: {rule}" in out
    assert content not in out  # the secret value is never echoed


@pytest.mark.parametrize("name", ["release.jks", "keys/upload.keystore", "cert.P12"])
def test_keystore_files_trigger(tmp_path: Path, capsys: pytest.CaptureFixture[str], name: str) -> None:
    code, out = _run(_repo(tmp_path, {name: b"\0\x01binary keystore"}), capsys)
    assert code == 1
    assert f"{name}: secret: keystore file is tracked" in out


def test_password_in_properties_triggers(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    files = {"keystore.properties": b"storeFile=release.jks\nstorePassword=hunter2\n"}
    code, out = _run(_repo(tmp_path, files), capsys)
    assert code == 1
    assert "keystore.properties:2: secret: password value in properties file" in out


def test_empty_password_in_properties_passes(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    code, out = _run(_repo(tmp_path, {"keystore.properties": b"storePassword=\n"}), capsys)
    assert code == 0, out


def test_password_literal_in_kts_triggers(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    files = {"app/build.gradle.kts": b'signingConfigs {\n    storePassword = "hunter2"\n}\n'}
    code, out = _run(_repo(tmp_path, files), capsys)
    assert code == 1
    assert "app/build.gradle.kts:2: secret: password string literal in Gradle script" in out


@pytest.mark.parametrize("point", [0x1F600, 0x1F680, 0x2705, 0x2600, 0x1F004, 0xFE0F], ids=lambda p: f"U+{p:04X}")
def test_emoji_triggers(tmp_path: Path, capsys: pytest.CaptureFixture[str], point: int) -> None:
    text = f"title\nDone {chr(point)}\n"
    code, out = _run(_repo(tmp_path, {"docs/notes.md": text.encode()}), capsys)
    assert code == 1
    assert f"docs/notes.md:2: emoji: U+{point:04X}" in out


def test_oversized_file_triggers(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    root = _repo(tmp_path, {"small.txt": b"ok\n"})
    big = root / "assets" / "model.bin"
    big.parent.mkdir()
    with big.open("wb") as fh:
        fh.truncate(rv.MAX_BYTES + 1)
    assert GIT is not None
    subprocess.run([GIT, "add", "--", "assets/model.bin"], cwd=root, check=True)  # noqa: S603
    code, out = _run(root, capsys)
    assert code == 1
    assert f"assets/model.bin: size: {rv.MAX_BYTES + 1} bytes exceeds {rv.MAX_BYTES}" in out


def test_file_at_size_limit_passes(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    code, out = _run(_repo(tmp_path, {"limit.bin": b"\0" * rv.MAX_BYTES}), capsys)
    assert code == 0, out


def test_binary_content_is_not_scanned(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    blob = b"\0" + ("AKIA" + "ABCDEFGHIJKLMNOP " + chr(0x1F600)).encode()
    code, out = _run(_repo(tmp_path, {"lib/native.so": blob}), capsys)
    assert code == 0, out


def test_untracked_files_are_ignored(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    untracked = {"ROADMAP.MD": f"plan {chr(0x1F680)}\n".encode(), "local.jks": b"\0key"}
    code, out = _run(_repo(tmp_path, CLEAN, untracked), capsys)
    assert code == 0, out


def test_every_offending_path_is_listed(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    files = {
        "a.md": f"x {chr(0x1F600)}\n".encode(),
        "b/c.txt": ("ok\nAKIA" + "ABCDEFGHIJKLMNOP\n").encode(),
        "clean.txt": b"fine\n",
    }
    code, out = _run(_repo(tmp_path, files), capsys)
    assert code == 1
    assert "a.md:1: emoji: U+1F600" in out
    assert "b/c.txt:2: secret: AWS access key id" in out
    assert "clean.txt" not in out
    assert "2 problem(s) in 2 file(s)" in out


HOST = "10.0." + "2.2"


@pytest.mark.parametrize(
    "name",
    [
        "android/app/src/main/A.kt",
        "android/app/build.gradle.kts",
        "android/app/src/debug/res/xml/n.xml",
        "backend/app/x.py",
    ],
)
def test_emulator_host_in_code_triggers(tmp_path: Path, capsys: pytest.CaptureFixture[str], name: str) -> None:
    root = _repo(tmp_path, {**CLEAN, name: f'val u = "http://{HOST}:8000/"\n'.encode()})
    code, out = _run(root, capsys)
    assert code == 1
    assert f"{name}:1: host" in out


def test_emulator_host_in_docs_passes(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    root = _repo(tmp_path, {**CLEAN, "docs/HISTORY.md": f"The old default was {HOST}.\n".encode()})
    code, out = _run(root, capsys)
    assert code == 0, out
