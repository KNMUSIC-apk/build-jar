# App Android — Build JAR (Kotlin native)

Ứng dụng Android viết bằng **Kotlin thuần (không WebView)**: giao diện Android
gốc gọi thẳng API của máy chủ build-jar — chọn file ZIP, upload, theo dõi
trạng thái/log build trực tiếp trên máy, tải JAR về thư mục Download.
Việc compile Java nặng do **GitHub Actions** (cloud) đảm nhiệm — máy chủ chỉ
nhận ZIP, đẩy source lên GitHub và tải JAR về.

> Bản 1.x là WebView bọc trang web; từ **2.0.0** app được viết lại native
> hoàn toàn — không còn phụ thuộc trình duyệt trong app.

## Cài đặt nhanh (không cần build)

1. (Nhanh nhất) Vào trang **Releases** của repository trên GitHub → bản phát hành
   mới nhất (tag `android-vX.Y.Z`) → tải file `app-debug.apk` đính kèm.
   Các bản phát hành này được workflow tự tạo mỗi khi gắn tag, ví dụ:

   ```bash
   git tag android-v2.1.0 && git push origin android-v2.1.0
   ```

2. Hoặc vào tab **Actions** của repository trên GitHub → workflow **Build Android APK**
   → lần chạy thành công gần nhất → mục **Artifacts** → tải
   `build-jar-app-debug-apk` và giải nén để lấy file `app-debug.apk`.
3. Gửi file APK vào điện thoại và cài đặt (cho phép "cài từ nguồn không rõ"
   nếu máy hỏi). Đây là **bản debug** (ký bằng debug key) — cài trực tiếp thoải mái,
   nhưng không phát hành lên CH Play được.
4. Chạy máy chủ build-jar trên VPS/domain có HTTPS, đã điền `GITHUB_TOKEN` +
   `GITHUB_REPO` (xem README gốc, mục **Cài đặt**).
5. Mở app:
   - Trường **Địa chỉ máy chủ cloud** ngay đầu màn hình: nhập domain HTTPS của
     server (ví dụ `https://may-chu-cua-ban.example`), bấm **Lưu** — app tự
     kiểm tra kết nối và báo ✅/❌ ngay dưới trường nhập.
   - Bấm **Chọn file ZIP** → chọn file → **Bắt đầu build**.
   - Theo dõi trạng thái (giải nén → nhận diện → build trên GitHub Actions →
     kiểm tra JAR) và log trực tiếp trên màn hình. Build xong bấm **Tải file JAR**
     (lưu vào `Download`).

App không có địa chỉ mặc định: hãy nhập địa chỉ máy chủ cloud, hoặc đặt sẵn khi
build APK bằng biến `CLOUD_SERVER_URL` (xem bên dưới).

App tự khôi phục job đang chạy nếu mở lại app/màn hình bị tải lại giữa chừng.

## Build bằng Android Studio

1. Mở Android Studio → **Open** → chọn thư mục `android/`.
2. Đợi Gradle sync xong.
3. **Build → Build APK(s)** → file nằm tại `android/app/build/outputs/apk/debug/app-debug.apk`,
   hoặc bấm **Run** trên máy ảo/điện thoại thật.

## Build bằng dòng lệnh (cần JDK 17 + Android SDK 34)

Project chưa kèm Gradle wrapper — tạo wrapper một lần bằng Gradle cài sẵn:

```bash
cd android
gradle wrapper --gradle-version 8.9     # chỉ cần làm 1 lần, sau đó dùng ./gradlew
gradle :app:assembleDebug               # hoặc ./gradlew :app:assembleDebug
# APK tại: app/build/outputs/apk/debug/app-debug.apk

# Đặt sẵn địa chỉ máy chủ cloud khi build:
CLOUD_SERVER_URL=https://may-chu-cua-ban.example gradle :app:assembleDebug
```

## Build tự động bằng GitHub Actions

Workflow `.github/workflows/build-apk.yml` tự build APK khi:

- có push thay đổi vào thư mục `android/`, hoặc
- chạy thủ công: tab **Actions** → **Build Android APK** → **Run workflow**,
  hoặc gắn tag `android-vX.Y.Z` — lúc này workflow còn tự tạo **GitHub Release**
  mới kèm file `app-debug.apk` để tải trực tiếp.

## Cấu trúc code

```
app/src/main/java/com/knmusic/buildjar/
  MainActivity.kt   Giao diện native: cấu hình máy chủ + kiểm tra kết nối,
                    chọn ZIP, upload, polling trạng thái/log, tải JAR/log
  Api.kt            Client API thuần Kotlin (HttpURLConnection + org.json):
                    health check, upload multipart stream, lấy trạng thái job
```

## Lưu ý

- App chỉ cho phép `https://` (`usesCleartextTraffic=false` trong manifest và
  `network_security_config.xml`). Hãy dùng máy chủ cloud có HTTPS.
- Địa chỉ máy chủ và job đang theo dõi lưu trong `SharedPreferences`, không hard-code.
- Địa chỉ mặc định lấy từ `BuildConfig.CLOUD_SERVER_URL` (đặt bằng biến môi
  trường `CLOUD_SERVER_URL` khi build); nếu trống, người dùng nhập trên màn hình chính.
