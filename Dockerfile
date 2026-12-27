# Build JAR từ ZIP — JDK 17 + Maven + Gradle + FastAPI, chạy bằng user không phải root.
FROM eclipse-temurin:17-jdk-jammy

# Lấy Maven và Gradle hệ thống từ image chính thức (tránh phụ thuộc apt/gói cũ).
COPY --from=maven:3.9-eclipse-temurin-17 /usr/share/maven /opt/maven
COPY --from=gradle:8-jdk17 /opt/gradle /opt/gradle

ENV JAVA_HOME=/opt/java/openjdk \
    MAVEN_HOME=/opt/maven \
    GRADLE_HOME=/opt/gradle \
    PATH=/opt/maven/bin:/opt/gradle/bin:/opt/java/openjdk/bin:$PATH \
    PYTHONUNBUFFERED=1 \
    WORK_DIR=/data/work

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# User build không có quyền root.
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

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD curl -fs http://127.0.0.1:8000/api/health || exit 1

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
