"""Test nhận diện project Maven/Gradle và project root."""
import pytest

from app.project import detect_project


def write(path, content="x"):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content)


def test_maven_at_root(tmp_path):
    write(tmp_path / "pom.xml")
    write(tmp_path / "src/main/resources/plugin.yml")
    info = detect_project(str(tmp_path))
    assert info.build_type == "maven"
    assert info.root == str(tmp_path)
    assert not info.has_wrapper


def test_maven_in_subfolder_with_wrapper(tmp_path):
    proj = tmp_path / "my-plugin"
    write(proj / "pom.xml")
    write(proj / "mvnw", "#!/bin/sh\n")
    write(proj / "src/main/resources/paper-plugin.yml")
    info = detect_project(str(tmp_path))
    assert info.build_type == "maven"
    assert info.root == str(proj)
    assert info.has_wrapper


def test_gradle_kts_in_subfolder(tmp_path):
    proj = tmp_path / "gradle-plugin"
    write(proj / "build.gradle.kts")
    write(proj / "gradlew", "#!/bin/sh\n")
    write(proj / "src/main/resources/plugin.yml")
    info = detect_project(str(tmp_path))
    assert info.build_type == "gradle"
    assert info.has_wrapper


def test_missing_build_file_clear_error(tmp_path):
    write(tmp_path / "README.txt", "hello")
    with pytest.raises(ValueError, match="Không tìm thấy file build"):
        detect_project(str(tmp_path))


def test_prefers_plugin_project_among_many(tmp_path):
    write(tmp_path / "lib" / "build.gradle")
    plugin = tmp_path / "plugin"
    write(plugin / "pom.xml")
    write(plugin / "src/main/resources/plugin.yml")
    info = detect_project(str(tmp_path))
    assert info.root == str(plugin)


def test_multiple_plugin_projects_ambiguous(tmp_path):
    for name in ("plugin-a", "plugin-b"):
        write(tmp_path / name / "pom.xml")
        write(tmp_path / name / "src/main/resources/plugin.yml")
    with pytest.raises(ValueError, match="nhiều project plugin"):
        detect_project(str(tmp_path))


def test_maven_two_levels_deep(tmp_path):
    proj = tmp_path / "group" / "plugin"
    write(proj / "pom.xml")
    write(proj / "src/main/resources/plugin.yml")
    info = detect_project(str(tmp_path))
    assert info.build_type == "maven"
    assert info.root == str(proj)


def test_gradle_two_levels_deep(tmp_path):
    proj = tmp_path / "libs" / "cool"
    write(proj / "build.gradle.kts")
    write(proj / "src/main/resources/paper-plugin.yml")
    info = detect_project(str(tmp_path))
    assert info.build_type == "gradle"
    assert info.root == str(proj)


def test_three_levels_deep_not_found(tmp_path):
    proj = tmp_path / "a" / "b" / "c"
    write(proj / "pom.xml")
    write(proj / "src/main/resources/plugin.yml")
    with pytest.raises(ValueError, match="Không tìm thấy file build"):
        detect_project(str(tmp_path))


def test_skips_build_output_dirs(tmp_path):
    # pom.xml nằm trong target/ không được tính là project.
    write(tmp_path / "target" / "pom.xml")
    with pytest.raises(ValueError, match="Không tìm thấy file build"):
        detect_project(str(tmp_path))
