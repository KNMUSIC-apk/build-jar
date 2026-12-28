"""Chế độ cloud: đẩy source lên GitHub, build bằng GitHub Actions, tải JAR về.

Máy chủ build-jar KHÔNG cần JDK/Maven/Gradle — nó chỉ làm 3 việc nhẹ:
1. Đẩy source của project lên nhánh tạm `builds/<job-id>` trong repo cấu hình
   (GitHub Trees API, dựa trên tree của nhánh gốc — nhánh gốc chứa sẵn
   workflow .github/workflows/build-plugin.yml và scripts/cloud_build.py).
2. Chờ workflow run trên GitHub Actions hoàn tất (trong runner có thể có
   AI tự sửa lỗi nếu đặt secret AI_API_KEY ở GitHub).
3. Tải artifact JAR về, kiểm tra bằng bộ kiểm tra JAR sẵn có, xoá nhánh tạm.

Token GitHub chỉ đọc từ biến môi trường GITHUB_TOKEN ở máy chủ — không bao giờ
nằm trong app Android hay bản web.
"""
from __future__ import annotations

import asyncio
import base64
import io
import os
import zipfile
from pathlib import Path
from typing import TYPE_CHECKING

import httpx

from app import artifact as artifact_mod

if TYPE_CHECKING:
    from app.config import Settings
    from app.models import Job


ARTIFACT_NAME = "plugin-jar"
SKIP_DIRS = {".git", "target", "build", ".gradle", "node_modules", "__MACOSX", ".idea", ".kotlin"}
MAX_PUSH_FILE_BYTES = 50 * 1024 * 1024
MAX_PUSH_TOTAL_BYTES = 500 * 1024 * 1024


class GitHubError(RuntimeError):
    pass


def _error_message(resp: httpx.Response) -> str:
    try:
        msg = resp.json().get("message")
        if msg:
            return str(msg)
    except Exception:
        pass
    return resp.text[:300]


class GitHubClient:
    """Client tối thiểu cho GitHub Git Database + Actions API."""

    def __init__(self, token: str, repo: str, transport: httpx.BaseTransport | None = None):
        owner, sep, name = repo.partition("/")
        if not sep or not owner or not name:
            raise GitHubError(
                "GITHUB_REPO phải có dạng 'owner/repo' (ví dụ KNMUSIC-apk/build-jar)."
            )
        self.repo = repo
        self._http = httpx.Client(
            base_url="https://api.github.com",
            timeout=60.0,
            follow_redirects=True,
            transport=transport,
            headers={
                "Authorization": f"Bearer {token}",
                "Accept": "application/vnd.github+json",
                "X-GitHub-Api-Version": "2022-11-28",
                "User-Agent": "build-jar",
            },
        )

    def close(self) -> None:
        self._http.close()

    def _call(self, method: str, path: str, **kwargs) -> httpx.Response:
        try:
            resp = self._http.request(method, path, **kwargs)
        except httpx.HTTPError as e:
            raise GitHubError(f"Lỗi kết nối GitHub API: {e}") from e
        if resp.status_code == 403:
            raise GitHubError(
                f"GitHub API {method} {path} trả lỗi 403: {_error_message(resp)}. "
                "Token GitHub thiếu quyền ghi vào repo. Với fine-grained token: "
                "chọn repo này, đặt Contents = Read and write và Actions = Read and write. "
                "Với classic token: tick scope 'repo'. Sau khi sửa, cập nhật "
                "GITHUB_TOKEN trên Render rồi mở /api/github-check để kiểm tra."
            )
        if resp.status_code >= 400:
            raise GitHubError(
                f"GitHub API {method} {path} trả lỗi {resp.status_code}: {_error_message(resp)}"
            )
        return resp

    def _json(self, method: str, path: str, **kwargs):
        return self._call(method, path, **kwargs).json()

    # --- Git Database API ---
    def get_branch_sha(self, branch: str) -> str:
        data = self._json("GET", f"/repos/{self.repo}/git/ref/heads/{branch}")
        return data["object"]["sha"]

    def get_commit_tree(self, commit_sha: str) -> str:
        data = self._json("GET", f"/repos/{self.repo}/git/commits/{commit_sha}")
        return data["tree"]["sha"]

    def create_blob(self, content: bytes) -> str:
        data = self._json(
            "POST",
            f"/repos/{self.repo}/git/blobs",
            json={"content": base64.b64encode(content).decode("ascii"), "encoding": "base64"},
        )
        return data["sha"]

    def create_tree(self, base_tree: str, entries: list[dict]) -> str:
        data = self._json(
            "POST",
            f"/repos/{self.repo}/git/trees",
            json={"base_tree": base_tree, "tree": entries},
        )
        return data["sha"]

    def create_commit(self, tree_sha: str, parents: list[str], message: str) -> str:
        data = self._json(
            "POST",
            f"/repos/{self.repo}/git/commits",
            json={"message": message, "tree": tree_sha, "parents": parents},
        )
        return data["sha"]

    def create_ref(self, ref: str, sha: str) -> None:
        self._call("POST", f"/repos/{self.repo}/git/refs", json={"ref": ref, "sha": sha})

    def delete_ref(self, branch: str) -> None:
        self._call("DELETE", f"/repos/{self.repo}/git/refs/heads/{branch}")

    # --- Actions API ---
    def list_runs(self, branch: str) -> list[dict]:
        data = self._json(
            "GET",
            f"/repos/{self.repo}/actions/runs",
            params={"branch": branch, "per_page": 10},
        )
        return data.get("workflow_runs", [])

    def list_artifacts(self, run_id: int) -> list[dict]:
        data = self._json("GET", f"/repos/{self.repo}/actions/runs/{run_id}/artifacts")
        return data.get("artifacts", [])

    def download_artifact_zip(self, artifact_id: int) -> bytes:
        return self._call("GET", f"/repos/{self.repo}/actions/artifacts/{artifact_id}/zip").content

    def get_run_jobs(self, run_id: int) -> list[dict]:
        data = self._json("GET", f"/repos/{self.repo}/actions/runs/{run_id}/jobs")
        return data.get("jobs", [])

    def download_job_logs_zip(self, job_id: int) -> bytes:
        return self._call("GET", f"/repos/{self.repo}/actions/jobs/{job_id}/logs").content


def check_github_access(
    token: str, repo: str, transport: httpx.BaseTransport | None = None
) -> dict:
    """Kiểm tra token GitHub có quyền cần thiết không (không trả về token)."""
    token = (token or "").strip()
    repo = (repo or "").strip()
    result: dict = {
        "token_configured": bool(token),
        "repo": repo,
        "ok": False,
    }
    if not token or not repo:
        result["hint"] = (
            "Cần đặt GITHUB_TOKEN và GITHUB_REPO (owner/repo) trong Environment "
            "của service trên Render."
        )
        return result

    client = GitHubClient(token, repo, transport=transport)
    try:
        repo_resp = client._http.get(f"/repos/{repo}")
        scopes = repo_resp.headers.get("x-oauth-scopes")
        result["token_type"] = "classic" if scopes is not None else "fine-grained"
        if scopes is not None:
            result["scopes"] = [s.strip() for s in scopes.split(",") if s.strip()]
        result["repo_status"] = repo_resp.status_code
        if repo_resp.is_success:
            data = repo_resp.json()
            result["private"] = data.get("private")
            result["default_branch"] = data.get("default_branch")
            perms = data.get("permissions") or {}
            result["user_permissions"] = {
                k: bool(perms.get(k))
                for k in ("admin", "maintain", "push", "triage", "pull")
            }
        else:
            result["repo_error"] = f"{repo_resp.status_code}: {_error_message(repo_resp)}"

        probe = base64.b64encode(b"build-jar permission probe").decode("ascii")
        blob_resp = client._http.post(
            f"/repos/{repo}/git/blobs",
            json={"content": probe, "encoding": "base64"},
        )
        result["contents_write"] = blob_resp.is_success
        if not blob_resp.is_success:
            result["contents_write_error"] = (
                f"{blob_resp.status_code}: {_error_message(blob_resp)}"
            )

        runs_resp = client._http.get(
            f"/repos/{repo}/actions/runs", params={"per_page": 1}
        )
        result["actions_read"] = runs_resp.is_success
        if not runs_resp.is_success:
            result["actions_read_error"] = (
                f"{runs_resp.status_code}: {_error_message(runs_resp)}"
            )

        result["ok"] = bool(result["contents_write"] and result["actions_read"])
        if not result["ok"]:
            result["hint"] = (
                "Sửa quyền token GitHub: fine-grained token cần chọn đúng repo "
                f"{repo} với Contents = Read and write và Actions = Read and write; "
                "classic token cần scope 'repo'. Tạo token mới dưới tài khoản sở hữu "
                "repo, cập nhật GITHUB_TOKEN trong Environment trên Render rồi thử lại."
            )
        return result
    except GitHubError as e:
        result["error"] = str(e)
        return result
    finally:
        client.close()


def collect_push_files(project_root: str) -> list[tuple[str, Path]]:
    """Liệt kê file source cần đẩy lên GitHub (bỏ thư mục build/ rác)."""
    root = Path(project_root)
    files: list[tuple[str, Path]] = []
    total = 0
    for dirpath, dirs, filenames in os.walk(root):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for fn in sorted(filenames):
            path = Path(dirpath) / fn
            rel = path.relative_to(root).as_posix()
            size = path.stat().st_size
            if size > MAX_PUSH_FILE_BYTES:
                raise GitHubError(
                    f"File '{rel}' quá lớn để đẩy lên GitHub ({size} bytes). "
                    "Hãy loại file này khỏi ZIP source."
                )
            total += size
            if total > MAX_PUSH_TOTAL_BYTES:
                raise GitHubError(
                    "Tổng dung lượng source vượt giới hạn đẩy lên GitHub "
                    f"({MAX_PUSH_TOTAL_BYTES} bytes)."
                )
            files.append((rel, path))
    if not files:
        raise GitHubError("Không có file source nào để đẩy lên GitHub.")
    return files


def push_source(
    client: GitHubClient,
    *,
    base_ref: str,
    branch: str,
    project_root: str,
    job_id: str,
) -> str:
    """Đẩy toàn bộ source lên nhánh tạm, trả về commit SHA."""
    files = collect_push_files(project_root)
    base_sha = client.get_branch_sha(base_ref)
    base_tree = client.get_commit_tree(base_sha)

    entries: list[dict] = []
    for rel, path in files:
        blob_sha = client.create_blob(path.read_bytes())
        mode = "100755" if os.access(path, os.X_OK) else "100644"
        entries.append({"path": rel, "mode": mode, "type": "blob", "sha": blob_sha})

    tree_sha = client.create_tree(base_tree, entries)
    commit_sha = client.create_commit(
        tree_sha, [base_sha], f"build-jar: build job {job_id}"
    )
    client.create_ref(f"refs/heads/{branch}", commit_sha)
    return commit_sha


def collect_run_log_lines(client: GitHubClient, run_id: int, max_lines: int = 1500) -> list[str]:
    """Lấy log text của các job trong run (best-effort, có thể rỗng)."""
    lines: list[str] = []
    for job in client.get_run_jobs(run_id):
        try:
            data = client.download_job_logs_zip(job["id"])
        except Exception:
            continue
        with zipfile.ZipFile(io.BytesIO(data)) as zf:
            for name in sorted(zf.namelist()):
                if name.endswith(".txt"):
                    lines.extend(
                        zf.read(name).decode("utf-8", "replace").splitlines()
                    )
    return lines[-max_lines:]


def extract_jars_from_zip(data: bytes, dest_dir: Path) -> list[str]:
    """Giải nén các file .jar trong artifact zip về dest_dir (chống path traversal).

    Giữ nguyên tên file gốc; chỉ thêm tiền tố số khi trùng tên.
    """
    dest_dir.mkdir(parents=True, exist_ok=True)
    jar_paths: list[str] = []
    used_names: set[str] = set()
    counter = 0
    with zipfile.ZipFile(io.BytesIO(data)) as zf:
        for name in zf.namelist():
            if name.endswith("/") or not name.lower().endswith(".jar"):
                continue
            if os.path.isabs(name) or ".." in Path(name).parts:
                continue
            counter += 1
            file_name = Path(name).name
            if file_name in used_names:
                file_name = f"{counter:02d}-{file_name}"
            used_names.add(file_name)
            target = dest_dir / file_name
            target.write_bytes(zf.read(name))
            jar_paths.append(str(target))
    return jar_paths


async def build_on_github(
    job: "Job",
    settings: "Settings",
    client_factory=GitHubClient,
) -> tuple[str, str, int]:
    """Build trên GitHub Actions. Trả về (jar_path, jar_name, jar_size)."""
    token = (settings.github_token or "").strip()
    repo = (settings.github_repo or "").strip()
    if not token or not repo:
        raise RuntimeError(
            "Build trên GitHub Actions cần cấu hình GITHUB_TOKEN và "
            "GITHUB_REPO (owner/repo) trên máy chủ. Xem mục 'Cài đặt' trong README."
        )

    branch = f"builds/{job.id}"
    client = client_factory(token, repo)
    try:
        await job.add_log(
            f"☁ Chế độ cloud: đẩy source lên GitHub {repo} (nhánh {branch}) "
            "để GitHub Actions build bằng JDK thật…"
        )
        commit_sha = await asyncio.to_thread(
            push_source,
            client,
            base_ref=settings.github_base_ref,
            branch=branch,
            project_root=job.project_root or "",
            job_id=job.id,
        )
        await job.add_log(
            f"Đã đẩy source lên GitHub (commit {commit_sha[:7]}). "
            "Đang chờ GitHub Actions build (trong runner có thể có AI tự sửa lỗi)…"
        )

        # --- Chờ workflow hoàn tất ---
        run: dict | None = None
        waited = 0
        last_status: str | None = None
        while True:
            runs = await asyncio.to_thread(client.list_runs, branch)
            run = next((r for r in runs if r.get("head_sha") == commit_sha), None)
            if run is not None:
                status = run.get("status") or ""
                if status != last_status:
                    last_status = status
                    await job.add_log(f"GitHub Actions: {status}…")
                if status == "completed":
                    break
            if waited >= settings.github_timeout_seconds:
                raise RuntimeError(
                    f"Chờ GitHub Actions quá {settings.github_timeout_seconds}s "
                    "mà chưa xong. Xem tiến trình tại tab Actions của repo."
                )
            await asyncio.sleep(settings.github_poll_interval_seconds)
            waited += settings.github_poll_interval_seconds

        # --- Lấy log chi tiết của run (kể cả khi fail) ---
        try:
            log_lines = await asyncio.to_thread(
                collect_run_log_lines, client, run["id"]
            )
        except Exception:
            log_lines = []
        for line in log_lines:
            await job.add_log(line)

        if run.get("conclusion") != "success":
            raise RuntimeError(
                f"Build trên GitHub Actions thất bại (kết luận: {run.get('conclusion')}). "
                "Xem log ở trên hoặc tại tab Actions của repo."
            )

        # --- Tải artifact JAR ---
        artifacts = await asyncio.to_thread(client.list_artifacts, run["id"])
        chosen_art = next(
            (a for a in artifacts if a.get("name") == ARTIFACT_NAME), None
        )
        if chosen_art is None and artifacts:
            chosen_art = artifacts[0]
        if chosen_art is None:
            raise RuntimeError(
                "GitHub Actions build xong nhưng không có artifact JAR nào để tải về."
            )

        data = await asyncio.to_thread(
            client.download_artifact_zip, chosen_art["id"]
        )
        dest_dir = Path(job.job_dir) / "cloud-jars"
        jar_paths = await asyncio.to_thread(
            extract_jars_from_zip, data, dest_dir
        )
        if not jar_paths:
            raise RuntimeError("Artifact từ GitHub Actions không chứa file JAR nào.")
        chosen = await asyncio.to_thread(artifact_mod.select_artifact, jar_paths)
        await job.add_log(
            f"Đã tải JAR từ GitHub Actions: {chosen.name} ({chosen.size} bytes) "
            "và kiểm tra hợp lệ (plugin.yml + class đã compile)."
        )
        return chosen.path, chosen.name, chosen.size
    finally:
        if settings.github_delete_branch:
            try:
                await asyncio.to_thread(client.delete_ref, branch)
            except Exception:
                pass
        try:
            client.close()
        except Exception:
            pass
