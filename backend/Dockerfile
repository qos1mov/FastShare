# syntax=docker/dockerfile:1
# Production image for the FastShare backend: multi-stage, pinned base, non-root, healthcheck.
ARG PYTHON_IMAGE=python:3.14-slim@sha256:080b4f1282edb604b21e61dfca35d1d215ed6cd1c17de27ccfc34e6fadc4ee49

FROM ${PYTHON_IMAGE} AS build
ENV PIP_NO_CACHE_DIR=1 PIP_DISABLE_PIP_VERSION_CHECK=1
WORKDIR /build
COPY requirements.txt .
RUN python -m venv /opt/venv \
 && /opt/venv/bin/pip install --no-cache-dir -r requirements.txt

FROM ${PYTHON_IMAGE} AS runtime
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 PATH=/opt/venv/bin:$PATH \
    FASTSHARE_BLOB_LOCAL_DIR=/data/blobs
RUN groupadd --system --gid 10001 fastshare \
 && useradd --system --uid 10001 --gid fastshare --home-dir /app --shell /usr/sbin/nologin fastshare \
 && mkdir -p /data/blobs && chown -R fastshare:fastshare /data
WORKDIR /app
COPY --from=build /opt/venv /opt/venv
COPY --chown=fastshare:fastshare alembic.ini ./
COPY --chown=fastshare:fastshare migrations ./migrations
COPY --chown=fastshare:fastshare app ./app
USER fastshare
VOLUME ["/data"]
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD ["python", "-c", "import sys, urllib.request; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8000/healthz', timeout=4).status == 200 else 1)"]
# Migrations run only when a database is configured; then uvicorn replaces the shell.
CMD ["sh", "-c", "if [ -n \"$FASTSHARE_DATABASE_URL\" ]; then python -m alembic upgrade head || exit 1; fi; exec python -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --proxy-headers --timeout-graceful-shutdown 20"]
