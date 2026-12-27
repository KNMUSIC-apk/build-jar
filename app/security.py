"""Bảo mật: chuẩn hóa tên file, giải nén an toàn (chống Zip Slip, symlink, path traversal)."""
from __future__ import annotations

import os
import zipfile

# Thư mục rác thường gặp khi nén trên macOS.
JUNK_DIRS = ("__MACOSX",)


def sanitize_filename(name: str, max_length: int = 200) -> str:
    """Chuẩn hóa tên file khi lưu (giữ đuôi .zip), loại bỏ ký tự nguy hiểm."""
    base = os.path.basename(name or "").strip()
    if not base or base in (".", ".."):
        base = "upload.zip"
    keep = []
    for ch in base:
        # Chỉ giữ ký tự an toàn; phần còn lại thay bằng '_'
        if ch.isalnum() or ch in "._-":
            keep.append(ch)
        else:
            keep.append("_")
    safe = "".join(keep)
    if len(safe) > max_length:
        stem, ext = os.path.splitext(safe)
        safe = stem[: max(1, max_length - len(ext))] + ext
    if not safe.lower().endswith(".zip"):
        safe += ".zip"
    return safe


def _is_symlink(info: zipfile.ZipInfo) -> bool:
    """Kiểm tra entry có phải symlink không (tương thích mọi phiên bản Python).

    Python < 3.13 không có ZipInfo.is_symlink(); dùng unix file type trong
    external_attr: S_IFLNK = 0o120000.
    """
    unix_mode = (info.external_attr >> 16) & 0xFFFF
    return (unix_mode & 0o170000) == 0o120000


def _is_within(base: str, target: str) -> bool:
    """Kiểm tra target có nằm trong base (không thoát ra ngoài)."""
    base = os.path.abspath(base)
    target = os.path.abspath(target)
    try:
        return os.path.commonpath([base, target]) == base
    except ValueError:
        return False


def safe_extract_zip(
    zip_path: str,
    dest_dir: str,
    max_uncompressed_bytes: int,
    max_file_count: int,
) -> None:
    """Giải nén ZIP an toàn.

    - Từ chối file ZIP không hợp lệ.
    - Từ chối đường dẫn tuyệt đối, path traversal (../), symlink vượt ra ngoài.
    - Bỏ qua thư mục rác (__MACOSX).
    - Kiểm tra giới hạn dung lượng sau giải nén và số file.
    """
    if not os.path.isfile(zip_path):
        raise ValueError("File upload không tồn tại.")
    if not zipfile.is_zipfile(zip_path):
        raise ValueError("File không phải là ZIP hợp lệ.")

    os.makedirs(dest_dir, exist_ok=True)

    total_size = 0
    file_count = 0

    with zipfile.ZipFile(zip_path) as zf:
        infos = zf.infolist()

        # --- Pass 1: quét an toàn & giới hạn trước khi ghi ---
        for info in infos:
            name = info.filename
            if any(part in JUNK_DIRS for part in name.split("/")):
                continue

            # Đường dẫn tuyệt đối -> nguy hiểm
            if os.path.isabs(name):
                raise ValueError(f"Phát hiện đường dẫn tuyệt đối không an toàn: {name}")

            dest = os.path.join(dest_dir, name)
            # Path traversal: sau khi chuẩn hóa vẫn nằm ngoài dest_dir
            if not _is_within(dest_dir, dest):
                raise ValueError(f"Phát hiện path traversal (Zip Slip): {name}")

            # Symlink: kiểm tra cả điểm đến của liên kết
            if _is_symlink(info):
                target = zf.read(name).decode("utf-8", "replace")
                link_dest = os.path.normpath(os.path.join(os.path.dirname(dest), target))
                if not _is_within(dest_dir, link_dest):
                    raise ValueError(
                        f"Phát hiện symlink vượt ra ngoài thư mục job: {name} -> {target}"
                    )

            if not info.is_dir():
                file_count += 1
                if file_count > max_file_count:
                    raise ValueError(
                        f"Số lượng file vượt quá giới hạn ({max_file_count})."
                    )
                total_size += info.file_size
                if total_size > max_uncompressed_bytes:
                    raise ValueError(
                        f"Dung lượng giải nén vượt quá giới hạn "
                        f"({max_uncompressed_bytes} bytes)."
                    )

        # --- Pass 2: ghi file ---
        for info in infos:
            name = info.filename
            if any(part in JUNK_DIRS for part in name.split("/")):
                continue

            dest = os.path.join(dest_dir, name)

            if info.is_dir():
                os.makedirs(dest, exist_ok=True)
                continue

            if _is_symlink(info):
                target = zf.read(name).decode("utf-8", "replace")
                parent = os.path.dirname(dest)
                os.makedirs(parent, exist_ok=True)
                if os.path.lexists(dest):
                    os.remove(dest)
                os.symlink(target, dest)
                continue

            parent = os.path.dirname(dest)
            os.makedirs(parent, exist_ok=True)
            with zf.open(info) as src, open(dest, "wb") as out:
                out.write(src.read())

    return None
