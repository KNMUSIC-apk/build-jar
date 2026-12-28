# build-jar — Build JAR từ file ZIP source code plugin Minecraft

Ứng dụng web: người dùng kéo-thả **một file `.zip`** chứa source code plugin
Minecraft (Bukkit/Spigot/Paper) do AI tạo trước đó. Ứng dụng tự động:

1. Kiểm tra và giải nén ZIP an toàn (chống Zip Slip, symlink nguy hiểm).
2. Tìm thư mục gốc của project (ở root ZIP hoặc trong một thư mục con).
3. Nhận diện **Maven** (`pom.xml`) hoặc **Gradle** (`build.gradle` / `build.gradle.kts`).
4. Đẩy source lên GitHub và **build bằng GitHub Actions** (JDK 21 thật trong runner).
   Trong runner có thể bật **AI tự sửa lỗi** (xem bên dưới).
5. Tải artifact JAR từ GitHub Actions về và **kiểm tra kỹ file JAR đầu ra**: tồn tại,
   > 0 byte, mở được như ZIP/JAR, chứa class đã compile và `plugin.yml` /
   `paper-plugin.yml` ở root JAR.
6. Hiển thị log build trực tiếp (SSE) và nút **Tải file JAR** / **Tải log**.

> **Tuyệt đối:** ứng dụng không đổi tên ZIP thành JAR, không tạo JAR rỗng và
> không báo "build thành công" giả. Build thất bại (thiếu build file, lỗi
> Java/dependency, không có JAR hợp lệ...) đều báo lỗi rõ ràng bằng tiếng Việt
> kèm log đầy đủ.

## Cách hoạt động

Máy chủ (FastAPI) **không cần JDK/Maven/Gradle**. Nó chỉ làm 3 việc nhẹ:

1. Đẩy source của project lên nhánh tạm `builds/<job-id>` trong repo GitHub đã
   cấu hình (GitHub Trees API, dựa trên tree của nhánh gốc — nhánh gốc chứa sẵn
   workflow `.github/workflows/build-plugin.yml` và `scripts/cloud_build.py`).
2. Chờ workflow run trên GitHub Actions hoàn tất, lấy log của run.
3. Tải artifact JAR về, kiểm tra bằng bộ kiểm tra JAR sẵn có, rồi xoá nhánh tạm.

## Cài đặt

1. File `.github/workflows/build-plugin.yml` phải nằm trên nhánh mặc định
   (`main`) của repo đích để các nhánh `builds/*` kế thừa được nó.
2. Tạo **fine-grained PAT** cho repo đích (khuyến nghị **repo private** vì source
   sẽ nằm trên GitHub) với quyền tối thiểu: **Contents: Read and write**,
   **Actions: Read and write**. Token chỉ đặt ở biến môi trường `GITHUB_TOKEN`
   của server — không bao giờ nằm trong APK hay bản web.
3. Tạo file `.env` từ `.env.example` rồi điền `GITHUB_TOKEN` và `GITHUB_REPO`
   (dạng `owner/repo`).
4. Chạy server bằng Docker (khuyến nghị, image nhẹ không JDK):

   ```bash
   docker compose up --build
   ```

   Hoặc chạy trực tiếp (chỉ cần Python 3.11+):

   ```bash
   python3 -m venv .venv
   . .venv/bin/activate          # Windows: .venv\Scripts\activate
   pip install -r requirements.txt
   uvicorn app.main:app --host 0.0.0.0 --port 8000
   ```

   Server chạy ở cổng 8000. Mở giao diện web bằng địa chỉ công khai của server
   (ví dụ domain `https://...` khi triển khai trên VPS, hoặc địa chỉ IP/host của
   server trong mạng của bạn), rồi kéo-thả file ZIP vào trang.

Dừng ứng dụng: `docker compose down` (thêm `-v` nếu muốn xoá luôn volume dữ liệu).

## JDK tự chọn theo project

Trước khi build, workflow chạy `python3 scripts/cloud_build.py --jdk-version`
để đọc khai báo trong `pom.xml` / `build.gradle` (thuộc tính compiler hoặc
phiên bản `paper-api`) và cài đúng JDK: plugin cũ dùng **JDK 17**, plugin mới
(Paper 1.21+) dùng **JDK 21**. Không khai báo được thì mặc định JDK 21.

## AI tự sửa lỗi trong runner (tuỳ chọn)

Luồng AI diễn ra ngay trong runner: build fail → `scripts/cloud_build.py`
gửi log lỗi + source cho LLM (chuẩn OpenAI-compatible) → AI trả patch JSON →
áp dụng patch an toàn → build lại, tối đa `AI_MAX_ATTEMPTS` lần.

Trước cả khi gọi AI, runner đã tự sửa các lỗi đã biết bằng codemod xác định
(không cần API key): import `Placeholder` của Adventure mới, và pattern gán
kết quả `runTaskTimer`/`runTaskLater`/`runTask` (Consumer) — API trả `void`
trên Paper mới. Build fail vì các lỗi này sẽ được sửa theo đúng `file:dòng`
javac báo trong log rồi build lại (tối đa 3 vòng) trước khi tới lượt AI.

Vào **Settings → Secrets and variables → Actions** của repo build, thêm Secret
`AI_API_KEY`. Tuỳ chỉnh qua Variables: `AI_BASE_URL` (mặc định
`https://api.openai.com/v1` — đổi sang OpenRouter/DeepSeek…), `AI_MODEL`
(mặc định `gpt-4o-mini`), `AI_MAX_ATTEMPTS` (mặc định `2`).

Biến môi trường liên quan: `GITHUB_TOKEN`, `GITHUB_REPO`,
`GITHUB_BASE_REF` (mặc định `main`), `GITHUB_POLL_INTERVAL_SECONDS`,
`GITHUB_TIMEOUT_SECONDS`, `GITHUB_DELETE_BRANCH`.

> ⚠️ **Bảo mật:** token GitHub và AI key chỉ đặt ở máy chủ / GitHub Secrets —
> **tuyệt đối không nhúng vào APK** (giải nén APK là lấy được). Code build trên
> cloud vẫn là code lạ thực thi trong runner của GitHub (đã cách ly sẵn), nhưng
> source được đẩy lên GitHub và gửi cho nhà cung cấp AI khi bật AI-fix — hãy dùng
> repo private và cân nhắc tính riêng tư của source.

## App Android (APK)

Thư mục [`android/`](android/README.md) chứa app Android (Kotlin thuần, không
WebView) gọi API của máy chủ build-jar — chọn ZIP, upload, theo dõi log trực
tiếp và tải JAR về máy. Việc build do GitHub Actions đảm nhiệm.

- **Lấy APK có sẵn:** tab **Actions** trên GitHub → workflow **Build Android APK**
  → tải artifact `build-jar-app-debug-apk` → cài `app-debug.apk`.
- **Build thủ công:** mở thư mục `android/` bằng Android Studio, hoặc
  `gradle :app:assembleDebug` (JDK 21 + Android SDK 34). Chi tiết trong
  [`android/README.md`](android/README.md).
- Sau khi cài, nhập **địa chỉ máy chủ cloud** (domain `https://...` của server
  đã cấu hình `GITHUB_TOKEN`) vào trường **Địa chỉ máy chủ** ngay đầu màn hình
  chính và bấm **Lưu** (app tự kiểm tra kết nối). Có thể đặt sẵn địa chỉ này
  khi build APK bằng biến `CLOUD_SERVER_URL`.

## Tạo plugin mẫu để kiểm thử

```bash
python3 scripts/make_sample_plugin.py                        # Maven -> dist/sample-paper-plugin.zip
python3 scripts/make_sample_plugin.py --type gradle          # Gradle -> dist/sample-paper-plugin-gradle.zip
python3 scripts/make_sample_plugin.py --in-subfolder         # project nằm trong 1 thư mục con
```

Kéo-thả file ZIP vừa tạo vào giao diện. Bước build chạy trên GitHub Actions nên
repo đích phải là repo private nếu source là mã riêng.

## Định dạng ZIP đầu vào

Hỗ trợ cả hai cách đóng gói:

```
pom.xml                            build.gradle
src/main/java/...                  settings.gradle (nếu có)
src/main/resources/plugin.yml      gradlew + gradle/ (nếu có)
                                   src/main/java/...
                                   src/main/resources/plugin.yml
```

- Project nằm ngay tại root ZIP, trong đúng một thư mục con
  (ví dụ `my-plugin/pom.xml`) hoặc sâu thêm một cấp nữa
  (ví dụ `plugins/my-plugin/pom.xml`). Thư mục `__MACOSX`, `target/`, `build/`
  và file rác bị bỏ qua khi tìm project.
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
| `JOB_TTL_SECONDS` | `3600` | Giữ job/kết quả 1 giờ rồi tự dọn thư mục tạm |
| `MAX_CONCURRENT_BUILDS` | `2` | Số job build chạy đồng thời tối đa |
| `ENABLE_RATE_LIMIT` | `false` | Bật rate-limit đơn giản cho endpoint upload |
| `RATE_LIMIT_PER_MINUTE` | `10` | Số request upload tối đa/phút/IP khi bật rate-limit |
| `GITHUB_TOKEN` | *(trống)* | Token GitHub (Contents + Actions) — đặt ở server, không nhúng APK |
| `GITHUB_REPO` | *(trống)* | Repo đích dạng `owner/repo` |
| `GITHUB_BASE_REF` | `main` | Nhánh gốc chứa workflow build cloud |
| `GITHUB_POLL_INTERVAL_SECONDS` | `15` | Chu kỳ kiểm tra trạng thái workflow run |
| `GITHUB_TIMEOUT_SECONDS` | `1800` | Thời gian tối đa chờ một lần build trên GitHub Actions |
| `GITHUB_DELETE_BRANCH` | `true` | Xoá nhánh tạm `builds/<job>` sau khi build xong |

## API

| Method | Endpoint | Mô tả |
|---|---|---|
| `POST` | `/api/jobs` | Upload ZIP (multipart field `file`), tạo job build, trả `{id, status}` |
| `GET` | `/api/jobs?limit=20` | Danh sách job gần đây (tóm tắt cho lịch sử trên UI: trạng thái, tên JAR, thời gian build) |
| `GET` | `/api/jobs/{id}` | Trạng thái job kèm nhãn tiếng Việt, tên JAR, thời gian build và toàn bộ log |
| `GET` | `/api/jobs/{id}/stream` | SSE stream: sự kiện `snapshot`, `log`, `status` theo thời gian thực |
| `GET` | `/api/jobs/{id}/jar` | Tải JAR khi build thành công (409 nếu chưa xong/thất bại) |
| `GET` | `/api/jobs/{id}/log` | Tải log build dạng text |
| `GET` | `/api/health` | Healthcheck |

Các trạng thái (tiếng Việt hiển thị trên UI): `Đang chờ` → `Đang giải nén` →
`Đang nhận diện project` → `Đang build` → `Đang kiểm tra JAR` →
`Hoàn tất` / `Thất bại`.

## Bảo mật & cảnh báo triển khai

- Source plugin được đẩy lên GitHub và build trong runner của GitHub Actions
  (cách ly sẵn với máy chủ). Dùng **repo private** và cân nhắc tính riêng tư
  của source khi bật AI-fix.
- Token GitHub và AI key chỉ đặt ở server / GitHub Secrets, không hard-code
  trong code, image, APK hay bản web.
- Đặt **xác thực (authentication) và rate-limit** ở reverse proxy phía trước
  (ví dụ Nginx/Traefik/Caddy) khi mở cho nhiều người dùng.
- Ứng dụng đã tự bảo vệ ở tầng của nó: giải nén chống Zip Slip/path traversal
  và symlink thoát ra ngoài, giới hạn dung lượng/số file, kiểm tra JAR đầu ra
  (có class đã compile + `plugin.yml`), chuẩn hoá tên file lưu trữ.

## Giới hạn hiện tại

- Job được lưu **trên bộ nhớ** (in-memory): restart server sẽ mất job đang chạy
  và kết quả chưa kịp tải xuống. Khuyến nghị chạy 1 instance cho nhu cầu cơ bản.
- Chưa tích hợp sẵn đăng nhập/phân quyền — hãy đặt sau reverse proxy như trên.
- Chỉ nhận diện project ở root ZIP hoặc tối đa hai cấp thư mục con; ZIP lồng
  sâu hơn cần giải nén lại trước khi tải lên.

## Kiểm thử

```bash
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt pytest pyyaml
python3 -m pytest tests/ -q
```

Bộ test bao phủ: giải nén an toàn & Zip Slip/symlink, giới hạn dung lượng/số
file, nhận diện project Maven/Gradle, chọn & kiểm tra artifact JAR, API
(upload, trạng thái, tải log/JAR, SSE), và luồng GitHub Actions cloud (mock
GitHub API, patch AI an toàn, workflow YAML).

## Cấu trúc thư mục

```
app/
  main.py       FastAPI app + API endpoints (upload/status/SSE/download)
  config.py     Cấu hình từ biến môi trường
  models.py     Job + các trạng thái build
  jobs.py       Quản lý job, dọn dẹp thư mục tạm theo TTL
  security.py   Chuẩn hoá tên file, giải nén an toàn (chống Zip Slip/symlink)
  project.py    Nhận diện project Maven/Gradle và project root
  cloud.py      Đẩy source lên GitHub, chờ Actions, tải JAR về (cloud)
  pipeline.py   Orchestration: giải nén -> nhận diện -> build cloud -> kiểm tra JAR
  artifact.py   Tìm & xác minh JAR đầu ra
static/         Giao diện HTML/CSS/JS thuần (kéo-thả, stepper, log trực tiếp)
scripts/        cloud_build.py (chạy trong GitHub Actions) + make_sample_plugin.py
tests/          pytest cho security/project/artifact/API/cloud
android/        App Android (Kotlin native) — xem android/README.md
.github/workflows/build-plugin.yml   Build plugin JAR trên GitHub Actions
.github/workflows/build-apk.yml      CI build APK khi push vào android/
Dockerfile, docker-compose.yml, .env.example, requirements.txt
```

## Khắc phục sự cố thường gặp

- Job báo lỗi cần `GITHUB_TOKEN`/`GITHUB_REPO` — điền hai biến này vào `.env`
  của server (xem `.env.example`) rồi khởi động lại server.
- Job báo thất bại ngay với lỗi "Không tìm thấy file build" — ZIP thiếu
  `pom.xml`/`build.gradle(kts)`, hoặc build file nằm sâu hơn một cấp thư mục con.
- JAR bị từ chối vì "thiếu plugin.yml/paper-plugin.yml ở root" — kiểm tra
  `src/main/resources/plugin.yml` có tồn tại và build đóng gói nó vào JAR không
  (với Gradle Paper plugin, metadata thường ở root JAR sau khi build).
- Timeout cloud: tăng `GITHUB_TIMEOUT_SECONDS` cho project lớn.
- Workflow không tự chạy cho nhánh `builds/*`: kiểm tra
  `.github/workflows/build-plugin.yml` đã có trên nhánh `GITHUB_BASE_REF` (mặc
  định `main`) chưa.
