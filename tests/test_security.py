"""Test giải nén an toàn: Zip Slip, symlink, giới hạn, file rác macOS."""
import os
import zipfile

import pytest

from app.security import safe_extract_zip, sanitize_filename

BIG = 10 * 1024 * 1024


def make_zip(path, entries):
    """entries: dict tên -> bytes/str, hoặc ('symlink', target) cho symlink."""
    with zipfile.ZipFile(path, "w") as zf:
        for name, content in entries.items():
            if isinstance(content, tuple) and content[0] == "symlink":
                info = zipfile.ZipInfo(name)
                info.external_attr = (0o120777 << 16)
                zf.writestr(info, content[1])
            else:
                zf.writestr(name, content)
    return str(path)


def test_extract_valid(tmp_path):
    z = make_zip(tmp_path / "ok.zip", {
        "pom.xml": "<project/>",
        "src/main/resources/plugin.yml": "name: X\n",
    })
    dest = tmp_path / "out"
    safe_extract_zip(z, str(dest), BIG, 100)
    assert (dest / "pom.xml").is_file()
    assert (dest / "src/main/resources/plugin.yml").is_file()


def test_zip_slip_rejected(tmp_path):
    z = make_zip(tmp_path / "evil.zip", {"../evil.txt": "x", "pom.xml": "y"})
    with pytest.raises(ValueError, match="Zip Slip"):
        safe_extract_zip(z, str(tmp_path / "out"), BIG, 100)
    assert not (tmp_path / "evil.txt").exists()


def test_absolute_path_rejected(tmp_path):
    z = make_zip(tmp_path / "abs.zip", {"/etc/passwd": "x"})
    with pytest.raises(ValueError):
        safe_extract_zip(z, str(tmp_path / "out"), BIG, 100)


def test_symlink_escape_rejected(tmp_path):
    z = make_zip(tmp_path / "link.zip", {
        "pom.xml": "y",
        "escape": ("symlink", "../../../etc/passwd"),
    })
    with pytest.raises(ValueError, match="symlink"):
        safe_extract_zip(z, str(tmp_path / "out"), BIG, 100)


def test_macosx_junk_skipped(tmp_path):
    z = make_zip(tmp_path / "mac.zip", {
        "__MACOSX/._pom.xml": "junk",
        "pom.xml": "<project/>",
    })
    dest = tmp_path / "out"
    safe_extract_zip(z, str(dest), BIG, 100)
    assert (dest / "pom.xml").is_file()
    assert not (dest / "__MACOSX").exists()


def test_uncompressed_size_limit(tmp_path):
    z = make_zip(tmp_path / "big.zip", {"a.txt": "x" * 5000})
    with pytest.raises(ValueError, match="vượt quá giới hạn"):
        safe_extract_zip(z, str(tmp_path / "out"), 100, 100)


def test_file_count_limit(tmp_path):
    z = make_zip(tmp_path / "many.zip", {f"f{i}.txt": "x" for i in range(5)})
    with pytest.raises(ValueError, match="Số lượng file"):
        safe_extract_zip(z, str(tmp_path / "out"), BIG, 2)


def test_not_a_zip(tmp_path):
    fake = tmp_path / "fake.zip"
    fake.write_text("not a zip at all")
    with pytest.raises(ValueError, match="không phải là ZIP"):
        safe_extract_zip(str(fake), str(tmp_path / "out"), BIG, 100)


def test_sanitize_filename():
    safe = sanitize_filename("../../My Plugin (final).zip")
    assert "/" not in safe and " " not in safe
    assert safe.endswith(".zip")
    assert sanitize_filename("") == "upload.zip"
    long_name = sanitize_filename("a" * 300 + ".zip")
    assert len(long_name) <= 200
