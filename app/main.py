"""FastAPI app: API build JAR từ ZIP source code plugin Minecraft."""
from __future__ import annotations

import asyncio
import json
import os
import shutil
import time

from contextlib import asynccontextmanager

from fastapi import FastAPI, File, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles

from app.config import settings
from app import pipeline
from app.jobs import JobManager
from app import security


manager = JobManager(settings)
build_semaphore = asyncio.Semaphore(settings.max_concurrent_builds)

# Rate-limit đơn giản cho endpoint upload (bật bằng ENABLE_RATE_LIMIT=true).
# Khi triển khai public vẫn nên đặt rate-limit/auth ở reverse proxy phía trước.
_upload_log: dict[str, list[float]] = {}


def _rate_limited(client_ip: str) -> bool:
    if not settings.enable_rate_limit:
        return False
    now = time.time()
    hits = [t for t in _upload_log.get(client_ip, []) if now - t < 60]
    _upload_log[client_ip] = hits
    if len(hits) >= settings.rate_limit_per_minute:
        return True
    hits.append(now)
    return False


def _sse(event: str, data) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


@asynccontextmanager
async def lifespan(app: FastAPI):
    os.makedirs(settings.work_dir, exist_ok=True)
    # Đảm bảo thư mục work có thể ghi bởi user chạy app.
    try:
        os.chmod(settings.work_dir, 0o755)
    except Exception:
        pass
    task = asyncio.create_task(manager.cleanup_loop())
    try:
        yield
    finally:
        task.cancel()


app = FastAPI(title="Build JAR từ ZIP", lifespan=lifespan)


@app.get("/api/health")
async def health():
    return {
        "status": "ok",
        "max_upload_bytes": settings.max_upload_bytes,
        "build_backend": "github-actions",
    }


@app.get("/api/github-check")
async def github_check():
    """Chẩn đoán quyền GITHUB_TOKEN (không trả về token)."""
    from app import cloud as cloud_mod

    result = await asyncio.to_thread(
        cloud_mod.check_github_access,
        settings.github_token,
        settings.github_repo,
    )
    return result


@app.get("/api/jobs")
async def list_jobs(limit: int = 20):
    """Danh sách job gần đây (tóm tắt, không kèm log) — phục vụ lịch sử trên UI."""
    from app.models import STATUS_LABELS

    limit = max(1, min(limit, 100))
    jobs = sorted(
        manager.jobs.values(), key=lambda j: j.created_at, reverse=True
    )[:limit]
    return [
        {
            "id": j.id,
            "original_filename": j.original_filename,
            "file_size": j.file_size,
            "status": j.status,
            "status_label": STATUS_LABELS.get(j.status, j.status),
            "build_type": j.build_type,
            "jar_name": j.jar_name,
            "jar_size": j.jar_size,
            "build_duration": j.build_duration,
            "created_at": j.created_at,
            "finished_at": j.finished_at,
            "error": (j.error[:300] if j.error else ""),
        }
        for j in jobs
    ]


@app.post("/api/jobs")
async def create_job(request: Request, file: UploadFile = File(...)):
    client_ip = request.client.host if request.client else "unknown"
    if _rate_limited(client_ip):
        raise HTTPException(
            status_code=429,
            detail=(
                f"Quá nhiều yêu cầu upload trong 1 phút "
                f"(giới hạn {settings.rate_limit_per_minute}). Vui lòng thử lại sau."
            ),
        )

    filename = file.filename or ""
    if not filename.lower().endswith(".zip"):
        raise HTTPException(status_code=400, detail="Chỉ chấp nhận file .zip")

    safe = security.sanitize_filename(filename)
    job = await manager.create(filename, safe, 0)

    size = 0
    try:
        with open(job.upload_path, "wb") as out:
            while True:
                chunk = await file.read(1024 * 1024)
                if not chunk:
                    break
                size += len(chunk)
                if size > settings.max_upload_bytes:
                    out.close()
                    shutil.rmtree(job.job_dir, ignore_errors=True)
                    async with manager.lock:
                        manager.jobs.pop(job.id, None)
                    raise HTTPException(
                        status_code=413,
                        detail=(
                            f"File vượt quá giới hạn upload "
                            f"({settings.max_upload_bytes} bytes)."
                        ),
                    )
                out.write(chunk)
    except HTTPException:
        raise
    except Exception as e:
        shutil.rmtree(job.job_dir, ignore_errors=True)
        async with manager.lock:
            manager.jobs.pop(job.id, None)
        raise HTTPException(status_code=400, detail=f"Lỗi đọc file upload: {e}")

    job.file_size = size
    asyncio.create_task(pipeline.run_pipeline(job, settings, build_semaphore))
    return {"id": job.id, "status": job.status}


@app.get("/api/jobs/{job_id}")
async def get_job(job_id: str):
    job = manager.get(job_id)
    if not job:
        raise HTTPException(status_code=404, detail="Job không tồn tại.")
    return job.to_dict()


@app.get("/api/jobs/{job_id}/stream")
async def stream_job(job_id: str):
    job = manager.get(job_id)
    if not job:
        return JSONResponse(status_code=404, content={"error": "Job không tồn tại."})

    async def event_gen():
        snapshot = job.to_dict()
        # Các dòng log đã có trong snapshot không gửi lại (tránh trùng trên UI).
        last = len(snapshot["log_lines"])
        yield _sse("snapshot", snapshot)
        async with job.cond:
            while job.status not in ("success", "failed"):
                for i in range(last, len(job.log_lines)):
                    yield _sse("log", job.log_lines[i])
                    last = i + 1
                yield _sse("status", {"status": job.status, "message": job.message})
                await job.cond.wait()
            # flush remaining
            for i in range(last, len(job.log_lines)):
                yield _sse("log", job.log_lines[i])
                last = i + 1
            yield _sse("status", {"status": job.status, "message": job.message})

    return StreamingResponse(event_gen(), media_type="text/event-stream")


@app.get("/api/jobs/{job_id}/jar")
async def download_jar(job_id: str):
    job = manager.get(job_id)
    if not job:
        raise HTTPException(status_code=404, detail="Job không tồn tại.")
    if job.status != "success" or not job.jar_path or not os.path.isfile(job.jar_path):
        raise HTTPException(status_code=409, detail="JAR chưa sẵn sàng hoặc build thất bại.")
    return FileResponse(
        job.jar_path,
        filename=job.jar_name or "plugin.jar",
        media_type="application/java-archive",
    )


@app.get("/api/jobs/{job_id}/log")
async def download_log(job_id: str):
    job = manager.get(job_id)
    if not job:
        raise HTTPException(status_code=404, detail="Job không tồn tại.")
    text = "\n".join(job.log_lines)
    return StreamingResponse(
        iter([text]),
        media_type="text/plain; charset=utf-8",
        headers={"Content-Disposition": f'attachment; filename="build-{job_id}.log"'},
    )


# Static frontend (index.html tại "/")
STATIC_DIR = os.path.join(os.path.dirname(os.path.dirname(__file__)), "static")
app.mount("/", StaticFiles(directory=STATIC_DIR, html=True), name="static")
