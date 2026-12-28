/* Build JAR từ ZIP — frontend thuần JS, không framework. */
"use strict";

const STEP_ORDER = ["queued", "extracting", "detecting", "building", "verifying", "done"];
const STATUS_LABELS = {
  queued: "Đang chờ — sắp đến lượt build…",
  extracting: "Đang tải lên & giải nén file ZIP…",
  detecting: "Đang nhận diện project (Maven / Gradle)…",
  building: "Đang build bằng Java (Maven/Gradle)…",
  verifying: "Đang kiểm tra file JAR kết quả…",
  success: "✅ Build thành công!",
  failed: "❌ Build thất bại. Xem thông báo và log bên dưới.",
};

const $ = (id) => document.getElementById(id);
const els = {
  uploadSection: $("upload-section"),
  dropzone: $("dropzone"),
  fileInput: $("file-input"),
  browseBtn: $("browse-btn"),
  uploadError: $("upload-error"),
  resultSection: $("result-section"),
  fileName: $("file-name"),
  fileSize: $("file-size"),
  stepper: $("stepper"),
  banner: $("status-banner"),
  errorBox: $("error-box"),
  errorDetail: $("error-detail"),
  log: $("log"),
  buildInfo: $("build-info"),
  downloadJar: $("download-jar"),
  downloadLog: $("download-log"),
  newBuild: $("new-build"),
  maxSize: $("max-size"),
};

let currentJobId = null;
let eventSource = null;
let renderedLogCount = 0;
const JOB_KEY = "build-jar-job-id";

function formatBytes(bytes) {
  if (!bytes && bytes !== 0) return "—";
  if (bytes < 1024) return bytes + " B";
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + " KB";
  return (bytes / 1024 / 1024).toFixed(2) + " MB";
}

function formatDuration(sec) {
  if (sec == null) return "";
  if (sec < 60) return sec.toFixed(1) + "s";
  const m = Math.floor(sec / 60);
  return m + "m " + Math.round(sec % 60) + "s";
}

function setStepper(status) {
  const items = els.stepper.querySelectorAll("li[data-step]");
  let currentIdx = STEP_ORDER.indexOf(status);
  if (status === "success") currentIdx = STEP_ORDER.length - 1;
  if (status === "failed") currentIdx = Math.max(0, currentIdx);

  items.forEach((li) => {
    const step = li.dataset.step;
    const idx = STEP_ORDER.indexOf(step);
    li.classList.remove("active", "done", "failed");
    if (status === "success") {
      li.classList.add("done");
    } else if (status === "failed" && idx === currentIdx) {
      li.classList.add("failed");
    } else if (idx < currentIdx) {
      li.classList.add("done");
    } else if (idx === currentIdx) {
      li.classList.add("active");
    }
  });
}

function setBanner(status, message) {
  els.banner.textContent = message || STATUS_LABELS[status] || status;
  els.banner.classList.toggle("ok", status === "success");
  els.banner.classList.toggle("err", status === "failed");
}

function appendLogLine(line) {
  const text = els.log.textContent;
  els.log.textContent = text ? text + "\n" + line : line;
  renderedLogCount += 1;
  els.log.scrollTop = els.log.scrollHeight;
}

function renderSnapshot(job) {
  els.fileName.textContent = job.original_filename || "—";
  els.fileSize.textContent = formatBytes(job.file_size);

  const lines = job.log_lines || [];
  els.log.textContent = lines.join("\n");
  renderedLogCount = lines.length;
  els.log.scrollTop = els.log.scrollHeight;

  setStepper(job.status);
  setBanner(job.status, STATUS_LABELS[job.status]);

  const infoParts = [];
  if (job.build_type) infoParts.push(job.build_type);
  if (job.status === "success") {
    if (job.jar_name) infoParts.push("JAR: " + job.jar_name + " (" + formatBytes(job.jar_size) + ")");
    if (job.build_duration != null) infoParts.push("thời gian build: " + formatDuration(job.build_duration));
  }
  els.buildInfo.textContent = infoParts.join(" · ");

  els.errorBox.hidden = !(job.status === "failed");
  if (job.status === "failed") {
    els.errorDetail.textContent = job.error || job.message || "Build thất bại không rõ nguyên nhân.";
  }

  const finished = job.status === "success" || job.status === "failed";
  els.downloadJar.hidden = job.status !== "success";
  if (job.status === "success") {
    els.downloadJar.href = `/api/jobs/${job.id}/jar`;
    els.downloadJar.download = job.jar_name || "plugin.jar";
  }
  els.downloadLog.hidden = !finished;
  if (finished) els.downloadLog.href = `/api/jobs/${job.id}/log`;
  els.newBuild.hidden = !finished;
}

function closeStream() {
  if (eventSource) {
    eventSource.close();
    eventSource = null;
  }
}

function connectStream(jobId) {
  closeStream();
  eventSource = new EventSource(`/api/jobs/${jobId}/stream`);

  eventSource.addEventListener("snapshot", (e) => {
    try {
      renderSnapshot(JSON.parse(e.data));
    } catch (_) {}
  });

  eventSource.addEventListener("log", (e) => {
    appendLogLine(e.data);
  });

  eventSource.addEventListener("status", (e) => {
    try {
      const data = JSON.parse(e.data);
      setStepper(data.status);
      setBanner(data.status, STATUS_LABELS[data.status]);
      if (data.status === "success" || data.status === "failed") {
        // Lấy dữ liệu đầy đủ (tên JAR, lỗi...) rồi đóng stream.
        closeStream();
        refreshJob(jobId);
      }
    } catch (_) {}
  });

  eventSource.onerror = () => {
    // SSE bị ngắt khi job kết thúc là bình thường; refresh 1 lần để đồng bộ.
    if (currentJobId === jobId) {
      closeStream();
      refreshJob(jobId);
    }
  };
}

async function refreshJob(jobId) {
  try {
    const res = await fetch(`/api/jobs/${jobId}`);
    if (!res.ok) throw new Error("not found");
    const job = await res.json();
    renderSnapshot(job);
    if (job.status !== "success" && job.status !== "failed") {
      connectStream(jobId);
    }
  } catch (_) {
    localStorage.removeItem(JOB_KEY);
  }
}

async function uploadFile(file) {
  els.uploadError.hidden = true;
  if (!file.name.toLowerCase().endsWith(".zip")) {
    els.uploadError.textContent = "Chỉ chấp nhận file .zip chứa source code plugin.";
    els.uploadError.hidden = false;
    return;
  }

  els.fileName.textContent = file.name;
  els.fileSize.textContent = formatBytes(file.size);
  els.uploadSection.hidden = true;
  els.resultSection.hidden = false;
  els.log.textContent = "";
  renderedLogCount = 0;
  setStepper("queued");
  setBanner("extracting", "Đang tải file lên máy chủ…");

  const form = new FormData();
  form.append("file", file);

  try {
    const res = await fetch("/api/jobs", { method: "POST", body: form });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      const detail = data.detail || `Upload thất bại (mã ${res.status}).`;
      throw new Error(detail);
    }
    currentJobId = data.id;
    localStorage.setItem(JOB_KEY, data.id);
    appendLogLine(`Đã tải lên "${file.name}" (${formatBytes(file.size)}). Đang chờ build…`);
    connectStream(data.id);
  } catch (err) {
    els.uploadSection.hidden = false;
    els.resultSection.hidden = true;
    els.uploadError.textContent = err.message || "Không tải được file lên máy chủ.";
    els.uploadError.hidden = false;
  }
}

/* --- Chọn file / kéo-thả --- */
els.browseBtn.addEventListener("click", (e) => {
  e.stopPropagation();
  els.fileInput.click();
});
els.dropzone.addEventListener("click", () => els.fileInput.click());
els.fileInput.addEventListener("change", () => {
  if (els.fileInput.files.length) uploadFile(els.fileInput.files[0]);
  els.fileInput.value = "";
});

["dragenter", "dragover"].forEach((evt) =>
  els.dropzone.addEventListener(evt, (e) => {
    e.preventDefault();
    els.dropzone.classList.add("dragover");
  })
);
["dragleave", "drop"].forEach((evt) =>
  els.dropzone.addEventListener(evt, (e) => {
    e.preventDefault();
    els.dropzone.classList.remove("dragover");
  })
);
els.dropzone.addEventListener("drop", (e) => {
  const file = e.dataTransfer.files && e.dataTransfer.files[0];
  if (file) uploadFile(file);
});
els.dropzone.addEventListener("keydown", (e) => {
  if (e.key === "Enter" || e.key === " ") {
    e.preventDefault();
    els.fileInput.click();
  }
});

/* --- Build file mới --- */
els.newBuild.addEventListener("click", () => {
  closeStream();
  currentJobId = null;
  localStorage.removeItem(JOB_KEY);
  els.resultSection.hidden = true;
  els.uploadSection.hidden = false;
  els.log.textContent = "";
  els.errorBox.hidden = true;
  els.downloadJar.hidden = true;
  els.downloadLog.hidden = true;
  els.newBuild.hidden = true;
  els.buildInfo.textContent = "";
});

/* --- Khởi tạo: hiển thị giới hạn upload + khôi phục job sau refresh --- */
(async function init() {
  try {
    const res = await fetch("/api/health");
    if (res.ok) {
      const h = await res.json();
      if (h.max_upload_bytes) els.maxSize.textContent = formatBytes(h.max_upload_bytes);
    }
  } catch (_) {}

  const savedId = localStorage.getItem(JOB_KEY);
  if (savedId) {
    currentJobId = savedId;
    els.uploadSection.hidden = true;
    els.resultSection.hidden = false;
    try {
      const res = await fetch(`/api/jobs/${savedId}`);
      if (!res.ok) throw new Error("gone");
      const job = await res.json();
      renderSnapshot(job);
      if (job.status !== "success" && job.status !== "failed") {
        connectStream(savedId);
      }
    } catch (_) {
      localStorage.removeItem(JOB_KEY);
      els.resultSection.hidden = true;
      els.uploadSection.hidden = false;
    }
  }
})();
