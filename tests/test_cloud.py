"""Test chế độ cloud: đẩy source lên GitHub, chờ Actions, tải JAR (mock API).

Không gọi mạng thật: GitHub API được giả lập bằng httpx.MockTransport.
"""
import asyncio
import importlib.util
import io
import json
import os
import tempfile
import time
import zipfile
from pathlib import Path

os.environ.setdefault("WORK_DIR", tempfile.mkdtemp(prefix="build-jar-cloud-test-"))

import httpx
import pytest

from app import cloud
from app.cloud import GitHubClient, GitHubError
from app.config import Settings
from app.models import Job

JAR_BYTES = None  # tạo ở dưới


def _make_jar_bytes() -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("plugin.yml", "name: Test\nversion: '1.0'\nmain: com.example.Main\n")
        zf.writestr("com/example/Main.class", b"\xca\xfe\xba\xbe" + b"\x00" * 100)
    return buf.getvalue()


def _zip_bytes(entries: dict[str, bytes]) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        for name, data in entries.items():
            zf.writestr(name, data)
    return buf.getvalue()


JAR_BYTES = _make_jar_bytes()


class FakeGitHub:
    """Giả lập GitHub Git Database + Actions API đủ cho một vòng build cloud."""

    def __init__(self, *, conclusion="success", complete_after=2, fail_auth=False):
        self.conclusion = conclusion
        self.complete_after = complete_after
        self.fail_auth = fail_auth
        self.runs_calls = 0
        self.blob_count = 0
        self.tree_entries: list[dict] = []
        self.deleted = False
        self.commit_sha = "commit999"

    def __call__(self, request: httpx.Request) -> httpx.Response:
        path = request.url.path
        method = request.method

        if self.fail_auth and path.endswith("/git/blobs"):
            return httpx.Response(401, json={"message": "Bad credentials"})
        if path.endswith("/git/ref/heads/main"):
            return httpx.Response(200, json={"object": {"sha": "base123"}})
        if path.endswith("/git/commits/base123"):
            return httpx.Response(200, json={"tree": {"sha": "tree123"}})
        if path.endswith("/git/blobs"):
            self.blob_count += 1
            return httpx.Response(201, json={"sha": f"blob{self.blob_count}"})
        if path.endswith("/git/trees"):
            self.tree_entries = json.loads(request.content)["tree"]
            return httpx.Response(201, json={"sha": "newtree"})
        if path.endswith("/git/commits"):
            return httpx.Response(201, json={"sha": self.commit_sha})
        if method == "POST" and path.endswith("/git/refs"):
            return httpx.Response(201, json={})
        if method == "DELETE" and path.endswith("/git/refs/heads/builds/job1"):
            self.deleted = True
            return httpx.Response(204)
        if path.endswith("/actions/runs"):
            self.runs_calls += 1
            completed = self.runs_calls > self.complete_after
            return httpx.Response(200, json={
                "workflow_runs": [{
                    "id": 42,
                    "head_sha": self.commit_sha,
                    "status": "completed" if completed else "in_progress",
                    "conclusion": self.conclusion if completed else None,
                }]
            })
        if path.endswith("/actions/runs/42/artifacts"):
            return httpx.Response(200, json={"artifacts": [{"id": 7, "name": "plugin-jar"}]})
        if path.endswith("/actions/artifacts/7/zip"):
            return httpx.Response(200, content=_zip_bytes({"plugin.jar": JAR_BYTES}))
        if path.endswith("/actions/runs/42/jobs"):
            return httpx.Response(200, json={"jobs": [{"id": 99}]})
        if path.endswith("/actions/jobs/99/logs"):
            return httpx.Response(
                200, content=_zip_bytes({"0_build.txt": b"line1\nBUILD_MARKER\nline3\n"})
            )
        return httpx.Response(404, json={"message": f"unhandled {method} {path}"})


def make_job(tmp_path: Path) -> Job:
    job = Job(
        id="job1",
        original_filename="src.zip",
        safe_filename="src.zip",
        file_size=100,
        work_root=str(tmp_path),
    )
    root = Path(job.extract_dir)
    (root / "src/main/resources").mkdir(parents=True, exist_ok=True)
    (root / "src/main/java/com/example").mkdir(parents=True, exist_ok=True)
    (root / "pom.xml").write_text("<project/>")
    mvnw = root / "mvnw"
    mvnw.write_text("#!/bin/sh\n")
    mvnw.chmod(0o755)
    (root / "src/main/resources/plugin.yml").write_text("name: T\n")
    (root / "src/main/java/com/example/Main.java").write_text("class Main {}")
    # Thư mục build phải bị bỏ qua khi đẩy lên GitHub.
    (root / "target").mkdir()
    (root / "target/ignored.jar").write_bytes(b"junk")
    job.project_root = job.extract_dir
    return job


def make_settings() -> Settings:
    return Settings(
        github_token="test-token",
        github_repo="o/r",
        github_poll_interval_seconds=0,
        github_timeout_seconds=60,
        github_delete_branch=True,
    )


def factory_for(fake: FakeGitHub):
    return lambda token, repo: GitHubClient(
        token, repo, transport=httpx.MockTransport(fake)
    )


def test_cloud_build_success(tmp_path):
    fake = FakeGitHub()
    job = make_job(tmp_path)

    jar_path, jar_name, jar_size = asyncio.run(
        cloud.build_on_github(job, make_settings(), client_factory=factory_for(fake))
    )

    assert jar_name == "plugin.jar"
    assert jar_size == len(JAR_BYTES)
    assert Path(jar_path).is_file()

    paths = [e["path"] for e in fake.tree_entries]
    assert "pom.xml" in paths
    assert "src/main/java/com/example/Main.java" in paths
    assert not any(p.startswith("target/") for p in paths)
    mvnw_entry = next(e for e in fake.tree_entries if e["path"] == "mvnw")
    assert mvnw_entry["mode"] == "100755"

    assert fake.deleted is True
    log_text = "\n".join(job.log_lines)
    assert "BUILD_MARKER" in log_text  # log từ GitHub Actions được đưa vào


def test_cloud_build_failure(tmp_path):
    fake = FakeGitHub(conclusion="failure", complete_after=0)
    job = make_job(tmp_path)

    with pytest.raises(RuntimeError, match="GitHub Actions thất bại"):
        asyncio.run(
            cloud.build_on_github(
                job, make_settings(), client_factory=factory_for(fake)
            )
        )
    assert any("BUILD_MARKER" in line for line in job.log_lines)


def test_cloud_build_auth_error(tmp_path):
    fake = FakeGitHub(fail_auth=True)
    job = make_job(tmp_path)

    with pytest.raises(GitHubError, match="401"):
        asyncio.run(
            cloud.build_on_github(
                job, make_settings(), client_factory=factory_for(fake)
            )
        )


def test_cloud_mode_without_token_clear_error(tmp_path):
    job = make_job(tmp_path)
    settings = Settings(github_token="", github_repo="")
    with pytest.raises(RuntimeError, match="GITHUB_TOKEN"):
        asyncio.run(cloud.build_on_github(job, settings))


def test_collect_push_files_skips_build_dirs(tmp_path):
    job = make_job(tmp_path)
    files = cloud.collect_push_files(job.project_root)
    rels = [rel for rel, _ in files]
    assert "pom.xml" in rels
    assert not any(r.startswith("target/") for r in rels)


# ----------------------------------------------------------------------
# scripts/cloud_build.py (chạy trên GitHub Actions runner)
# ----------------------------------------------------------------------

def load_cloud_build():
    path = Path(__file__).resolve().parent.parent / "scripts" / "cloud_build.py"
    spec = importlib.util.spec_from_file_location("cloud_build", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_cloud_build_script_apply_patches_safely(tmp_path):
    cb = load_cloud_build()
    (tmp_path / "gone.txt").write_text("old")
    patch = {
        "files": {
            "src/New.java": "class New {}",
            "../evil.java": "evil",
            "/abs.java": "evil",
        },
        "deleted": ["gone.txt"],
    }
    applied = cb.apply_patches(tmp_path, patch)
    assert (tmp_path / "src/New.java").read_text() == "class New {}"
    assert not (tmp_path / "gone.txt").exists()
    assert not (tmp_path.parent / "evil.java").exists()
    assert applied == ["src/New.java", "gone.txt"]


def test_cloud_build_script_extract_json_patch():
    cb = load_cloud_build()
    text = 'Đây là bản sửa:\n```json\n{"files": {"a.java": "x"}, "notes": "fix"}\n```\nXong.'
    patch = cb.extract_json_patch(text)
    assert patch["files"] == {"a.java": "x"}


def test_cloud_build_script_detect_and_jars(tmp_path):
    cb = load_cloud_build()
    with pytest.raises(SystemExit):
        cb.detect_build(tmp_path)

    (tmp_path / "pom.xml").write_text("<project/>")
    assert cb.detect_build(tmp_path)[0] == "mvn"

    (tmp_path / "target").mkdir()
    (tmp_path / "target/app.jar").write_bytes(b"x")
    (tmp_path / "target/app-sources.jar").write_bytes(b"x")
    (tmp_path / "build/libs").mkdir(parents=True)
    (tmp_path / "build/libs/g.jar").write_bytes(b"x")
    names = sorted(p.name for p in cb.collect_jars(tmp_path))
    assert names == ["app.jar", "g.jar"]


def test_cloud_build_script_known_import_fix(tmp_path):
    cb = load_cloud_build()
    java = tmp_path / "src/main/java/com/example"
    java.mkdir(parents=True)
    f = java / "Msg.java"
    f.write_text(
        "import net.kyori.adventure.text.minimessage.Placeholder;\nclass Msg {}\n"
    )
    changed = cb.apply_known_fixes(tmp_path)
    assert changed == ["src/main/java/com/example/Msg.java"]
    assert "tag.resolver.Placeholder" in f.read_text()


def test_fix_run_task_timer_line_indicator():
    cb = load_cloud_build()
    line = (
        "        s.countdown = Bukkit.getScheduler().runTaskTimer("
        "plugin, task -> tickWarmup(s), 20L, 20L);"
    )
    fixed = cb.fix_run_task_timer_line(line)
    assert fixed is not None
    assert "s.countdown = task;" in fixed
    # Thân lambda trong block phải có dấu ; — thiếu là lỗi "';' expected".
    assert "tickWarmup(s);" in fixed
    assert "s.countdown = Bukkit" not in fixed

    # Không khớp pattern -> giữ nguyên (None)
    assert cb.fix_run_task_timer_line("        doSomething();") is None
    assert (
        cb.fix_run_task_timer_line(
            "        Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(), 20L, 20L);"
        )
        is None
    )


def test_fix_from_compiler_errors_void_bukkit_task(tmp_path):
    cb = load_cloud_build()
    java = tmp_path / "src/main/java/com/example"
    java.mkdir(parents=True)
    f = java / "Svc.java"
    f.write_text(
        "class Svc {\n"
        "    void start() {\n"
        "        s.countdown = Bukkit.getScheduler().runTaskTimer(plugin, task -> tick(s), 20L, 20L);\n"
        "    }\n"
        "}\n"
    )
    log = (
        "[ERROR] /home/runner/work/x/src/main/java/com/example/Svc.java:[3,57] "
        "incompatible types: void cannot be converted to "
        "org.bukkit.scheduler.BukkitTask\n"
    )
    fixes = cb.fix_from_compiler_errors(tmp_path, log)
    assert fixes and "runTaskTimer" in fixes[0]
    content = f.read_text()
    assert "s.countdown = task;" in content


def test_apply_known_fixes_covers_run_task_timer(tmp_path):
    cb = load_cloud_build()
    java = tmp_path / "src/main/java/com/example"
    java.mkdir(parents=True)
    f = java / "Svc.java"
    f.write_text(
        "class Svc { void start() { s.countdown = Bukkit.getScheduler().runTaskTimer("
        "plugin, task -> tick(s), 20L, 20L); } }\n"
        # Dòng trên viết liền trên 1 dòng có cả thân hàm — codemod chỉ sửa
        # dòng bắt đầu bằng phép gán ở đầu dòng, nên dùng bản đúng định dạng:
    )
    f.write_text(
        "class Svc {\n"
        "    void start() {\n"
        "        s.countdown = Bukkit.getScheduler().runTaskTimer(plugin, task -> tick(s), 20L, 20L);\n"
        "    }\n"
        "}\n"
    )
    changed = cb.apply_known_fixes(tmp_path)
    assert changed == ["src/main/java/com/example/Svc.java"]
    content = f.read_text()
    assert "s.countdown = task;" in content
    assert "tick(s);" in content


def test_build_plugin_workflow_yaml():
    import yaml

    path = (
        Path(__file__).resolve().parent.parent
        / ".github/workflows/build-plugin.yml"
    )
    data = yaml.safe_load(path.read_text())
    on = data.get("on") or data.get(True)
    assert "builds/**" in on["push"]["branches"]
    steps = data["jobs"]["build"]["steps"]
    runs = " ".join(s.get("run", "") for s in steps)
    assert "cloud_build.py" in runs


# ----------------------------------------------------------------------
# API: cloud mode thiếu token → job fail rõ ràng (không crash server)
# ----------------------------------------------------------------------

def test_api_cloud_mode_without_token_fails_clearly(monkeypatch):
    import app.config as config_module
    from app.main import app
    from fastapi.testclient import TestClient

    monkeypatch.setattr(config_module.settings, "github_token", "")
    monkeypatch.setattr(config_module.settings, "github_repo", "")

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("pom.xml", "<project/>")
        zf.writestr("src/main/resources/plugin.yml", "name: X\n")

    with TestClient(app) as client:
        r = client.post(
            "/api/jobs",
            files={"file": ("p.zip", io.BytesIO(buf.getvalue()), "application/zip")},
        )
        assert r.status_code == 200, r.text
        job_id = r.json()["id"]
        deadline = time.time() + 15
        job = None
        while time.time() < deadline:
            job = client.get(f"/api/jobs/{job_id}").json()
            if job["status"] in ("success", "failed"):
                break
            time.sleep(0.1)

    assert job is not None and job["status"] == "failed"
    assert "GITHUB_TOKEN" in job["error"]


# ----------------------------------------------------------------------
# Nâng cấp: codemod runTaskLater/runTask + mọi dạng getScheduler(),
# nhận diện phiên bản JDK, ưu tiên file lỗi khi thu thập source cho AI
# ----------------------------------------------------------------------

def test_fix_run_task_later_line():
    cb = load_cloud_build()
    line = (
        "        this.task = Bukkit.getScheduler().runTaskLater("
        "plugin, t -> finish(), 40L);"
    )
    fixed = cb.fix_run_task_timer_line(line)
    assert fixed is not None
    assert "this.task = t;" in fixed
    assert "finish();" in fixed
    assert "runTaskLater(plugin, t -> {" in fixed
    assert "}, 40L);" in fixed

    line2 = (
        "        handle = plugin.getServer().getScheduler().runTask("
        "plugin, t -> doOnce());"
    )
    fixed2 = cb.fix_run_task_timer_line(line2)
    assert fixed2 is not None
    assert "handle = t;" in fixed2
    assert "plugin.getServer().getScheduler().runTask(plugin, t -> {" in fixed2
    assert "});" in fixed2


def test_detect_jdk_version_from_pom(tmp_path):
    cb = load_cloud_build()
    (tmp_path / "pom.xml").write_text(
        "<project><properties><maven.compiler.release>17</maven.compiler.release>"
        "</properties></project>"
    )
    assert cb.detect_jdk_version(tmp_path) == "17"

    (tmp_path / "pom.xml").write_text(
        "<project><properties><java.version>21</java.version></properties></project>"
    )
    assert cb.detect_jdk_version(tmp_path) == "21"


def test_detect_jdk_version_from_paper_api(tmp_path):
    cb = load_cloud_build()
    (tmp_path / "pom.xml").write_text(
        "<project><dependencies><dependency>"
        "<groupId>io.papermc.paper</groupId><artifactId>paper-api</artifactId>"
        "<version>1.20.6-R0.1-SNAPSHOT</version>"
        "</dependency></dependencies></project>"
    )
    assert cb.detect_jdk_version(tmp_path) == "17"

    (tmp_path / "pom.xml").write_text(
        "<project><dependencies><dependency>"
        "<groupId>io.papermc.paper</groupId><artifactId>paper-api</artifactId>"
        "<version>1.21.4-R0.1-SNAPSHOT</version>"
        "</dependency></dependencies></project>"
    )
    assert cb.detect_jdk_version(tmp_path) == "21"


def test_detect_jdk_version_from_gradle_and_default(tmp_path):
    cb = load_cloud_build()
    (tmp_path / "build.gradle.kts").write_text(
        "java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }\n"
    )
    assert cb.detect_jdk_version(tmp_path) == "17"
    # Không khai báo gì -> mặc định 21
    empty = tmp_path / "empty"
    empty.mkdir()
    assert cb.detect_jdk_version(empty) == "21"


def test_collect_sources_priority_first(tmp_path):
    cb = load_cloud_build()
    (tmp_path / "AAA.java").write_text("class AAA {}")
    broken_dir = tmp_path / "src" / "main" / "java"
    broken_dir.mkdir(parents=True)
    broken = broken_dir / "Broken.java"
    broken.write_text("class Broken {}")
    log = "[ERROR] /home/runner/src/main/java/Broken.java:[1,1] boom\n"
    priority = cb.priority_files_from_log(tmp_path, log)
    assert priority == ["src/main/java/Broken.java"]

    sources = cb.collect_sources(
        tmp_path, max_chars=10_000, priority=priority
    )
    # File lỗi (dù tên đi sau AAA theo thứ tự chữ) phải đứng trước.
    assert sources.index("FILE: src/main/java/Broken.java") < sources.index(
        "FILE: AAA.java"
    )
