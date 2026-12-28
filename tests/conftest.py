import sys
from pathlib import Path

# Cho phép import package `app` khi chạy pytest từ thư mục gốc repo.
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
