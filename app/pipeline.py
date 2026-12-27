"""Orchestration: giải nén -> nhận diện -> build trên GitHub Actions -> kiểm tra JAR."""
from __future__ import annotations

import asyncio
import os
import time
from typing import TYPE_CHECKING

from app import cloud, project, security
from app.config import Settings

if TYPE_CHECKING:
    from app.models import Job


async def run_pipeline(
    job: "Job",
    settings: Settings,
    semaphore: asyncio.Semaphore,
) -> None:
    """Chạy toàn bộ quy trình build cloud cho một job."""
    try:
        await job.set_status("queued")
        async with semaphore:
            job.started_at = time.time()
            await job.set_status("extracting")
            await asyncio.to_thread(
                security.safe_extract_zip,
                job.upload_path,
                job.extract_dir,
                settings.max_uncompressed_bytes,
                settings.max_file_count,
            )
            await job.add_log(
                f"Đã giải nén '{job.original_filename}' ({job.file_size} bytes)."
            )

            # --- Nhận diện project ---
            await job.set_status("detecting")
            info = await asyncio.to_thread(project.detect_project, job.extract_dir)
            job.build_type = info.build_type
            job.project_root = info.root
            wrapper = " (có wrapper)" if info.has_wrapper else ""
            rel = os.path.relpath(info.root, job.extract_dir) or "."
            await job.add_log(
                f"Nhận diện project: {info.build_type}{wrapper} tại '{rel}'."
            )

            # --- Build trên GitHub Actions (cloud) ---
            # Máy chủ không cần JDK — GitHub Actions build bằng JDK thật
            # (kèm AI tự sửa lỗi trong runner nếu cấu hình secret).
            await job.set_status("building")
            jar_path, jar_name, jar_size = await cloud.build_on_github(job, settings)
            await job.set_status("verifying")
            job.jar_path = jar_path
            job.jar_name = jar_name
            job.jar_size = jar_size

            job.finished_at = time.time()
            job.build_duration = job.finished_at - job.started_at
            await job.add_log(
                f"Chọn artifact: {job.jar_name} ({job.jar_size} bytes)."
            )
            await job.set_status("success", f"Build thành công: {job.jar_name}")

    except Exception as e:  # noqa: BLE001
        job.error = str(e)
        job.finished_at = time.time()
        if job.started_at:
            job.build_duration = job.finished_at - job.started_at
        await job.add_log(f"LỖI: {e}")
        await job.set_status("failed", str(e))
