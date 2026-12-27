# App Android — Build JAR (APK)

Ứng dụng Android (Kotlin) bọc giao diện web của **build-jar** trong WebView:
vẫn kéo-thả/chọn file ZIP, xem log build trực tiếp và tải JAR — công việc build
nặng vẫn do máy chủ (FastAPI + JDK) thực hiện, điện thoại chỉ là giao diện.

## Cài đặt nhanh (không cần build)

1. (Nhanh nhất) Vào trang **Releases** của repository trên GitHub → bản phát hành
   mới nhất (tag `android-vX.Y.Z`) → tải file `app-debug.apk` đính kèm.
   Các bản phát hành này được workflow tự tạo mỗi khi gắn tag, ví dụ:

   ```bash
   git tag android-v1.0.0 && git push origin android-v1.0.0
   ```

2. Hoặc vào tab **Actions** của repository trên GitHub → workflow **Build Android APK**
   → lần chạy thành công gần nhất → mục **Artifacts** → tải
   `build-jar-app-debug-apk` và giải nén để lấy file `app-debug.apk`.
3. Gửi file APK vào điện thoại và cài đặt (cho phép "cài từ nguồn không rõ"
   nếu máy hỏi). Đây là **bản debug** (ký bằng debug key) — cài trực tiếp thoải mái,
   nhưng không phát hành lên CH Play được.
4. Mở app → menu **⋮** → **Đổi địa chỉ máy chủ** → nhập địa chỉ server build-jar:
   - Cùng mạng LAN: `http://192.168.1.10:8000` (IP của máy chạy `docker compose up`)
   - Internet: `https://build.example.com` (domain/VPS của bạn)
5. Kéo-thả hoặc chọn file ZIP → chờ build → bấm **Tải file JAR** (file lưu vào
   thư mục `Download` của máy).

Mặc định app trỏ tới `http://10.0.2.2:8000` — địa chỉ này chỉ đúng với **máy ảo
Android Studio** (emulator tự map về máy host).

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
```

## Build tự động bằng GitHub Actions

Workflow `.github/workflows/build-apk.yml` tự build APK khi:

- có push thay đổi vào thư mục `android/`, hoặc
- chạy thủ công: tab **Actions** → **Build Android APK** → **Run workflow**.

File APK nằm ở mục **Artifacts** của lần chạy (`build-jar-app-debug-apk`).

## Lưu ý

- App cho phép `http://` (cleartext) để dùng được với server trong LAN qua
  `res/xml/network_security_config.xml`. Khi máy chủ có HTTPS, hãy dùng
  `https://` và cân nhắc tắt cleartext.
- Địa chỉ máy chủ lưu trong `SharedPreferences`, không hard-code trong app.
- Muốn đổi địa chỉ mặc định khi build: sửa `DEFAULT_SERVER_URL` trong
  `MainActivity.kt`.
