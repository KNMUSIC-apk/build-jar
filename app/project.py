"""Nhận diện project Maven / Gradle bên trong thư mục đã giải nén."""
from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Optional


BUILD_FILES = ("pom.xml", "build.gradle", "build.gradle.kts")

# Các file metadata plugin hợp lệ (Bukkit/Spigot/Paper).
PLUGIN_META = ("plugin.yml", "paper-plugin.yml")


@dataclass
class ProjectInfo:
    root: str
    build_type: str  # "maven" | "gradle"
    has_wrapper: bool


def _looks_like_plugin(project_root: str) -> bool:
    res = os.path.join(project_root, "src", "main", "resources")
    for name in PLUGIN_META:
        if os.path.isfile(os.path.join(res, name)):
            return True
    return False


def _classify(root: str) -> tuple[Optional[str], bool]:
    if os.path.isfile(os.path.join(root, "pom.xml")):
        return "maven", os.path.isfile(os.path.join(root, "mvnw"))
    if os.path.isfile(os.path.join(root, "build.gradle")) or os.path.isfile(
        os.path.join(root, "build.gradle.kts")
    ):
        return "gradle", os.path.isfile(os.path.join(root, "gradlew"))
    return None, False


# Thư mục không bao giờ chứa project root (build output / rác / IDE).
SKIP_DIRS = {
    ".git", "__MACOSX", "target", "build", ".gradle",
    "node_modules", ".idea", ".kotlin", ".settings", ".vscode",
}


def _has_build_file(dir_path: str) -> bool:
    return any(os.path.isfile(os.path.join(dir_path, bf)) for bf in BUILD_FILES)


def _child_dirs(base: str) -> list[str]:
    try:
        entries = sorted(os.listdir(base))
    except OSError:
        return []
    out: list[str] = []
    for entry in entries:
        if entry.startswith(".") or entry in SKIP_DIRS:
            continue
        full = os.path.join(base, entry)
        if os.path.isdir(full):
            out.append(full)
    return out


def _find_candidate_roots(extract_dir: str) -> list[str]:
    """Tìm các thư mục có chứa build file: ưu tiên root, rồi 1 cấp con, rồi 2 cấp.

    Trả về các ứng viên ở cấp nông nhất tìm thấy (tránh lẫn project lồng nhau).
    """
    # Trường hợp build file nằm ngay tại root ZIP
    if _has_build_file(extract_dir):
        return [extract_dir]

    # Trường hợp nằm trong 1 thư mục con (vd my-plugin/pom.xml)
    level1 = _child_dirs(extract_dir)
    roots = [d for d in level1 if _has_build_file(d)]
    if roots:
        return roots

    # Trường hợp nằm sâu hơn 1 cấp (vd plugins/my-plugin/pom.xml)
    roots = []
    for sub in level1:
        for nested in _child_dirs(sub):
            if _has_build_file(nested):
                roots.append(nested)
    return roots


def detect_project(extract_dir: str) -> ProjectInfo:
    """Tìm project root, ưu tiên project Minecraft (có plugin.yml/paper-plugin.yml)."""
    candidates = _find_candidate_roots(extract_dir)
    if not candidates:
        raise ValueError(
            "Không tìm thấy file build (pom.xml / build.gradle / build.gradle.kts) "
            "trong ZIP. Ứng dụng không tự bịa dependency hay build script — vui lòng "
            "tải lên source code plugin có sẵn pom.xml hoặc build.gradle."
        )

    plugin_candidates = [c for c in candidates if _looks_like_plugin(c)]

    if plugin_candidates:
        if len(plugin_candidates) == 1:
            chosen = plugin_candidates[0]
        else:
            names = ", ".join(os.path.basename(c) for c in plugin_candidates)
            raise ValueError(
                f"Phát hiện nhiều project plugin Minecraft trong ZIP, không thể tự chọn. "
                f"Các project tìm được: {names}"
            )
    elif len(candidates) == 1:
        chosen = candidates[0]
    else:
        names = ", ".join(os.path.basename(c) for c in candidates)
        raise ValueError(
            f"Phát hiện nhiều project trong ZIP, không thể tự chọn. "
            f"Các project tìm được: {names}"
        )

    build_type, has_wrapper = _classify(chosen)
    if build_type is None:
        # Không nên xảy ra vì _find_candidate_roots chỉ lấy dir có build file,
        # nhưng kiểm tra chắc chắn.
        raise ValueError("Thư mục được chọn không chứa build file hợp lệ.")
    return ProjectInfo(root=chosen, build_type=build_type, has_wrapper=has_wrapper)
