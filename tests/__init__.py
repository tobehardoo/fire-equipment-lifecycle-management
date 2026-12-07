"""离线单元测试默认环境隔离：屏蔽 `.env` 并注入占位模型凭据。"""

import os

os.environ.setdefault("PYTHON_DOTENV_DISABLED", "1")
os.environ.setdefault("DEEPSEEK_API_KEY", "offline-test")
os.environ.setdefault("DEEPSEEK_BASE_URL", "http://127.0.0.1:1")
