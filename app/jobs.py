"""Quản lý job: lưu trữ, tạo, dọn dẹp thư mục tạm."""
from __future__ import annotations

import asyncio
import os
import shutil
import time
import uuid

from app.config import Settings
from app.models import Job


class JobManager:
    def __init__(self, settings: Settings):
        self.settings = settings
        self.jobs: dict[str, Job] = {}
        self.lock = asyncio.Lock()

    async def create(
        self, original_filename: str, safe_filename: str, file_size: int
    ) -> Job:
        job_id = uuid.uuid4().hex
        job = Job(job_id, original_filename, safe_filename, file_size, self.settings.work_dir)
        os.makedirs(job.job_dir, exist_ok=True)
        async with self.lock:
            self.jobs[job_id] = job
        return job

    def get(self, job_id: str) -> Job | None:
        return self.jobs.get(job_id)

    async def remove(self, job_id: str) -> None:
        job = self.jobs.pop(job_id, None)
        if job is None:
            return
        shutil.rmtree(job.job_dir, ignore_errors=True)

    async def cleanup_loop(self) -> None:
        """Định kỳ dọn các job đã kết thúc quá thời gian TTL."""
        while True:
            await asyncio.sleep(60)
            now = time.time()
            async with self.lock:
                stale = [
                    j.id
                    for j in self.jobs.values()
                    if j.finished_at and now - j.finished_at > self.settings.job_ttl_seconds
                ]
            for jid in stale:
                await self.remove(jid)
