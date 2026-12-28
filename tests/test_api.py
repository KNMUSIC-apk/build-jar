"""Test API HTTP: health, upload lỗi, trạng thái job, tải log/JAR."""
import io
import os
import tempfile
import time
import zipfile

os.environ.setdefault("WORK_DIR", tempfile.mkdtemp(prefix="build-jar-test-"))

import pytest
from fastapi.testclient import TestClient

from app.main import app


@pytest.fixture()
def client():
    # Dùng context manager để event loop chạy nền liên tục -> task build có thể tiến triển.
    with TestClient(app) as c:
        yield c


def zip_bytes(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        for name, content in entries.items():
            zf.writestr(name, content)
    return buf.getvalue()


def wait_until_finished(client, job_id, timeout=15):
    deadline = time.time() + timeout
    while time.time() < deadline:
        r = client.get(f"/api/jobs/{job_id}")
        assert r.status_code == 200, r.text
        job = r.json()
        if job["status"] in ("success", "failed"):
            return job
        time.sleep(0.1)
    raise AssertionError(f"Job {job_id} không kết thúc trong {timeout}s")


def test_health(client):
    r = client.get("/api/health")
    assert r.status_code == 200
    assert r.json()["status"] == "ok"


def test_index_page(client):
    r = client.get("/")
    assert r.status_code == 200
    assert "Build JAR" in r.text


def test_unknown_job_404(client):
    assert client.get("/api/jobs/deadbeef").status_code == 404


def test_reject_non_zip_upload(client):
    r = client.post(
        "/api/jobs",
        files={"file": ("plugin.jar", io.BytesIO(b"x"), "application/java-archive")},
    )
    assert r.status_code == 400


def test_zip_without_build_file_fails_clearly(client):
    data = zip_bytes({"src/main/resources/plugin.yml": "name: X\n"})
    r = client.post("/api/jobs", files={"file": ("empty.zip", io.BytesIO(data), "application/zip")})
    assert r.status_code == 200, r.text
    job = wait_until_finished(client, r.json()["id"])
    assert job["status"] == "failed"
    assert "Không tìm thấy file build" in job["error"]
    assert job["status_label"] == "Thất bại"


def test_path_traversal_zip_fails(client):
    data = zip_bytes({"../evil.txt": "x", "pom.xml": "<project/>"})
    r = client.post("/api/jobs", files={"file": ("evil.zip", io.BytesIO(data), "application/zip")})
    assert r.status_code == 200, r.text
    job = wait_until_finished(client, r.json()["id"])
    assert job["status"] == "failed"
    assert "Zip Slip" in job["error"]


def test_no_jar_download_when_failed(client):
    data = zip_bytes({"README.txt": "hi"})
    r = client.post("/api/jobs", files={"file": ("x.zip", io.BytesIO(data), "application/zip")})
    job_id = r.json()["id"]
    job = wait_until_finished(client, job_id)
    assert job["status"] == "failed"
    assert client.get(f"/api/jobs/{job_id}/jar").status_code == 409


def test_log_download_after_failure(client):
    data = zip_bytes({"README.txt": "hi"})
    r = client.post("/api/jobs", files={"file": ("x.zip", io.BytesIO(data), "application/zip")})
    job_id = r.json()["id"]
    wait_until_finished(client, job_id)
    log_r = client.get(f"/api/jobs/{job_id}/log")
    assert log_r.status_code == 200
    assert "LỖI" in log_r.text


def test_sse_stream_snapshot_no_duplicate_logs(client):
    data = zip_bytes({"README.txt": "hi"})
    r = client.post("/api/jobs", files={"file": ("x.zip", io.BytesIO(data), "application/zip")})
    job_id = r.json()["id"]
    wait_until_finished(client, job_id)
    with client.stream("GET", f"/api/jobs/{job_id}/stream") as resp:
        assert resp.status_code == 200
        body = "".join(resp.iter_text())
    assert "event: snapshot" in body
    assert '"status": "failed"' in body
    # Dòng LỖI chỉ xuất hiện trong snapshot, không bị replay thành event log trùng.
    assert body.count("event: log") == 0


def test_rate_limit_when_enabled(client, monkeypatch):
    import app.main as main_module

    monkeypatch.setattr(main_module.settings, "enable_rate_limit", True)
    monkeypatch.setattr(main_module.settings, "rate_limit_per_minute", 2)
    main_module._upload_log.clear()

    data = zip_bytes({"README.txt": "hi"})
    for _ in range(2):
        r = client.post("/api/jobs", files={"file": ("x.zip", io.BytesIO(data), "application/zip")})
        assert r.status_code == 200
    r = client.post("/api/jobs", files={"file": ("x.zip", io.BytesIO(data), "application/zip")})
    assert r.status_code == 429
    main_module._upload_log.clear()


def test_list_jobs_endpoint(client):
    data = zip_bytes({"README.txt": "hi"})
    r = client.post(
        "/api/jobs",
        files={"file": ("hist.zip", io.BytesIO(data), "application/zip")},
    )
    assert r.status_code == 200, r.text
    job_id = r.json()["id"]
    job = wait_until_finished(client, job_id)
    assert job["status"] == "failed"

    r = client.get("/api/jobs?limit=5")
    assert r.status_code == 200
    jobs = r.json()
    assert isinstance(jobs, list) and len(jobs) >= 1
    entry = next((j for j in jobs if j["id"] == job_id), None)
    assert entry is not None
    assert entry["original_filename"] == "hist.zip"
    assert entry["status"] == "failed"
    assert entry["status_label"] == "Thất bại"
    assert "log_lines" not in entry  # bản tóm tắt không kèm log

    # limit bị kẹp trong [1, 100]
    assert client.get("/api/jobs?limit=0").status_code == 200
    assert client.get("/api/jobs?limit=9999").status_code == 200
