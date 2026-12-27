"""Orchestration: giải nén -> nhận diện -> build -> kiểm tra JAR."""
from __future__ import annotations

import asyncio
import os
import time
from typing import TYPE_CHECKING

from app import artifact, build, cloud, project, security
from app.config import Settings

if TYPE_CHECKING:
    from app.models import Job


def build_command(info, settings: Settings):
    """Trả về (cmd, tool_label) ưu tiên wrapper nếu có."""
    if info.build_type == "maven":
        if info.has_wrapper and os.path.isfile(os.path.join(info.root, "mvnw")):
            return ["./mvnw", "-B", "-ntp", "clean", "package"], "Maven Wrapper"
        return [settings.maven_bin, "-B", "-ntp", "clean", "package"], "Maven (hệ thống)"
    # gradle
    if info.has_wrapper and os.path.isfile(os.path.join(info.root, "gradlew")):
        return ["./gradlew", "--no-daemon", "build"], "Gradle Wrapper"
    return [settings.gradle_bin, "--no-daemon", "build"], "Gradle (hệ thống)"


async def run_pipeline(
    job: "Job",
    settings: Settings,
    semaphore: asyncio.Semaphore,
) -> None:
    """Chạy toàn bộ quy trình build cho một job."""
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

            # --- Build ---
            await job.set_status("building")
            if settings.build_mode == "github":
                # Cloud mode: không cần JDK ở máy này — GitHub Actions build hộ
                # (kèm AI tự sửa lỗi trong runner nếu cấu hình secret).
                jar_path, jar_name, jar_size = await cloud.build_on_github(
                    job, settings
                )
                await job.set_status("verifying")
                job.jar_path = jar_path
                job.jar_name = jar_name
                job.jar_size = jar_size
            else:
                cmd, tool = build_command(info, settings)
                await job.add_log(f"Bắt đầu build bằng {tool}: {' '.join(cmd)}")
                try:
                    rc = await build.run_build_command(
                        job, cmd, info.root, settings, settings.build_timeout_seconds
                    )
                except TimeoutError as e:
                    raise RuntimeError(str(e))
                if rc != 0:
                    raise RuntimeError(
                        f"Build thất bại (mã thoát {rc}). Xem log bên dưới để biết "
                        f"nguyên nhân (thường do lỗi Java/dependency)."
                    )
                await job.add_log(f"Build hoàn tất (mã thoát {rc}).")

                # --- Kiểm tra JAR ---
                await job.set_status("verifying")
                jars = await asyncio.to_thread(
                    artifact.find_jars, info.root, info.build_type
                )
                await job.add_log(
                    f"Tìm thấy {len(jars)} file JAR sau khi loại trừ "
                    f"sources/javadoc/tests/original."
                )
                chosen = await asyncio.to_thread(artifact.select_artifact, jars)
                job.jar_path = chosen.path
                job.jar_name = chosen.name
                job.jar_size = chosen.size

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
