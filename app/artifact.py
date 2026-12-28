"""Tìm, kiểm tra và chọn artifact JAR sau khi build."""
from __future__ import annotations

import os
import zipfile

from dataclasses import dataclass

# Loại trừ các JAR phụ trợ.
EXCLUDE_SUFFIXES = ("-sources.jar", "-javadoc.jar", "-tests.jar")
EXCLUDE_PREFIXES = ("original-",)

PLUGIN_META = ("plugin.yml", "paper-plugin.yml")


@dataclass
class JarInfo:
    path: str
    name: str
    size: int
    valid: bool = False
    has_plugin_meta: bool = False
    has_classes: bool = False


def _is_excluded(name: str) -> bool:
    low = name.lower()
    return any(low.endswith(s) for s in EXCLUDE_SUFFIXES) or any(
        low.startswith(p) for p in EXCLUDE_PREFIXES
    )


def find_jars(project_root: str, build_type: str) -> list[str]:
    """Tìm tất cả *.jar trong target/ (Maven) hoặc build/libs/ (Gradle)."""
    out_dirs: list[str] = []
    if build_type == "maven":
        out_dirs.append(os.path.join(project_root, "target"))
    elif build_type == "gradle":
        out_dirs.append(os.path.join(project_root, "build", "libs"))
    else:
        return []

    jars: list[str] = []
    for d in out_dirs:
        if not os.path.isdir(d):
            continue
        for root, _dirs, files in os.walk(d):
            for f in files:
                if not f.lower().endswith(".jar"):
                    continue
                if _is_excluded(f):
                    continue
                jars.append(os.path.join(root, f))
    return jars


def inspect_jar(path: str) -> JarInfo:
    """Kiểm tra JAR: mở được, >0 byte, chứa .class và plugin.yml/paper-plugin.yml ở root."""
    info = JarInfo(path=path, name=os.path.basename(path), size=os.path.getsize(path))
    try:
        with zipfile.ZipFile(path) as zf:
            names = zf.namelist()
            # plugin metadata phải nằm ở root (không nằm trong thư mục con)
            info.has_plugin_meta = any(n in PLUGIN_META for n in names)
            info.has_classes = any(n.endswith(".class") for n in names)
            # Mở thành công nghĩa là JAR/ZIP hợp lệ
            info.valid = True
    except Exception:
        info.valid = False
    return info


def select_artifact(jar_paths: list[str]) -> JarInfo:
    """Chọn artifact chính.

    - 0 JAR hợp lệ -> lỗi rõ ràng.
    - 1 JAR hợp lệ -> chọn nó.
    - Nhiều JAR hợp lệ -> ưu tiên JAR lớn nhất (thường là shaded/fat JAR có thể chạy),
      nếu không phân biệt được rõ ràng thì báo lỗi kèm danh sách.
    """
    if not jar_paths:
        raise ValueError(
            "Không tìm thấy thư mục chứa JAR kết quả (target/ hoặc build/libs/)."
        )

    infos = [inspect_jar(p) for p in jar_paths]
    valid = [
        i
        for i in infos
        if i.valid and i.size > 0 and i.has_plugin_meta and i.has_classes
    ]

    if not valid:
        reasons = []
        for i in infos:
            if i.size == 0:
                reasons.append(f"{i.name}: rỗng (0 byte)")
            elif not i.valid:
                reasons.append(f"{i.name}: không mở được là JAR hợp lệ")
            elif not i.has_plugin_meta:
                reasons.append(f"{i.name}: thiếu plugin.yml/paper-plugin.yml ở root")
            elif not i.has_classes:
                reasons.append(f"{i.name}: không chứa class đã compile")
        detail = "; ".join(reasons) if reasons else "không có JAR nào được tạo."
        raise ValueError(
            "Build xong nhưng không có JAR hợp lệ để tải về. " + detail
        )

    if len(valid) == 1:
        return valid[0]

    # Nhiều JAR hợp lệ: ưu tiên JAR lớn nhất (shaded/fat) một cách xác định.
    valid_sorted = sorted(valid, key=lambda i: i.size, reverse=True)
    if valid_sorted[0].size > valid_sorted[1].size:
        return valid_sorted[0]

    names = ", ".join(f"{i.name} ({i.size} bytes)" for i in valid_sorted)
    raise ValueError(
        "Có nhiều file JAR hợp lệ và không thể tự chọn (kích thước bằng nhau). "
        f"Danh sách: {names}"
    )
