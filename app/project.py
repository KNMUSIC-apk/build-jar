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


def _find_candidate_roots(extract_dir: str) -> list[str]:
    """Tìm các thư mục có chứa build file (ở root hoặc 1 cấp con)."""
    roots: list[str] = []

    # Trường hợp build file nằm ngay tại root ZIP
    for bf in BUILD_FILES:
        if os.path.isfile(os.path.join(extract_dir, bf)):
            roots.append(extract_dir)
            break
    if roots:
        return roots

    # Trường hợp nằm trong 1 thư mục con
    try:
        entries = sorted(os.listdir(extract_dir))
    except FileNotFoundError:
        entries = []
    for entry in entries:
        full = os.path.join(extract_dir, entry)
        if not os.path.isdir(full):
            continue
        if entry.startswith(".") or entry in ("__MACOSX",):
            continue
        for bf in BUILD_FILES:
            if os.path.isfile(os.path.join(full, bf)):
                roots.append(full)
                break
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
