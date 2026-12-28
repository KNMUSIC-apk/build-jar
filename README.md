# build-jar — Build JAR từ file ZIP source code plugin Minecraft

Ứng dụng web: người dùng kéo-thả **một file `.zip`** chứa source code plugin
Minecraft (Bukkit/Spigot/Paper) do AI tạo trước đó. Ứng dụng tự động:

1. Kiểm tra và giải nén ZIP an toàn (chống Zip Slip, symlink nguy hiểm).
2. Tìm thư mục gốc của project (ở root ZIP hoặc trong một thư mục con).
3. Nhận diện **Maven** (`pom.xml`) hoặc **Gradle** (`build.gradle` / `build.gradle.kts`).
4. Cài dependencies và compile bằng **JDK thật** (mặc định 17) qua `./mvnw` /
   `./gradlew` nếu có, hoặc Maven/Gradle cài sẵn trong môi trường.
5. Tìm và **kiểm tra kỹ file JAR đầu ra**: tồn tại, > 0 byte, mở được như ZIP/JAR,
   chứa class đã compile và `plugin.yml` / `paper-plugin.yml` ở root JAR.
6. Hiển thị log build trực tiếp (SSE) và nút **Tải file JAR** / **Tải log**.

> **Tuyệt đối:** ứng dụng không đổi tên ZIP thành JAR, không tạo JAR rỗng và
> không báo "build thành công" giả. Build thất bại (thiếu build file, lỗi
> Java/dependency, không có JAR hợp lệ...) đều báo lỗi rõ ràng bằng tiếng Việt
> kèm log đầy đủ.

## Chạy bằng Docker (khuyến nghị)

Cần Docker + Docker Compose. Image đã gồm sẵn JDK 17, Maven 3.9, Gradle 8,
chạy bằng user không phải root (`builder`).

```bash
docker compose up --build
```

Mở trình duyệt tại <http://localhost:8000>, kéo-thả file ZIP vào trang.

Dừng ứng dụng:

```bash
docker compose down        # thêm -v nếu muốn xoá luôn volume dữ liệu
```

Chạy không dùng compose:

```bash
docker build -t build-jar .
docker run --rm -p 8000:8000 -v build-work:/data/work build-jar
```

## Chạy local không Docker

Yêu cầu: Python 3.11+, **JDK 17**, Maven và/hoặc Gradle trong `PATH`
(nếu ZIP có `./mvnw` / `./gradlew` thì wrapper sẽ tự tải Maven/Gradle tương ứng).

```bash
python3 -m venv .venv
. .venv/bin/activate          # Windows: .venv\Scripts\activate
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Mở <http://localhost:8000>.

## Chế độ cloud: build trên GitHub Actions (+ AI tự sửa lỗi)

Đặt `BUILD_MODE=github` thì máy chủ **không cần JDK/Maven/Gradle** — nó chỉ nhận
ZIP, đẩy source lên một nhánh tạm `builds/<job-id>` trên GitHub, chờ
[GitHub Actions](.github/workflows/build-plugin.yml) build bằng JDK 17 thật,
rồi tải JAR về trả cho người dùng. Nhánh tạm được xoá sau khi xong.

Runner tự chữa các lỗi đã biết theo từng lớp, không cần AI key: (1) codemod sửa
sẵn trước khi build (import `Placeholder` của Adventure, pattern gán kết quả
`runTaskTimer` trả `void` trên Paper mới); (2) build fail → đọc lỗi biên dịch
thật trong log Maven và sửa đúng file:dòng rồi build lại (tối đa 3 vòng);
(3) vẫn fail → AI tự sửa lỗi.

Luồng AI tự sửa lỗi diễn ra ngay trong runner: build fail → `scripts/cloud_build.py`
gửi log lỗi + source cho LLM (chuẩn OpenAI-compatible) → AI trả patch JSON →
áp dụng patch an toàn → build lại, tối đa `AI_MAX_ATTEMPTS` lần.

Cách bật:

1. **Merge branch này vào `main`** — workflow `build-plugin.yml` phải có trên
   nhánh mặc định để các nhánh `builds/*` kế thừa được nó.
2. Tạo **fine-grained PAT** cho repo build (khuyến nghị **repo private** vì source
   sẽ nằm trên GitHub) với quyền tối thiểu: **Contents: Read and write**,
   **Actions: Read and write**.
3. Chạy server ở chế độ cloud — bản nhẹ không JDK:

   ```bash
   cp .env.example .env   # điền GITHUB_TOKEN, GITHUB_REPO=owner/repo
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml up --build
   ```

   Hoặc chạy trực tiếp: `BUILD_MODE=github GITHUB_TOKEN=... GITHUB_REPO=owner/repo uvicorn app.main:app --port 8000`
4. (Tuỳ chọn) Bật AI sửa lỗi: vào **Settings → Secrets and variables → Actions**
   của repo build, thêm Secret `AI_API_KEY`. Tuỳ chỉnh qua Variables:
   `AI_BASE_URL` (mặc định `https://api.openai.com/v1` — đổi sang OpenRouter/DeepSeek…),
   `AI_MODEL` (mặc định `gpt-4o-mini`), `AI_MAX_ATTEMPTS` (mặc định `2`).

Biến môi trường liên quan: `BUILD_MODE`, `GITHUB_TOKEN`, `GITHUB_REPO`,
`GITHUB_BASE_REF` (mặc định `main`), `GITHUB_POLL_INTERVAL_SECONDS`,
`GITHUB_TIMEOUT_SECONDS`, `GITHUB_DELETE_BRANCH`.

> ⚠️ **Bảo mật:** token GitHub và AI key chỉ đặt ở máy chủ / GitHub Secrets —
> **tuyệt đối không nhúng vào APK** (giải nén APK là lấy được). Code build trên
> cloud vẫn là code lạ thực thi trong runner của GitHub (đã cách ly sẵn), nhưng
> source được đẩy lên GitHub và gửi cho nhà cung cấp AI khi bật AI-fix — hãy dùng
> repo private và cân nhắc tính riêng tư của source.

## App Android (APK)

Thư mục [`android/`](android/README.md) chứa app Android (Kotlin) bọc giao diện
web trong WebView — vẫn chọn/kéo-thả ZIP, xem log trực tiếp và tải JAR về máy
(server build vẫn là bản web ở trên).

- **Lấy APK có sẵn:** tab **Actions** trên GitHub → workflow **Build Android APK**
  → tải artifact `build-jar-app-debug-apk` → cài `app-debug.apk`.
- **Build thủ công:** mở thư mục `android/` bằng Android Studio, hoặc
  `gradle :app:assembleDebug` (JDK 17 + Android SDK 34). Chi tiết trong
  [`android/README.md`](android/README.md).
- Sau khi cài, nhập địa chỉ server vào trường **Địa chỉ máy chủ** ngay đầu
  màn hình chính và bấm **Lưu** (app tự kiểm tra kết nối); ví dụ
  `http://192.168.1.10:8000` trong LAN, hoặc domain `https://...` của bạn.

## Tạo plugin mẫu để kiểm thử

```bash
python3 scripts/make_sample_plugin.py                        # Maven -> dist/sample-paper-plugin.zip
python3 scripts/make_sample_plugin.py --type gradle          # Gradle -> dist/sample-paper-plugin-gradle.zip
python3 scripts/make_sample_plugin.py --in-subfolder         # project nằm trong 1 thư mục con
```

Kéo-thả file ZIP vừa tạo vào giao diện. *Lưu ý:* bước build cần **mạng** để
tải Paper API từ Maven Central/repo Paper — chạy bằng Docker là đủ điều kiện.

## Định dạng ZIP đầu vào

Hỗ trợ cả hai cách đóng gói:

```
pom.xml                            build.gradle
src/main/java/...                  settings.gradle (nếu có)
src/main/resources/plugin.yml      gradlew + gradle/ (nếu có)
                                   src/main/java/...
                                   src/main/resources/plugin.yml
```

- Project nằm ngay tại root ZIP **hoặc** trong đúng một thư mục con
  (ví dụ `my-plugin/pom.xml`). Thư mục `__MACOSX` và file rác bị bỏ qua.
- Plugin **Bukkit/Spigot/Paper**: có `plugin.yml` hoặc `paper-plugin.yml`.
- Nếu ZIP có nhiều project: ứng dụng ưu tiên project có metadata plugin;
  nếu vẫn mơ hồ (nhiều project plugin) sẽ báo lỗi và liệt kê các project tìm được.
- Nếu ZIP **không có** `pom.xml` / `build.gradle` / `build.gradle.kts`, ứng dụng
  dừng ngay và báo lỗi rõ ràng — không tự bịa dependency hay build script.

## Cấu hình (biến môi trường)

Xem `.env.example`. Các biến chính:

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `WORK_DIR` | `work` (Docker: `/data/work`) | Thư mục chứa dữ liệu tạm từng job |
| `MAX_UPLOAD_BYTES` | `104857600` (100 MB) | Giới hạn dung lượng file ZIP tải lên |
| `MAX_UNCOMPRESSED_BYTES` | `1073741824` (1 GB) | Giới hạn dung lượng sau giải nén |
| `MAX_FILE_COUNT` | `20000` | Giới hạn số file trong ZIP |
| `BUILD_TIMEOUT_SECONDS` | `600` (10 phút) | Timeout cho mỗi lần build |
| `JOB_TTL_SECONDS` | `3600` | Giữ job/kết quả 1 giờ rồi tự dọn thư mục tạm |
| `MAX_CONCURRENT_BUILDS` | `2` | Số job build chạy đồng thời tối đa |
| `JAVA_HOME` | JDK trong image (17) | Đổi JDK dùng để build |
| `MAVEN_BIN` / `GRADLE_BIN` | `mvn` / `gradle` | Lệnh Maven/Gradle hệ thống (fallback khi không có wrapper) |
| `BUILD_MEMORY_LIMIT_MB` | `0` (tắt) | Giới hạn RAM tiến trình build (khuyến nghị dùng limit ở tầng container) |
| `BUILD_CPU_TIME_LIMIT_SEC` | `0` (tắt) | Giới hạn CPU-time tiến trình build |
| `ENABLE_RATE_LIMIT` | `false` | Bật rate-limit đơn giản cho endpoint upload |
| `RATE_LIMIT_PER_MINUTE` | `10` | Số request upload tối đa/phút/IP khi bật rate-limit |
| `BUILD_MODE` | `local` | `local` = build bằng JDK trên máy; `github` = build trên GitHub Actions |
| `GITHUB_TOKEN` | *(trống)* | Token GitHub (Contents + Actions) cho chế độ cloud — đặt ở server, không nhúng APK |
| `GITHUB_REPO` | *(trống)* | Repo đích dạng `owner/repo` cho chế độ cloud |
| `GITHUB_BASE_REF` | `main` | Nhánh gốc chứa workflow build cloud |
| `GITHUB_TIMEOUT_SECONDS` | `1800` | Thời gian tối đa chờ một lần build trên GitHub Actions |

### JDK

Mặc định dùng **JDK 17** (image `eclipse-temurin:17`). Để dùng JDK khác
(ví dụ 21), đặt `JAVA_HOME` trỏ tới thư mục cài JDK tương ứng và đảm bảo
`java`/`javac` của nó có trong `PATH` của tiến trình build; với Docker, sửa
`FROM` trong `Dockerfile` (và tag của image Maven/Gradle đi kèm). Lưu ý một số
plugin cũ cần JDK 8 — khi đó cần cài thêm JDK 8 vào image và đặt `JAVA_HOME`
tương ứng cho các job đó.

## API

| Method | Endpoint | Mô tả |
|---|---|---|
| `POST` | `/api/jobs` | Upload ZIP (multipart field `file`), tạo job build, trả `{id, status}` |
| `GET` | `/api/jobs/{id}` | Trạng thái job kèm nhãn tiếng Việt, tên JAR, thời gian build và toàn bộ log |
| `GET` | `/api/jobs/{id}/stream` | SSE stream: sự kiện `snapshot`, `log`, `status` theo thời gian thực |
| `GET` | `/api/jobs/{id}/jar` | Tải JAR khi build thành công (409 nếu chưa xong/thất bại) |
| `GET` | `/api/jobs/{id}/log` | Tải log build dạng text |
| `GET` | `/api/health` | Healthcheck |

Các trạng thái (tiếng Việt hiển thị trên UI): `Đang chờ` → `Đang giải nén` →
`Đang nhận diện project` → `Đang build` → `Đang kiểm tra JAR` →
`Hoàn tất` / `Thất bại`.

## Bảo mật & cảnh báo triển khai

- **Maven/Gradle build script có thể thực thi code tùy ý** (plugin, lifecycle,
  script trong `pom.xml`/`build.gradle` của người tải lên). Đây là tính năng
  cốt lõi của ứng dụng, nhưng cũng có nghĩa là **không mở public trực tiếp**
  nếu chưa có sandbox.
- Khi triển khai public, hãy chạy build trong **container sandbox riêng biệt**
  (container hiện tại đã chạy bằng user `builder` không phải root), giới hạn
  CPU/RAM bằng Docker/Kubernetes limit, có thể chặn mạng ra ngoài (chỉ cho phép
  Maven Central/Gradle Plugin Portal nếu cần), **không bao giờ** mount Docker
  socket (`/var/run/docker.sock`) hay thư mục nhạy cảm của máy chủ vào container.
- Đặt **xác thực (authentication) và rate-limit** ở reverse proxy phía trước
  (ví dụ Nginx/Traefik/Caddy) nếu mở cho nhiều người dùng, và đặt `MAX_UPLOAD_BYTES`,
  `BUILD_TIMEOUT_SECONDS`, `MAX_CONCURRENT_BUILDS` ở mức hợp lý.
- Ứng dụng đã tự bảo vệ ở tầng của nó: giải nén chống Zip Slip/path traversal
  và symlink thoát ra ngoài, giới hạn dung lượng/số file, build bằng danh sách
  argument (không nối dữ liệu người dùng vào shell), timeout + huỷ toàn bộ
  process tree khi quá hạn, chuẩn hoá tên file lưu trữ.
- Không hard-code secret/token nào trong code hay image; cấu hình qua biến môi trường.

## Giới hạn hiện tại

- Job được lưu **trên bộ nhớ** (in-memory): restart server sẽ mất job đang chạy
  và kết quả chưa kịp tải xuống. Khuyến nghị chạy 1 instance cho nhu cầu cơ bản.
- Chưa tích hợp sẵn đăng nhập/phân quyền — hãy đặt sau reverse proxy như trên.
- Chỉ nhận diện project ở root ZIP hoặc một cấp thư mục con (đúng đặc tả).

## Kiểm thử

```bash
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt pytest httpx
python3 -m pytest tests/ -q
```

Bộ test bao phủ: giải nén an toàn & Zip Slip/symlink (tiêu chí 6), giới hạn
dung lượng/số file, nhận diện project Maven/Gradle ở root/thư mục con và lỗi
khi thiếu build file (tiêu chí 5), chọn & kiểm tra artifact JAR (loại trừ
`sources`/`javadoc`/`tests`/`original`, kiểm tra `plugin.yml` + class — tiêu
chí 4), và API (upload, trạng thái, tải log/JAR, SSE).

Build thật với JDK (tiêu chí 1–3, 7) cần môi trường có Maven/Gradle/JDK:
cách nhanh nhất là `docker compose up --build`, rồi upload ZIP từ
`scripts/make_sample_plugin.py` (bản Maven, bản Gradle, và bản có thư mục con).

## Cấu trúc thư mục

```
app/
  main.py       FastAPI app + API endpoints (upload/status/SSE/download)
  config.py     Cấu hình từ biến môi trường
  models.py     Job + các trạng thái build
  jobs.py       Quản lý job, dọn dẹp thư mục tạm theo TTL
  security.py   Chuẩn hoá tên file, giải nén an toàn (chống Zip Slip/symlink)
  project.py    Nhận diện project Maven/Gradle và project root
  build.py      Chạy lệnh build (subprocess, stream log, timeout, kill process tree)
  pipeline.py   Orchestration: giải nén -> nhận diện -> build -> kiểm tra JAR
  artifact.py   Tìm & xác minh JAR đầu ra
static/         Giao diện HTML/CSS/JS thuần (kéo-thả, stepper, log trực tiếp)
scripts/        make_sample_plugin.py — sinh ZIP plugin mẫu để kiểm thử
tests/          pytest cho security/project/artifact/API
android/        App Android (Kotlin/WebView) — xem android/README.md
.github/workflows/build-apk.yml   CI build APK khi push vào android/
Dockerfile, docker-compose.yml, .env.example, requirements.txt
```

## Khắc phục sự cố thường gặp

- *"Không tìm thấy lệnh build: mvn"* — đang chạy local mà chưa cài Maven
  (và ZIP không có `mvnw`). Cài Maven/JDK 17 hoặc chạy bằng Docker.
- Job báo thất bại ngay với lỗi "Không tìm thấy file build" — ZIP thiếu
  `pom.xml`/`build.gradle(kts)`, hoặc build file nằm sâu hơn một cấp thư mục con.
- JAR bị từ chối vì "thiếu plugin.yml/paper-plugin.yml ở root" — kiểm tra
  `src/main/resources/plugin.yml` có tồn tại và build đóng gói nó vào JAR không
  (với Gradle Paper plugin, metadata thường ở root JAR sau khi build).
- Timeout build: tăng `BUILD_TIMEOUT_SECONDS` cho project lớn; đảm bảo máy
  build có mạng để tải dependency lần đầu.
