FROM python:3.12-slim

WORKDIR /app
COPY mitfahrt_server ./mitfahrt_server

RUN useradd --create-home --uid 10001 mitfahrt \
 && mkdir -p /app/data \
 && chown -R mitfahrt:mitfahrt /app
USER mitfahrt

EXPOSE 8088
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8088/api/v1/health', timeout=3)"

CMD ["python", "-m", "mitfahrt_server", "--config", "/app/config.json", "--host", "0.0.0.0", "--port", "8088"]
