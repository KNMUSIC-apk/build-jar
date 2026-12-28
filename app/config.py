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
    job_ttl_seconds: int = 3600                        # giữ kết quả 1 giờ rồi dọn

    # --- Đồng thời ---
    max_concurrent_builds: int = 2

    # --- Build trên GitHub Actions (cloud) ---
    # Mọi job đều build trên GitHub Actions — máy chủ không cần JDK/Maven/Gradle.
    # Cần GITHUB_TOKEN + GITHUB_REPO, xem mục "Build trên GitHub Actions" trong README.
    github_token: str = ""
    github_repo: str = ""  # dạng owner/repo
    github_base_ref: str = "main"  # nhánh gốc chứa workflow build-plugin.yml
    github_poll_interval_seconds: int = 15
    github_timeout_seconds: int = 1800
    github_delete_branch: bool = True  # xoá nhánh builds/<job> sau khi xong

    # --- Bảo mật ---
    # Không hard-code secret/token. Chỉ dùng để rate-limit đơn giản nếu cần.
    enable_rate_limit: bool = False
    rate_limit_per_minute: int = 10


settings = Settings()
