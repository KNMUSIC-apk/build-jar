"""Cấu hình ứng dụng, đọc từ biến môi trường (xem .env.example)."""
from __future__ import annotations

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env", env_file_encoding="utf-8", extra="ignore"
    )

    # --- Server ---
    host: str = "0.0.0.0"
    port: int = 8000

    # --- Lưu trữ ---
    # Thư mục gốc chứa thư mục tạm của từng job. Trong Docker dùng /data/work (mount volume).
    work_dir: str = "work"

    # --- Giới hạn (cấu hình qua env) ---
    max_upload_bytes: int = 100 * 1024 * 1024          # 100 MB
    max_uncompressed_bytes: int = 1024 * 1024 * 1024   # 1 GB sau giải nén
    max_file_count: int = 20000                        # số file tối đa
    build_timeout_seconds: int = 600                   # 10 phút/build
    job_ttl_seconds: int = 3600                        # giữ kết quả 1 giờ rồi dọn

    # --- Đồng thời ---
    max_concurrent_builds: int = 2

    # --- Công cụ build ---
    # JAVA_HOME mặc định lấy từ môi trường (trong image là JDK 17).
    java_home: str | None = None
    maven_bin: str = "mvn"
    gradle_bin: str = "gradle"
    # Giới hạn tài nguyên cho tiến trình build (0 = tắt, dùng limit ở tầng container).
    build_memory_limit_mb: int = 0
    build_cpu_time_limit_sec: int = 0

    # --- Bảo mật ---
    # Không hard-code secret/token. Chỉ dùng để rate-limit đơn giản nếu cần.
    enable_rate_limit: bool = False
    rate_limit_per_minute: int = 10


settings = Settings()
