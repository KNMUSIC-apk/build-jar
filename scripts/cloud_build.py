#!/usr/bin/env python3
"""Build plugin trên GitHub Actions runner, kèm AI tự sửa lỗi (tuỳ chọn).

Được workflow .github/workflows/build-plugin.yml gọi. Thư mục làm việc là
root của repo (source plugin do máy chủ build-jar đẩy lên nhánh builds/<job>).

- Nhận diện Maven/Gradle như máy chủ: ưu tiên wrapper (mvnw/gradlew).
- Build fail + có AI_API_KEY (GitHub Secret) → gửi log lỗi + source liên quan
  cho LLM (chuẩn OpenAI-compatible), áp dụng patch file nó trả về, build lại.
  Số lần lặp do AI_MAX_ATTEMPTS (mặc định 2). Không có key → fail ngay như thường.
- Build thành công → copy JAR (loại sources/javadoc/tests/original) vào artifact-out/.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import urllib.request
from pathlib import Path

SKIP_DIRS = {".git", "target", "build", ".gradle", "node_modules", "__MACOSX", ".idea"}
TEXT_SUFFIXES = {
    ".java", ".kt", ".kts", ".xml", ".yml", ".yaml",
    ".gradle", ".properties", ".json", ".md", ".txt", ".html",
}
MAX_SOURCE_CHARS = 110_000
MAX_LOG_CHARS = 25_000
AUX_JAR_SUFFIXES = ("-sources.jar", "-javadoc.jar", "-tests.jar")


def detect_build(workspace: Path) -> list[str]:
    """Trả về lệnh build, ưu tiên wrapper nếu có."""
    if (workspace / "pom.xml").is_file():
        wrapper = workspace / "mvnw"
        if wrapper.is_file():
            wrapper.chmod(wrapper.stat().st_mode | 0o755)
            return ["./mvnw", "-B", "-ntp", "clean", "package"]
        return ["mvn", "-B", "-ntp", "clean", "package"]
    if (workspace / "build.gradle").is_file() or (
        workspace / "build.gradle.kts"
    ).is_file():
        wrapper = workspace / "gradlew"
        if wrapper.is_file():
            wrapper.chmod(wrapper.stat().st_mode | 0o755)
            return ["./gradlew", "--no-daemon", "build"]
        return ["gradle", "--no-daemon", "build"]
    raise SystemExit(
        "❌ Không tìm thấy pom.xml/build.gradle(.kts) trong source — "
        "không tự bịa build script."
    )


def run_build(cmd: list[str], workspace: Path, log_path: Path) -> int:
    print(f"$ {' '.join(cmd)}", flush=True)
    with open(log_path, "w", encoding="utf-8") as logf:
        proc = subprocess.run(
            cmd, cwd=workspace, stdout=logf, stderr=subprocess.STDOUT
        )
    try:
        tail = log_path.read_text(encoding="utf-8", errors="replace")[-4000:]
        print(tail, flush=True)
    except OSError:
        pass
    return proc.returncode


def collect_sources(workspace: Path, max_chars: int = MAX_SOURCE_CHARS) -> str:
    """Gom source text để gửi cho AI (có giới hạn tổng kích thước)."""
    parts: list[str] = []
    total = 0
    for dirpath, dirs, files in os.walk(workspace):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for fn in sorted(files):
            path = Path(dirpath) / fn
            if path.suffix.lower() not in TEXT_SUFFIXES:
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            rel = path.relative_to(workspace).as_posix()
            chunk = f"\n===== FILE: {rel} =====\n{text}"
            if total + len(chunk) > max_chars:
                remaining = max_chars - total
                if remaining > 500:
                    parts.append(chunk[:remaining])
                return "".join(parts)
            parts.append(chunk)
            total += len(chunk)
    return "".join(parts)


def call_ai(base_url: str, api_key: str, model: str, prompt: str, timeout: int = 240) -> str:
    """Gọi chat completions chuẩn OpenAI-compatible bằng urllib thuần."""
    payload = {
        "model": model,
        "temperature": 0,
        "messages": [
            {
                "role": "system",
                "content": "You are a senior Java/Minecraft plugin developer. Fix the build.",
            },
            {"role": "user", "content": prompt},
        ],
    }
    req = urllib.request.Request(
        base_url.rstrip("/") + "/chat/completions",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {api_key}",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    return data["choices"][0]["message"]["content"]


def extract_json_patch(text: str) -> dict:
    """Trích JSON patch từ câu trả lời của AI (kể cả khi bị bọc trong code fence / văn xuôi)."""
    text = text.strip()
    fence = re.search(r"```(?:json)?\s*(.*?)```", text, re.S)
    if fence:
        text = fence.group(1).strip()
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("AI không trả về JSON patch hợp lệ.")
    patch = json.loads(text[start : end + 1])
    if not isinstance(patch, dict):
        raise ValueError("AI trả về JSON không phải object.")
    return patch


def _safe_target(root: Path, rel: str) -> Path | None:
    if not rel or Path(rel).is_absolute():
        return None
    target = (root / rel).resolve()
    # Chỉ chấp nhận đường dẫn nằm hoàn toàn bên trong workspace.
    if not str(target).startswith(str(root) + os.sep):
        return None
    return target


def apply_patches(workspace: Path, patch: dict) -> list[str]:
    """Áp dụng patch {files: {path: nội dung}, deleted: [path]} một cách an toàn."""
    root = workspace.resolve()
    applied: list[str] = []

    files = patch.get("files") or {}
    if not isinstance(files, dict):
        raise ValueError("Patch 'files' không hợp lệ.")
    for rel, content in files.items():
        if not isinstance(content, str):
            continue
        target = _safe_target(root, rel)
        if target is None:
            print(f"⚠ Bỏ qua đường dẫn không an toàn: {rel}")
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8")
        applied.append(rel)
        print(f"🤖 AI đã sửa/tạo: {rel}")

    for rel in patch.get("deleted") or []:
        if not isinstance(rel, str):
            continue
        target = _safe_target(root, rel)
        if target is None:
            print(f"⚠ Bỏ qua đường dẫn không an toàn: {rel}")
            continue
        if target.is_file():
            target.unlink()
            applied.append(rel)
            print(f"🤖 AI đã xoá: {rel}")
    return applied


def collect_jars(workspace: Path) -> list[Path]:
    """Tìm JAR kết quả trong target/ hoặc build/libs/, loại JAR phụ trợ."""
    jars: list[Path] = []
    for sub in ("target", "build/libs"):
        base = workspace / sub
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*.jar")):
            low = path.name.lower()
            if any(low.endswith(s) for s in AUX_JAR_SUFFIXES):
                continue
            if low.startswith("original-"):
                continue
            jars.append(path)
    return jars


KNOWN_IMPORT_FIXES = [
    # Adventure 4.14+: Placeholder chuyển từ package minimessage sang tag.resolver.
    (
        "import net.kyori.adventure.text.minimessage.Placeholder;",
        "import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;",
    ),
]


def apply_known_fixes(workspace: Path) -> list[str]:
    """Áp dụng các sửa đổi tương thích API đã biết trước khi build (codemod nhỏ)."""
    changed: list[str] = []
    for path in sorted(workspace.rglob("*.java")):
        rel = path.relative_to(workspace)
        if any(part in SKIP_DIRS for part in rel.parts):
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError):
            continue
        new_text = text
        for old, new in KNOWN_IMPORT_FIXES:
            new_text = new_text.replace(old, new)
        if new_text != text:
            path.write_text(new_text, encoding="utf-8")
            changed.append(rel.as_posix())
    return changed


def main() -> int:
    workspace = Path.cwd()
    cmd = detect_build(workspace)

    fixed = apply_known_fixes(workspace)
    if fixed:
        print(f"🔧 Codemod tương thích API đã áp dụng cho: {', '.join(fixed)}")

    api_key = os.environ.get("AI_API_KEY", "").strip()
    base_url = os.environ.get("AI_BASE_URL", "https://api.openai.com/v1")
    model = os.environ.get("AI_MODEL", "gpt-4o-mini")
    try:
        max_ai = max(0, int(os.environ.get("AI_MAX_ATTEMPTS", "2")))
    except ValueError:
        max_ai = 2

    attempts = 1 + max_ai if api_key else 1
    if api_key:
        print(f"🤖 AI auto-fix bật: model={model}, tối đa {max_ai} lần sửa.")
    else:
        print("AI auto-fix tắt (không có AI_API_KEY) — build 1 lần như thường.")

    log_path = workspace / "build-output.log"

    for attempt in range(1, attempts + 1):
        print(f"===== Build attempt {attempt}/{attempts}: {' '.join(cmd)} =====", flush=True)
        rc = run_build(cmd, workspace, log_path)
        if rc == 0:
            jars = collect_jars(workspace)
            if not jars:
                print("❌ Build xong nhưng không tìm thấy JAR trong target/ hoặc build/libs/.")
                return 1
            out = workspace / "artifact-out"
            out.mkdir(exist_ok=True)
            for jar in jars:
                (out / jar.name).write_bytes(jar.read_bytes())
            print(f"✅ BUILD_OK jars={[j.name for j in jars]}")
            return 0

        print(f"❌ Build attempt {attempt} thất bại (exit {rc}).")
        if attempt >= attempts:
            break

        log_tail = log_path.read_text(encoding="utf-8", errors="replace")[-MAX_LOG_CHARS:]
        prompt = (
            "The Minecraft plugin build failed. Below is the build log tail and "
            "the project sources.\n"
            "Return ONLY a JSON object (no prose) of the form "
            '{"files": {"relative/path": "full new content of the file"}, '
            '"deleted": ["relative/path"], "notes": "short explanation"} '
            "containing ONLY the files to create/replace (full contents) or delete "
            "to fix the build. Fix compile errors and broken build configuration "
            "(pom.xml / build.gradle / build.gradle.kts), and make sure "
            "plugin.yml or paper-plugin.yml from src/main/resources ends up in the JAR.\n\n"
            f"===== BUILD LOG (tail) =====\n{log_tail}\n\n"
            f"===== SOURCES =====\n{collect_sources(workspace)}"
        )
        print("🤖 Đang hỏi AI sửa lỗi…", flush=True)
        try:
            reply = call_ai(base_url, api_key, model, prompt)
            patch = extract_json_patch(reply)
            applied = apply_patches(workspace, patch)
            notes = patch.get("notes") or ""
            print(f"🤖 AI fix xong ({notes}); số file đã áp dụng: {len(applied)}")
            if not applied:
                print("AI không đề xuất thay đổi file nào — dừng vòng lặp.")
                break
        except Exception as e:  # noqa: BLE001
            print(f"❌ AI fix thất bại: {e}")
            break

    print("❌ BUILD_FAILED sau mọi lần thử.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
