# StressGuard AI engine: a small stateless web service.
# Build:  docker build -t stressguard-ai-engine .
# Run:    docker run --rm -p 8080:8080 -e STRESSGUARD_AI_API_KEY=<at least 32 random characters> stressguard-ai-engine
# The image holds no data, no model file and no secret. The API key is given when the container starts.
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /app
COPY requirements.txt .
RUN pip install -r requirements.txt

COPY stressguard_ai ./stressguard_ai

# Run as a normal user, never as root.
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin app
USER 10001

ENV PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=4s --start-period=10s --retries=3 \
  CMD python -c "import os,urllib.request;urllib.request.urlopen('http://127.0.0.1:'+os.environ.get('PORT','8080')+'/health',timeout=3)"

CMD ["sh", "-c", "exec uvicorn stressguard_ai.api:app --host 0.0.0.0 --port ${PORT} --no-server-header"]
