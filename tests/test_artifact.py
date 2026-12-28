"""Test tìm/kiểm tra/chọn artifact JAR sau build."""
import zipfile

import pytest

from app.artifact import find_jars, inspect_jar, select_artifact

CLASS_BYTES = b"\xca\xfe\xba\xbe" + b"\x00" * 200
PLUGIN_YML = b"name: Test\nversion: '1.0'\nmain: com.example.Main\napi-version: '1.20'\n"


def make_jar(path, entries=None):
    path.parent.mkdir(parents=True, exist_ok=True)
    if entries is None:
        entries = {"plugin.yml": PLUGIN_YML, "com/example/Main.class": CLASS_BYTES}
    with zipfile.ZipFile(path, "w") as zf:
        for name, data in entries.items():
            zf.writestr(name, data)
    return str(path)


def test_inspect_valid_jar(tmp_path):
    jar = make_jar(tmp_path / "plugin.jar")
    info = inspect_jar(jar)
    assert info.valid and info.has_plugin_meta and info.has_classes and info.size > 0


def test_find_jars_excludes_auxiliary(tmp_path):
    root = tmp_path / "proj"
    make_jar(root / "target" / "app-1.0.jar")
    make_jar(root / "target" / "app-1.0-sources.jar")
    make_jar(root / "target" / "app-1.0-javadoc.jar")
    make_jar(root / "target" / "app-1.0-tests.jar")
    make_jar(root / "target" / "original-app-1.0.jar")
    found = find_jars(str(root), "maven")
    assert [p.split("/")[-1] for p in found] == ["app-1.0.jar"]


def test_find_jars_gradle_dir(tmp_path):
    root = tmp_path / "proj"
    make_jar(root / "build" / "libs" / "app-1.0.jar")
    assert len(find_jars(str(root), "gradle")) == 1


def test_no_jars_raises(tmp_path):
    with pytest.raises(ValueError, match="Không tìm thấy thư mục"):
        select_artifact([])


def test_empty_jar_rejected(tmp_path):
    empty = tmp_path / "empty.jar"
    empty.write_bytes(b"")
    with pytest.raises(ValueError, match="rỗng"):
        select_artifact([str(empty)])


def test_missing_plugin_yml_rejected(tmp_path):
    jar = make_jar(tmp_path / "x.jar", {"com/example/Main.class": CLASS_BYTES})
    with pytest.raises(ValueError, match="thiếu plugin.yml"):
        select_artifact([jar])


def test_missing_classes_rejected(tmp_path):
    jar = make_jar(tmp_path / "x.jar", {"plugin.yml": PLUGIN_YML})
    with pytest.raises(ValueError, match="không chứa class"):
        select_artifact([jar])


def test_not_a_jar_rejected(tmp_path):
    bad = tmp_path / "bad.jar"
    bad.write_bytes(b"this is not a zip")
    with pytest.raises(ValueError, match="không mở được"):
        select_artifact([str(bad)])


def test_multiple_valid_prefers_largest(tmp_path):
    small = make_jar(tmp_path / "small.jar")
    big = make_jar(tmp_path / "big-shaded.jar", {
        "plugin.yml": PLUGIN_YML,
        "com/example/Main.class": CLASS_BYTES,
        "libs/big-lib.class": b"\x00" * 5000,
    })
    chosen = select_artifact([small, big])
    assert chosen.name == "big-shaded.jar"
