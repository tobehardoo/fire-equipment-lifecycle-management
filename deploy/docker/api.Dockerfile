FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUTF8=1 \
    PYTHONIOENCODING=utf-8 \
    PYTHONPATH=/app/src \
    LOG_COLOR=false \
    LOG_LEVEL=INFO \
    TZ=Asia/Shanghai \
    PIP_INDEX_URL=https://mirrors.cloud.tencent.com/pypi/simple \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /app

RUN apt-get update \
 && apt-get install -y --no-install-recommends tzdata fonts-noto-cjk \
 && rm -rf /var/lib/apt/lists/*

COPY requirements.txt /app/requirements.txt
RUN pip install --no-cache-dir -r /app/requirements.txt

COPY src/ /app/src/
COPY langgraph.json /app/langgraph.json

# langgraph.json 的 env 字段指向 .env；容器内以环境变量为准，这里只放空文件占位。
# 真实 .env 由 .dockerignore 排除，不会进入镜像。
RUN touch /app/.env

EXPOSE 18000 18081 18082

CMD ["uvicorn", "api.chat:app", "--host", "0.0.0.0", "--port", "18000", "--workers", "1"]
