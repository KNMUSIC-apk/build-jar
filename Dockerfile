# Image nhẹ cho server build-jar: server KHÔNG cần JDK/Maven/Gradle,
# chỉ nhận ZIP, đẩy source lên GitHub và chờ GitHub Actions build.
# Dùng: điền GITHUB_TOKEN + GITHUB_REPO vào .env, rồi `docker compose up --build`
FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    WORK_DIR=/data/work

RUN useradd --create-home --uid 10001 builder \
    && mkdir -p /data/work /app \
    && chown -R builder:builder /data /app

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY static ./static

RUN chown -R builder:builder /app

USER builder
EXPOSE 8000

# Dùng cổng PORT nếu môi trường có đặt (Render cấp PORT), mặc định 8000.
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD python3 -c "import os, urllib.request; p=os.environ.get('PORT','8000'); urllib.request.urlopen(f'http://127.0.0.1:{p}/api/health', timeout=3)" || exit 1

CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8000}"]
