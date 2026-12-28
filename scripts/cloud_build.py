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


def collect_sources(
    workspace: Path,
    max_chars: int = MAX_SOURCE_CHARS,
    priority: list[str] | None = None,
) -> str:
    """Gom source text để gửi cho AI (có giới hạn tổng kích thước).

    Các file trong `priority` (thường là file mà javac báo lỗi) được đưa lên đầu
    để không bị cắt mất khi chạm giới hạn.
    """
    priority_set = set(priority or [])
    candidates: list[Path] = []
    for dirpath, dirs, files in os.walk(workspace):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for fn in sorted(files):
            path = Path(dirpath) / fn
            if path.suffix.lower() in TEXT_SUFFIXES:
                candidates.append(path)
    candidates.sort(
        key=lambda p: (
            0 if p.relative_to(workspace).as_posix() in priority_set else 1,
            p.relative_to(workspace).as_posix(),
        )
    )

    parts: list[str] = []
    total = 0
    for path in candidates:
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


def priority_files_from_log(workspace: Path, log_text: str) -> list[str]:
    """Danh sách file tương đối xuất hiện trong dòng lỗi [ERROR] của javac."""
    seen: list[str] = []
    for m in re.finditer(r"\[ERROR\]\s*(\S+?\.java)", log_text):
        reported = m.group(1)
        idx = reported.find("src/")
        rel = reported[idx:] if idx >= 0 else reported
        if rel not in seen:
            seen.append(rel)
    return seen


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
        new_lines: list[str] = []
        for ln in new_text.split("\n"):
            fixed_line = fix_run_task_timer_line(ln)
            new_lines.append(fixed_line if fixed_line is not None else ln)
        new_text = "\n".join(new_lines)
        if new_text != text:
            path.write_text(new_text, encoding="utf-8")
            changed.append(rel.as_posix())
    return changed


def _split_top_level_args(text: str) -> list[str]:
    """Tách đối số theo dấu phẩy ở cấp cao nhất (ngoài ngoặc và chuỗi ký tự)."""
    parts: list[str] = []
    depth_paren = depth_brace = depth_bracket = 0
    in_str = False
    in_char = False
    escaped = False
    start = 0
    for i, ch in enumerate(text):
        if escaped:
            escaped = False
            continue
        if ch == "\\" and (in_str or in_char):
            escaped = True
            continue
        if in_str:
            if ch == '"':
                in_str = False
            continue
        if in_char:
            if ch == "'":
                in_char = False
            continue
        if ch == '"':
            in_str = True
        elif ch == "'":
            in_char = True
        elif ch == "(":
            depth_paren += 1
        elif ch == ")":
            depth_paren -= 1
        elif ch == "{":
            depth_brace += 1
        elif ch == "}":
            depth_brace -= 1
        elif ch == "[":
            depth_bracket += 1
        elif ch == "]":
            depth_bracket -= 1
        elif ch == "," and depth_paren == depth_brace == depth_bracket == 0:
            parts.append(text[start:i])
            start = i + 1
    parts.append(text[start:])
    return [p.strip() for p in parts]


_RUN_TASK_TIMER_ASSIGN_RE = re.compile(
    r"^(?P<indent>[ \t]*)(?P<lhs>[A-Za-z_][\w.]*)\s*=\s*"
    # sched nhận mọi dạng kết thúc bằng .getScheduler():
    # Bukkit.getScheduler() / plugin.getServer().getScheduler() / getScheduler()...
    r"(?P<sched>[\w.()\[\]]+?\.getScheduler\(\))\."
    r"(?P<method>runTaskTimer|runTaskLater|runTask)\((?P<args>.*)\)\s*;[ \t]*$"
)


def fix_run_task_timer_line(line: str) -> str | None:
    """Sửa pattern gán kết quả runTaskTimer(Consumer) — API trả void trên Paper mới.

    Biến đổi:
        lhs = Bukkit.getScheduler().runTaskTimer(plugin, task -> body, d, p);
    thành:
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            lhs = task;
            body
        }, d, p);

    Cách này compile được cả khi hàm trả BukkitTask lẫn khi trả void.
    Chỉ áp dụng khi lambda có đúng 1 tham số tên đơn và thân là một biểu
    thức đơn. Không khớp → None (giữ nguyên code gốc).
    """
    m = _RUN_TASK_TIMER_ASSIGN_RE.match(line)
    if not m:
        return None
    args = _split_top_level_args(m.group("args"))
    # runTaskTimer(plugin, runnable, delay, period) = 4
    # runTaskLater(plugin, runnable, delay)          = 3
    # runTask(plugin, runnable)                      = 2
    expected = {"runTaskTimer": 4, "runTaskLater": 3, "runTask": 2}[m.group("method")]
    if len(args) != expected:
        return None
    lm = re.match(r"^([A-Za-z_]\w*)\s*->\s*(.+)$", args[1], re.S)
    if not lm:
        return None
    param, body = lm.group(1), lm.group(2).strip()
    if body.startswith("{"):
        return None
    # Thân lambda dạng biểu thức (vd `tick(s)`) khi chuyển sang block `{ ... }`
    # phải thành câu lệnh hoàn chỉnh — thiếu `;` sẽ lỗi biên dịch ';' expected.
    if not body.endswith(";"):
        body += ";"
    indent, lhs = m.group("indent"), m.group("lhs")
    sched, method = m.group("sched"), m.group("method")
    tail = ", ".join(args[2:])
    suffix = f", {tail}" if tail else ""
    return (
        f"{indent}{sched}.{method}({args[0]}, {param} -> {{\n"
        f"{indent}    {lhs} = {param};\n"
        f"{indent}    {body}\n"
        f"{indent}}}{suffix});"
    )


def fix_from_compiler_errors(workspace: Path, log_text: str) -> list[str]:
    """Sửa theo đúng lỗi biên dịch trong log (chỉ các pattern đã biết, an toàn).

    Trả về danh sách mô tả các sửa đổi đã áp dụng (rỗng nếu không sửa được gì).
    """
    fixes: list[str] = []

    pattern = re.compile(
        r"\[ERROR\]\s*(?P<file>\S+?\.java):\[(?P<line>\d+),\d+\]\s+"
        r"incompatible types: void cannot be converted to "
        r"org\.bukkit\.scheduler\.BukkitTask"
    )
    for m in pattern.finditer(log_text):
        reported = m.group("file")
        idx = reported.find("src/")
        rel_path = reported[idx:] if idx >= 0 else reported
        target = workspace / rel_path
        if not target.is_file():
            continue
        try:
            lines = target.read_text(encoding="utf-8").split("\n")
        except (OSError, UnicodeDecodeError):
            continue
        lineno = int(m.group("line"))
        for cand in range(max(0, lineno - 1), min(len(lines), lineno + 2)):
            fixed_line = fix_run_task_timer_line(lines[cand])
            if fixed_line is not None:
                lines[cand] = fixed_line
                target.write_text("\n".join(lines), encoding="utf-8")
                fixes.append(
                    f"{rel_path}:{lineno} runTaskTimer void -> capture task"
                )
                break

    if "class Placeholder" in log_text and "net.kyori.adventure.text.minimessage" in log_text:
        for changed in apply_known_fixes(workspace):
            fixes.append(f"{changed} Placeholder import")

    return fixes


def _major_from_version_text(v: str) -> int | None:
    v = (v or "").strip()
    m = re.match(r"1\.(\d+)", v) or re.match(r"(\d+)", v)
    return int(m.group(1)) if m else None


def _detect_jdk_from_pom(workspace: Path) -> int | None:
    pom = workspace / "pom.xml"
    if not pom.is_file():
        return None
    try:
        text = pom.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return None

    versions: list[int] = []
    for tag in (
        "maven.compiler.release",
        "java.version",
        "maven.compiler.source",
        "maven.compiler.target",
    ):
        m = re.search(
            rf"<{re.escape(tag)}>\s*([^<]+?)\s*</{re.escape(tag)}>", text
        )
        if m:
            major = _major_from_version_text(m.group(1))
            if major:
                versions.append(major)
    for m in re.finditer(r"<release>\s*(\d+)\s*</release>", text):
        versions.append(int(m.group(1)))
    if versions:
        return max(versions)

    # Đoán theo phiên bản paper-api.
    m = re.search(r"paper-api.*?<version>\s*([\d.]+)", text, re.S)
    if m:
        parts = m.group(1).split(".")
        try:
            major = int(parts[0])
            minor = int(parts[1]) if len(parts) > 1 else 0
        except ValueError:
            return None
        return 21 if (major, minor) >= (1, 21) else 17
    return None


def _detect_jdk_from_gradle(workspace: Path) -> int | None:
    versions: list[int] = []
    for name in ("build.gradle.kts", "build.gradle"):
        f = workspace / name
        if not f.is_file():
            continue
        try:
            text = f.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        for m in re.finditer(r"languageVersion[^0-9]*(\d+)", text):
            versions.append(int(m.group(1)))
        for m in re.finditer(r"JavaVersion\.VERSION_(\d+)", text):
            versions.append(int(m.group(1)))
        for m in re.finditer(
            r"(?:source|target)Compatibility\s*=\s*['\"]([\d.]+)['\"]", text
        ):
            major = _major_from_version_text(m.group(1))
            if major:
                versions.append(major)
    return max(versions) if versions else None


def detect_jdk_version(workspace: Path) -> str:
    """Chọn JDK phù hợp project để workflow cài đặt (17 hoặc 21).

    Không rõ → "21" (mặc định hiện nay của hạ tầng build).
    """
    v = _detect_jdk_from_pom(workspace)
    if v is None:
        v = _detect_jdk_from_gradle(workspace)
    if v is None:
        return "21"
    if v <= 17:
        return "17"
    return "21"


def main() -> int:
    workspace = Path.cwd()
    if "--jdk-version" in sys.argv:
        print(detect_jdk_version(workspace))
        return 0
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

    if api_key:
        print(f"🤖 AI auto-fix bật: model={model}, tối đa {max_ai} lần sửa.")
    else:
        print(
            "AI auto-fix tắt (không có AI_API_KEY) — vẫn tự sửa các lỗi "
            "đã biết bằng codemod theo lỗi biên dịch."
        )

    log_path = workspace / "build-output.log"
    known_rounds_left = 3
    ai_left = max_ai if api_key else 0
    attempt = 0

    while True:
        attempt += 1
        print(f"===== Build attempt {attempt}: {' '.join(cmd)} =====", flush=True)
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
        log_text = log_path.read_text(encoding="utf-8", errors="replace")

        # Lớp 1: sửa theo đúng lỗi biên dịch đã biết (không cần AI key).
        if known_rounds_left > 0:
            fixes = fix_from_compiler_errors(workspace, log_text)
            if fixes:
                known_rounds_left -= 1
                print(f"🔧 Codemod theo lỗi biên dịch: {fixes}")
                continue

        # Lớp 2: AI sửa lỗi tổng quát (cần AI_API_KEY).
        if ai_left <= 0:
            break
        ai_left -= 1

        log_tail = log_text[-MAX_LOG_CHARS:]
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
            f"===== SOURCES =====\n{collect_sources(workspace, priority=priority_files_from_log(workspace, log_text))}"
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
