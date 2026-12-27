"""Chạy lệnh build Maven/Gradle thực sự, stream log, timeout và hủy process tree."""
from __future__ import annotations

import asyncio
import os
import signal
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from app.models import Job
    from app.config import Settings


def build_env(settings) -> dict:
    """Chuẩn bị env cho tiến trình build (JAVA_HOME, PATH, MAVEN_OPTS/GRADLE_OPTS)."""
    env = os.environ.copy()
    java_home = settings.java_home or os.environ.get("JAVA_HOME")
    if java_home and os.path.isdir(java_home):
        env["JAVA_HOME"] = java_home
        env["PATH"] = os.path.join(java_home, "bin") + os.pathsep + env.get("PATH", "")
    if settings.build_memory_limit_mb:
        mx = f"-Xmx{settings.build_memory_limit_mb}m"
        env["MAVEN_OPTS"] = (env.get("MAVEN_OPTS", "") + " " + mx).strip()
        env["GRADLE_OPTS"] = (env.get("GRADLE_OPTS", "") + " " + mx).strip()
    return env


def _make_preexec(settings):
    """Trả về hàm preexec_fn để giới hạn tài nguyên tiến trình (best-effort)."""
    if not (settings.build_memory_limit_mb or settings.build_cpu_time_limit_sec):
        return None

    def _preexec():
        import resource  # chỉ import khi cần

        try:
            if settings.build_memory_limit_mb:
                lim = settings.build_memory_limit_mb * 1024 * 1024
                # Giới hạn vùng nhớ ảo; JVM cần mmap heap nên đặt đủ lớn.
                resource.setrlimit(resource.RLIMIT_AS, (lim, lim))
            if settings.build_cpu_time_limit_sec:
                sec = settings.build_cpu_time_limit_sec
                resource.setrlimit(resource.RLIMIT_CPU, (sec, sec))
        except Exception:
            pass

    return _preexec


async def run_build_command(
    job: "Job",
    cmd: list[str],
    cwd: str,
    settings: "Settings",
    timeout: int,
) -> int:
    """Chạy cmd trong cwd, stream stdout/stderr vào job log.

    - Không nối chuỗi người dùng vào shell (dùng danh sách argument).
    - Tạo process group riêng để có thể hủy toàn bộ cây tiến trình khi quá hạn.
    - Quá timeout -> SIGKILL cả process group.
    """
    env = build_env(settings)
    preexec = _make_preexec(settings)

    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            cwd=cwd,
            env=env,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
            start_new_session=True,  # process group riêng cho killpg
            preexec_fn=preexec,
        )
    except FileNotFoundError:
        raise RuntimeError(
            f"Không tìm thấy lệnh build: {cmd[0]}. Hãy cài đặt "
            f"{'Maven' if cmd[0] in ('mvn', './mvnw') else 'Gradle'} trong môi trường build."
        )

    async def pump(stream, label):
        assert stream is not None
        while True:
            line = await stream.readline()
            if not line:
                break
            await job.add_log(f"[{label}] {line.decode('utf-8', 'replace').rstrip()}")

    try:
        await asyncio.wait_for(
            asyncio.gather(pump(proc.stdout, "OUT"), pump(proc.stderr, "ERR")),
            timeout,
        )
    except asyncio.TimeoutError:
        # Hủy toàn bộ cây tiến trình (con cháu) khi quá hạn.
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        except Exception:
            try:
                proc.kill()
            except Exception:
                pass
        try:
            await proc.wait()
        except Exception:
            pass
        raise TimeoutError(
            f"Build vượt quá thời gian cho phép ({timeout}s), đã hủy tiến trình."
        )

    return await proc.wait()
