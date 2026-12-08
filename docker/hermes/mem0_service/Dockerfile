FROM python:3.12.11-slim-bookworm
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 MEM0_TELEMETRY=false TZ=UTC HOME=/state
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir --no-deps -r requirements.txt \
    && groupadd --gid 10001 memory \
    && useradd --uid 10001 --gid 10001 --no-create-home memory \
    && mkdir /state && chown 10001:10001 /state
COPY app.py .
USER 10001:10001
EXPOSE 8080
CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8080", "--workers", "1", "--limit-concurrency", "24", "--timeout-keep-alive", "5", "--no-access-log"]
