"""Định nghĩa Job và các trạng thái build."""
from __future__ import annotations

import asyncio
import time
from dataclasses import dataclass, field
from typing import Optional


# Nhãn tiếng Việt cho từng trạng thái (hiển thị trên UI).
STATUS_LABELS = {
    "queued": "Đang chờ",
    "extracting": "Đang giải nén",
    "detecting": "Đang nhận diện project",
    "building": "Đang build",
    "verifying": "Đang kiểm tra JAR",
    "success": "Hoàn tất",
    "failed": "Thất bại",
}

# Thứ tự các bước để vẽ stepper trên UI.
STATUS_ORDER = [
    "queued",
    "extracting",
    "detecting",
    "building",
    "verifying",
    "success",
    "failed",
]


@dataclass
class Job:
    """Một job build, lưu trữ trên bộ nhớ (in-memory)."""

    id: str
    original_filename: str
    safe_filename: str
    file_size: int
    work_root: str

    job_dir: str = ""
    upload_path: str = ""
    extract_dir: str = ""

    status: str = "queued"
    message: str = ""
    error: str = ""
    build_type: Optional[str] = None
    project_root: Optional[str] = None

    jar_path: Optional[str] = None
    jar_name: Optional[str] = None
    jar_size: int = 0

    created_at: float = field(default_factory=time.time)
    started_at: Optional[float] = None
    finished_at: Optional[float] = None
    build_duration: Optional[float] = None

    log_lines: list[str] = field(default_factory=list)
    log_version: int = 0
    cond: asyncio.Condition = field(default_factory=asyncio.Condition)

    def __post_init__(self):
        if not self.job_dir:
            self.job_dir = f"{self.work_root}/{self.id}"
        if not self.upload_path:
            self.upload_path = f"{self.job_dir}/{self.safe_filename}"
        if not self.extract_dir:
            self.extract_dir = f"{self.job_dir}/project"

    # --- Ghi log / cập nhật trạng thái (chạy trong event loop) ---
    async def add_log(self, line: str) -> None:
        self.log_lines.append(line)
        self.log_version += 1
        async with self.cond:
            self.cond.notify_all()

    async def set_status(self, status: str, message: str = "") -> None:
        self.status = status
        if message:
            self.message = message
        async with self.cond:
            self.cond.notify_all()

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "original_filename": self.original_filename,
            "safe_filename": self.safe_filename,
            "file_size": self.file_size,
            "status": self.status,
            "status_label": STATUS_LABELS.get(self.status, self.status),
            "message": self.message,
            "error": self.error,
            "build_type": self.build_type,
            "jar_name": self.jar_name,
            "jar_size": self.jar_size,
            "build_duration": self.build_duration,
            "created_at": self.created_at,
            "finished_at": self.finished_at,
            "log_lines": list(self.log_lines),
        }
