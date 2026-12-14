"""基于 PostgreSQL 的账号密码认证与注册验证码接口。"""

from __future__ import annotations

import base64
import asyncio
import hashlib
import html
import json
import logging
import os
import secrets
import re
import threading
import time
import uuid
from collections.abc import AsyncIterator, Iterator
from contextlib import AbstractContextManager, ExitStack, asynccontextmanager, contextmanager
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import psycopg
from fastapi import APIRouter, HTTPException, Query, Request, Response
from psycopg.rows import DictRow, dict_row
from psycopg_pool import ConnectionPool

from agent.env import load_project_dotenv
from agent.erp_read_grants import verify_read_grant
from agent.schema import AuthRequest, AuthResponse, CaptchaResponse, RegisterRequest


CAPTCHA_TTL_SECONDS = 300
CAPTCHA_LENGTH = 4
SESSION_COOKIE_NAME = "myagent_session"
SESSION_TTL_DAYS = 7
PBKDF2_ITERATIONS = 600_000
# 失败限流：同一账号连续失败达到阈值后短暂锁定，挡住在线撞库；
# 仅存进程内，多 worker 部署需换共享存储（与验证码同一限制）。
LOGIN_MAX_FAILURES = 8
LOGIN_LOCK_SECONDS = 60
COOKIE_SECURE = os.getenv("MYAGENT_COOKIE_SECURE", "false").lower() in {"1", "true", "yes"}
# shortcut: fixed local dev admin/admin account, disable or rotate before any public deployment
DEFAULT_ADMIN_ACCOUNT = "admin"
DEFAULT_ADMIN_PASSWORD = "admin"
DEFAULT_ADMIN_BUSINESS_USERNAME = "admin"
PROJECT_ROOT = Path(__file__).resolve().parents[2]

# 启动器与直接 uvicorn 启动都应读取同一份本地配置；环境变量始终优先于 .env。
load_project_dotenv(PROJECT_ROOT)
PG_HOST = os.getenv("MYAGENT_AUTH_PG_HOST", "127.0.0.1")
PG_PORT = int(os.getenv("MYAGENT_AUTH_PG_PORT", "5432"))
PG_DATABASE = os.getenv("MYAGENT_AUTH_PG_DATABASE", "myagent_auth")
# 业务库与认证库同实例不同 database（ADR 0006）；角色只在 app_user 里（ADR 0010）。
PG_ERP_DATABASE = os.getenv("MYAGENT_ERP_PG_DATABASE", "fire_safety_db")
PG_USER = os.getenv("MYAGENT_AUTH_PG_USER", "firesafety")
PG_PASSWORD = os.getenv("MYAGENT_AUTH_PG_PASSWORD", "firesafety_dev")

if not re.fullmatch(r"[A-Za-z0-9_]+", PG_DATABASE):
    raise RuntimeError("MYAGENT_AUTH_PG_DATABASE 只能包含字母、数字和下划线")

if not re.fullmatch(r"[A-Za-z0-9_]+", PG_ERP_DATABASE):
    raise RuntimeError("MYAGENT_ERP_PG_DATABASE 只能包含字母、数字和下划线")

logger = logging.getLogger(__name__)


@dataclass
class _Captcha:
    answer: str
    expires_at: float


_captchas: dict[str, _Captcha] = {}
# account -> (失败次数, 锁定截止时间)
_login_failures: dict[str, tuple[int, float]] = {}


class AuthRepository:
    """封装认证用户与持久化会话的 PostgreSQL 访问。"""

    def __init__(self) -> None:
        self._initialized = False
        self._initialization_lock = threading.Lock()
        self._auth_pool: ConnectionPool[psycopg.Connection[DictRow]] | None = None
        self._erp_pool: ConnectionPool[psycopg.Connection[DictRow]] | None = None

    @staticmethod
    def _connection_options(database: str) -> dict[str, object]:
        return {
            "host": PG_HOST,
            "port": PG_PORT,
            "dbname": database,
            "user": PG_USER,
            "password": PG_PASSWORD,
            "autocommit": True,
            "row_factory": dict_row,
            "connect_timeout": 15,
        }

    @contextmanager
    def connection_pools(self) -> Iterator[None]:
        """每个 API 进程各持有两个池，启动时由后台线程预建连接。"""
        with ExitStack() as resources:
            def open_pool(name: str, database: str) -> ConnectionPool[psycopg.Connection[DictRow]]:
                pool = ConnectionPool(
                    name=name, kwargs=self._connection_options(database),
                    min_size=1, max_size=4, open=False, timeout=20,
                    check=ConnectionPool.check_connection,
                )
                resources.callback(pool.close)
                pool.open()
                return pool

            auth_pool = open_pool("auth", PG_DATABASE)
            erp_pool = open_pool("auth-erp", PG_ERP_DATABASE)
            self._auth_pool, self._erp_pool = auth_pool, erp_pool
            try:
                yield
            finally:
                self._auth_pool = self._erp_pool = None

    def _connect(self, *, database: bool = True) -> AbstractContextManager[psycopg.Connection[DictRow]]:
        if database and self._auth_pool is not None:
            return self._auth_pool.connection()
        # 创建认证库需要先访问 postgres，独立运维命令也保留一次性连接。
        return psycopg.connect(**self._connection_options(PG_DATABASE if database else "postgres"))

    def _connect_erp(self) -> AbstractContextManager[psycopg.Connection[DictRow]]:
        if self._erp_pool is not None:
            return self._erp_pool.connection()
        return psycopg.connect(**self._connection_options(PG_ERP_DATABASE))

    def has_business_permission(self, business_user_id: int | None, permission_key: str) -> bool:
        """按 ADR 0015 实时校验业务人员是否具备指定动作权限。"""
        if business_user_id is None or not permission_key:
            return False
        try:
            with self._connect_erp() as connection:
                record = connection.execute(
                    """
                    SELECT EXISTS (
                        SELECT 1
                        FROM system_assignment a
                        JOIN app_user u ON u.id = a.user_id AND u.status = 1 AND u.deleted = 0
                        JOIN system_role r ON r.role_key = a.role_key AND r.enabled
                        JOIN system_role_permission rp ON rp.role_key = r.role_key
                        JOIN system_permission p ON p.permission_key = rp.permission_key
                        LEFT JOIN system_department d ON d.id = a.department_id AND d.enabled
                        WHERE a.user_id = %s
                          AND p.permission_key = %s
                          AND (
                              (r.role_key = 'admin' AND r.platform AND a.department_id IS NULL)
                              OR (r.platform AND p.platform AND a.department_id IS NULL)
                              OR (NOT r.platform AND NOT p.platform AND d.id IS NOT NULL)
                          )
                    ) AS allowed
                    """,
                    (business_user_id, permission_key),
                ).fetchone()
        except psycopg.Error as error:
            logger.warning("业务动作权限查询失败，按无权限处理：%s", error)
            return False
        return bool(record and record.get("allowed"))

    def find_business_identity(self, business_user_id: int | None) -> dict | None:
        """通过已绑定的业务 ID 读取有效人员当前角色。

        业务库不可用或该账号在业务库未建档时返回 ``None``，而不是猜一个缺省角色：
        前端据此降级为只读，避免"业务库挂了就把所有人当成某个角色"的静默提权。

        同时返回业务主键，是因为采购申请、审批、待办处理都要写"谁做的"（ADR 0005），
        而认证库的 user_id 与业务库 app_user.id 是两套编号，前端无法自行换算。
        """
        if business_user_id is None:
            return None
        try:
            with self._connect_erp() as connection:
                record = connection.execute(
                    """
                    SELECT u.id, u.role, EXISTS (
                        SELECT 1 FROM system_assignment a
                        JOIN system_role r ON r.role_key = a.role_key AND r.enabled AND r.platform
                        JOIN system_role_permission rp ON rp.role_key = r.role_key
                        JOIN system_permission p ON p.permission_key = rp.permission_key AND p.platform
                        WHERE a.user_id = u.id AND a.department_id IS NULL
                          AND p.permission_key = 'system.manage'
                    ) AS platform_admin
                    FROM app_user u WHERE u.id = %s AND u.deleted = 0 AND u.status = 1
                    """,
                    (business_user_id,),
                ).fetchone()
        except psycopg.Error as error:
            logger.warning("业务库身份查询失败，本次登录降级为只读：%s", error)
            return None
        if record is None:
            return None
        return {"id": record["id"], "role": record["role"], "platform_admin": record["platform_admin"]}

    def bind_business_account(
        self, account: str, business_username: str, *, password_hash: str | None = None,
        allow_inactive: bool = False,
        actor_user_id: str | None = None,
    ) -> bool:
        """绑定认证账号；系统管理可先绑定停用中的新业务人员，再显式启用。"""
        with self._connect_erp() as connection:
            business_user = connection.execute(
                "SELECT id FROM app_user WHERE username = %s AND deleted = 0 AND (status = 1 OR %s)",
                (business_username, allow_inactive),
            ).fetchone()
        if business_user is None:
            return False
        business_user_id = business_user["id"]
        with self._connect() as connection:
            with connection.transaction():
                if password_hash is not None:
                    created = connection.execute(
                        "INSERT INTO auth_users (user_id, account, password_hash, business_user_id) "
                        "VALUES (%s, %s, %s, %s) ON CONFLICT (account) DO NOTHING",
                        (f"u-{uuid.uuid4().hex}", account, password_hash, business_user_id),
                    ).rowcount == 1
                    if created and actor_user_id:
                        self._audit_managed(connection, actor_user_id, "create", account, business_user_id)
                    return created
                result = connection.execute(
                    "UPDATE auth_users SET business_user_id = %s WHERE account = %s "
                    "AND (business_user_id IS NULL OR business_user_id = %s) RETURNING user_id",
                    (business_user_id, account, business_user_id),
                ).fetchone()
                if result is None:
                    return False
                # 绑定后重新登录，避免把已有会话的权限静默升级。
                connection.execute("DELETE FROM auth_sessions WHERE user_id = %s", (result["user_id"],))
                if actor_user_id:
                    self._audit_managed(connection, actor_user_id, "bind", account, business_user_id)
        return True

    @staticmethod
    def _audit_managed(connection: psycopg.Connection, actor_user_id: str, action: str,
                       account: str, business_user_id: int) -> None:
        connection.execute("""
                INSERT INTO auth_admin_audit(actor_user_id,action,target_account,business_user_id)
                VALUES (%s,%s,%s,%s)
                """, (actor_user_id, action, account, business_user_id))

    def ensure_initialized(self) -> None:
        """创建认证库和表；此方法可重复调用且不覆盖已有用户。"""
        if self._initialized:
            return
        with self._initialization_lock:
            if self._initialized:
                return
            # PostgreSQL 没有 CREATE DATABASE IF NOT EXISTS，只能先查 pg_database。
            # 建库语句也不能处于事务块内，故依赖 autocommit。
            with self._connect(database=False) as connection:
                exists = connection.execute(
                    "SELECT 1 FROM pg_database WHERE datname = %s", (PG_DATABASE,)
                ).fetchone()
                if exists is None:
                    connection.execute(f'CREATE DATABASE "{PG_DATABASE}"')
            with self._connect() as connection:
                connection.execute(
                    """
                    CREATE TABLE IF NOT EXISTS auth_users (
                        user_id VARCHAR(38) PRIMARY KEY,
                        account VARCHAR(20) NOT NULL UNIQUE,
                        password_hash VARCHAR(255) NOT NULL,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """
                )
                connection.execute(
                    "ALTER TABLE auth_users ADD COLUMN IF NOT EXISTS business_user_id bigint"
                )
                connection.execute(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_users_business_user_id "
                    "ON auth_users (business_user_id) WHERE business_user_id IS NOT NULL"
                )
                connection.execute(
                    """
                    CREATE TABLE IF NOT EXISTS auth_sessions (
                        session_hash VARCHAR(64) PRIMARY KEY,
                        user_id VARCHAR(38) NOT NULL
                            REFERENCES auth_users(user_id) ON DELETE CASCADE,
                        expires_at TIMESTAMP NOT NULL,
                        created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """
                )
                connection.execute(
                    "CREATE INDEX IF NOT EXISTS idx_auth_sessions_expires_at "
                    "ON auth_sessions (expires_at)"
                )
                connection.execute("""
                    CREATE TABLE IF NOT EXISTS auth_admin_audit (
                        id bigserial PRIMARY KEY,
                        actor_user_id varchar(38) NOT NULL,
                        action varchar(20) NOT NULL,
                        target_account varchar(20) NOT NULL,
                        business_user_id bigint NOT NULL,
                        changed_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                """)
                connection.execute("ALTER TABLE auth_admin_audit ADD COLUMN IF NOT EXISTS details_json jsonb")
                self._ensure_default_admin(connection)
            self._initialized = True

    def _ensure_default_admin(self, connection: psycopg.Connection[DictRow]) -> None:
        """在认证库初始化时确保固定本地管理员账号 admin/admin 存在并绑定业务 admin。"""
        existing = connection.execute(
            "SELECT user_id FROM auth_users WHERE account = %s",
            (DEFAULT_ADMIN_ACCOUNT,),
        ).fetchone()
        if existing is not None:
            return
        try:
            with self._connect_erp() as erp_connection:
                admin_user = erp_connection.execute(
                    "SELECT id FROM app_user WHERE username = %s AND deleted = 0 AND status = 1",
                    (DEFAULT_ADMIN_BUSINESS_USERNAME,),
                ).fetchone()
        except psycopg.Error as error:
            logger.warning("初始化固定管理员时业务库不可用，已跳过：%s", error)
            return
        if admin_user is None:
            return
        admin_id = admin_user["id"]
        # 避免抢占已绑定到业务 admin 的其他认证账号（例如隔离测试创建的临时账号）。
        occupied = connection.execute(
            "SELECT 1 FROM auth_users WHERE business_user_id = %s",
            (admin_id,),
        ).fetchone()
        if occupied is not None:
            return
        connection.execute(
            "INSERT INTO auth_users (user_id, account, password_hash, business_user_id) "
            "VALUES (%s, %s, %s, %s) ON CONFLICT (account) DO NOTHING",
            (f"u-{DEFAULT_ADMIN_ACCOUNT}", DEFAULT_ADMIN_ACCOUNT, _hash_password(DEFAULT_ADMIN_PASSWORD), admin_id),
        )

    def create_user(self, account: str, password_hash: str) -> dict[str, str] | None:
        """创建账号；账号已存在时返回 ``None``。"""
        user_id = f"u-{uuid.uuid4().hex}"
        try:
            with self._connect() as connection:
                connection.execute(
                    "INSERT INTO auth_users (user_id, account, password_hash) VALUES (%s, %s, %s)",
                    (user_id, account, password_hash),
                )
        except psycopg.errors.UniqueViolation:
            return None
        return {"user_id": user_id, "username": account}

    def find_user_by_account(self, account: str) -> dict[str, str | int | None] | None:
        """返回验证密码所需的用户记录，不存在时返回 ``None``。"""
        with self._connect() as connection:
            return connection.execute(
                "SELECT user_id, account, password_hash, business_user_id FROM auth_users WHERE account = %s",
                (account,),
            ).fetchone()

    def create_session(self, user_id: str) -> str:
        """创建一周有效的随机会话，并只持久化其 SHA-256 摘要。"""
        token = secrets.token_urlsafe(32)
        session_hash = _hash_session_token(token)
        expires_at = datetime.now(UTC) + timedelta(days=SESSION_TTL_DAYS)
        with self._connect() as connection:
            connection.execute(
                "DELETE FROM auth_sessions WHERE expires_at <= (now() AT TIME ZONE 'utc')"
            )
            connection.execute(
                "INSERT INTO auth_sessions (session_hash, user_id, expires_at) VALUES (%s, %s, %s)",
                (session_hash, user_id, expires_at.replace(tzinfo=None)),
            )
        return token

    def find_session_user(self, token: str) -> dict[str, str | int | None] | None:
        """验证会话令牌并返回当前登录用户。"""
        return self.find_session_user_by_hash(_hash_session_token(token))

    def find_session_user_by_hash(self, session_hash: str) -> dict[str, str | int | None] | None:
        with self._connect() as connection:
            record = connection.execute(
                """
                SELECT u.user_id, u.account, u.business_user_id
                FROM auth_sessions AS s
                INNER JOIN auth_users AS u ON u.user_id = s.user_id
                WHERE s.session_hash = %s AND s.expires_at > (now() AT TIME ZONE 'utc')
                """,
                (session_hash,),
            ).fetchone()
        if record is None:
            return None
        return {
            "user_id": record["user_id"],
            "username": record["account"],
            "business_user_id": record["business_user_id"],
        }

    def delete_session(self, token: str) -> None:
        """删除退出登录时提供的会话，未知令牌无需报错。"""
        with self._connect() as connection:
            connection.execute(
                "DELETE FROM auth_sessions WHERE session_hash = %s", (_hash_session_token(token),)
            )

    def managed_accounts(self) -> list[dict]:
        with self._connect() as connection:
            return list(connection.execute("""
                    SELECT account,business_user_id FROM auth_users
                    WHERE business_user_id IS NOT NULL ORDER BY account
                    """).fetchall())

    def reset_managed_password(self, business_user_id: int, password_hash: str,
                               actor_user_id: str | None = None) -> bool:
        with self._connect() as connection:
            with connection.transaction():
                account = connection.execute("""
                        UPDATE auth_users SET password_hash=%s WHERE business_user_id=%s
                        RETURNING user_id,account
                        """, (password_hash, business_user_id)).fetchone()
                if account is None:
                    return False
                connection.execute("DELETE FROM auth_sessions WHERE user_id=%s", (account["user_id"],))
                if actor_user_id:
                    self._audit_managed(connection, actor_user_id, "reset_password", account["account"], business_user_id)
        return True

    def change_own_password(self, user_id: str, password_hash: str) -> bool:
        with self._connect() as connection:
            with connection.transaction():
                account = connection.execute("""
                        UPDATE auth_users SET password_hash=%s WHERE user_id=%s
                        RETURNING user_id,account,business_user_id
                        """, (password_hash, user_id)).fetchone()
                if account is None:
                    return False
                connection.execute("DELETE FROM auth_sessions WHERE user_id=%s", (user_id,))
                if account.get("business_user_id") is not None:
                    self._audit_managed(
                        connection, user_id, "change_password", account["account"], account["business_user_id"]
                    )
        return True

    def managed_audit(self, current: int = 1, size: int = 20, action: str = "",
                      target_account: str = "") -> dict:
        filters = []
        values: list[Any] = []
        if action:
            filters.append("action=%s")
            values.append(action)
        if target_account:
            filters.append("POSITION(LOWER(%s) IN LOWER(target_account))>0")
            values.append(target_account)
        where = " WHERE " + " AND ".join(filters) if filters else ""
        with self._connect() as connection:
            total = connection.execute("SELECT count(*) AS count FROM auth_admin_audit" + where,
                                       values).fetchone()["count"]
            rows = list(connection.execute("""
                    SELECT id,actor_user_id,action,target_account,business_user_id,details_json,changed_at
                    FROM auth_admin_audit
                    """ + where + " ORDER BY id DESC LIMIT %s OFFSET %s",
                    [*values, size, (current - 1) * size]).fetchall())
            return {"current": current, "size": size, "total": total,
                    "pages": (total + size - 1) // size, "records": rows}

    def record_agent_settings_change(self, actor_user_id: str, business_user_id: int,
                                     fields: list[str]) -> None:
        with self._connect() as connection:
            connection.execute("""
                    INSERT INTO auth_admin_audit(actor_user_id,action,target_account,business_user_id,details_json)
                    VALUES (%s,'agent_settings','agent-settings',%s,%s::jsonb)
                    """, (actor_user_id, business_user_id, json.dumps({"fields": fields})))


async def audit_agent_settings_change(user: dict, fields: list[str]) -> None:
    await asyncio.to_thread(_repository.record_agent_settings_change,
                            user["user_id"], user["business_user_id"], fields)


_repository = AuthRepository()


@asynccontextmanager
async def _auth_lifespan(_: object) -> AsyncIterator[None]:
    with _repository.connection_pools():
        yield


router = APIRouter(prefix="/auth", tags=["auth"], lifespan=_auth_lifespan)


# 与真实密码同迭代次数的固定摘要，仅用于账号不存在时抹平时序差
_DUMMY_PASSWORD_HASH = "pbkdf2_sha256$600000$00000000000000000000000000000000$" + "0" * 64


def _hash_session_token(token: str) -> str:
    """生成固定长度会话摘要，数据库中不保存可直接使用的 Cookie 值。"""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def _hash_password(password: str) -> str:
    """使用独立随机盐生成 PBKDF2 密码哈希。"""
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, PBKDF2_ITERATIONS)
    return f"pbkdf2_sha256${PBKDF2_ITERATIONS}${salt.hex()}${digest.hex()}"


def _verify_password(password: str, encoded: str) -> bool:
    """使用常量时间比较校验已保存的 PBKDF2 密码哈希。"""
    try:
        algorithm, iteration_text, salt_text, digest_text = encoded.split("$", maxsplit=3)
        if algorithm != "pbkdf2_sha256":
            return False
        digest = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), bytes.fromhex(salt_text), int(iteration_text),
        )
        return secrets.compare_digest(digest.hex(), digest_text)
    except (TypeError, ValueError):
        return False


async def _repository_call(method, *args):
    """将同步数据库调用隔离到工作线程，避免阻塞 FastAPI 事件循环。"""
    return await asyncio.to_thread(method, *args)


async def is_admin_user(user: dict[str, Any]) -> bool:
    """每次按平台任职与 system.manage 动作检查管理员，不信任旧角色字段。"""
    identity = await _repository_call(_repository.find_business_identity, user.get("business_user_id"))
    return identity is not None and identity.get("platform_admin") is True


async def has_business_permission(business_user_id: int | None, permission_key: str) -> bool:
    """按 ADR 0015 实时校验业务人员是否具备指定动作权限。"""
    return await _repository_call(_repository.has_business_permission, business_user_id, permission_key)


async def _ensure_repository() -> None:
    """确保认证数据库已初始化，并将连接故障转换为可理解的服务错误。"""
    try:
        await _repository_call(_repository.ensure_initialized)
    except psycopg.Error as error:
        raise HTTPException(status_code=503, detail="认证数据库暂时不可用，请稍后重试") from error


def _captcha_svg(answer: str) -> str:
    """生成带干扰图形和旋转数字的验证码 SVG。"""
    lines = "".join(
        f'<path d="M{secrets.randbelow(180)} {secrets.randbelow(56)} '
        f'L{secrets.randbelow(180)} {secrets.randbelow(56)}" />'
        for _ in range(8)
    )
    noise = "".join(
        f'<circle cx="{secrets.randbelow(180)}" cy="{secrets.randbelow(56)}" '
        f'r="{1 + secrets.randbelow(3)}" />'
        for _ in range(32)
    )
    digits = "".join(
        f'<text x="{22 + index * 38}" y="38" transform="rotate({secrets.randbelow(25) - 12} '
        f' {38 + index * 38} 28)">{html.escape(digit)}</text>'
        for index, digit in enumerate(answer)
    )
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" width="180" height="56" viewBox="0 0 180 56">'
        '<rect width="180" height="56" rx="8" fill="#e8edf2"/>'
        '<g fill="none" stroke="#8aa0b5" stroke-width="1.2" opacity=".75">'
        f'{lines}</g><g fill="#59738b" opacity=".5">{noise}</g>'
        '<g font-family="Arial,sans-serif" font-size="29" font-weight="700" fill="#16324a">'
        f"{digits}</g></svg>"
    )


def _new_captcha() -> CaptchaResponse:
    """创建验证码并只返回图片，不暴露答案。"""
    _purge_captchas()
    while len(_captchas) >= 2_000:
        _captchas.pop(next(iter(_captchas)), None)
    captcha_id = uuid.uuid4().hex
    answer = "".join(str(secrets.randbelow(10)) for _ in range(CAPTCHA_LENGTH))
    _captchas[captcha_id] = _Captcha(answer=answer, expires_at=time.monotonic() + CAPTCHA_TTL_SECONDS)
    image = base64.b64encode(_captcha_svg(answer).encode("utf-8")).decode("ascii")
    return CaptchaResponse(captcha_id=captcha_id, image=f"data:image/svg+xml;base64,{image}")


def _purge_captchas() -> None:
    now = time.monotonic()
    for captcha_id, captcha in list(_captchas.items()):
        if captcha.expires_at <= now:
            _captchas.pop(captcha_id, None)


def _verify_captcha(request: AuthRequest) -> None:
    captcha = _captchas.pop(request.captcha_id, None)
    if captcha is None or captcha.expires_at <= time.monotonic() or not secrets.compare_digest(
        captcha.answer, request.captcha.strip()
    ):
        raise HTTPException(status_code=400, detail="验证码错误或已过期，请刷新后重试")


@router.get("/captcha", response_model=CaptchaResponse)
async def get_captcha() -> CaptchaResponse:
    return _new_captcha()


def _set_session_cookie(response: Response, token: str) -> None:
    """写入 HttpOnly 登录 Cookie，浏览器 JavaScript 不可读取其内容。"""
    response.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        max_age=SESSION_TTL_DAYS * 24 * 60 * 60,
        httponly=True,
        samesite="lax",
        # 本地 HTTP 开发默认 false；生产通过 MYAGENT_COOKIE_SECURE=true 打开
        secure=COOKIE_SECURE,
        path="/",
    )


def _auth_response(user: dict, identity: dict | None) -> AuthResponse:
    """保留经认证绑定的业务编号，由业务服务检查该人员的当前任职和启用状态。"""
    return AuthResponse(
        user_id=user["user_id"],
        username=user.get("account") or user.get("username"),
        role=identity["role"] if identity else None,
        business_user_id=user.get("business_user_id"),
        platform_admin=bool(identity and identity.get("platform_admin")),
    )


@router.post("/register", response_model=AuthResponse)
async def register(request: RegisterRequest, response: Response) -> AuthResponse:
    """验证注册验证码，创建认证用户并建立登录会话。"""
    _verify_captcha(request)
    await _ensure_repository()
    password_hash = await asyncio.to_thread(_hash_password, request.password)
    created = await _repository_call(_repository.create_user, request.account, password_hash)
    if created is None:
        raise HTTPException(status_code=409, detail="账号已注册，请直接登录")
    token = await _repository_call(_repository.create_session, created["user_id"])
    _set_session_cookie(response, token)
    return _auth_response(created, None)


@router.post("/login", response_model=AuthResponse)
async def login(request: AuthRequest, response: Response) -> AuthResponse:
    """校验账号密码并建立登录会话；统一错误信息避免泄露账号是否存在。"""
    now = time.monotonic()
    failures, locked_until = _login_failures.get(request.account, (0, 0.0))
    if now < locked_until:
        raise HTTPException(status_code=429, detail="尝试次数过多，请稍后再试")
    if locked_until and now >= locked_until:
        failures = 0
        locked_until = 0.0

    await _ensure_repository()
    user = await _repository_call(_repository.find_user_by_account, request.account)
    # 账号不存在时也跑一次等价 PBKDF2，消除"存在与否"的响应耗时差（用户枚举侧信道）
    encoded = user["password_hash"] if user is not None else _DUMMY_PASSWORD_HASH
    valid = await asyncio.to_thread(_verify_password, request.password, encoded)
    if user is None or not valid:
        failures += 1
        locked_until = now + LOGIN_LOCK_SECONDS if failures >= LOGIN_MAX_FAILURES else 0.0
        if len(_login_failures) >= 10_000 and request.account not in _login_failures:
            _login_failures.pop(next(iter(_login_failures)), None)
        _login_failures[request.account] = (failures, locked_until)
        raise HTTPException(status_code=401, detail="账号或密码错误")
    _login_failures.pop(request.account, None)
    token = await _repository_call(_repository.create_session, user["user_id"])
    identity = await _repository_call(_repository.find_business_identity, user.get("business_user_id"))
    _set_session_cookie(response, token)
    return _auth_response(user, identity)


@router.get("/me", response_model=AuthResponse)
async def get_current_user(request: Request) -> AuthResponse:
    """返回当前 Cookie 对应用户，前端据此在加载时校验登录状态。"""
    user = await require_http_user(request)
    identity = await _repository_call(_repository.find_business_identity, user.get("business_user_id"))
    return _auth_response(user, identity)


@router.get("/erp-read-identity", response_model=AuthResponse, include_in_schema=False)
async def get_erp_read_identity(request: Request) -> AuthResponse:
    grant = request.headers.get("X-Firesafety-Read-Grant", "")
    session_hash = verify_read_grant(grant)
    if not session_hash:
        raise HTTPException(status_code=401, detail="ERP 查询授权已失效")
    await _ensure_repository()
    user = await _repository_call(_repository.find_session_user_by_hash, session_hash)
    if user is None:
        raise HTTPException(status_code=401, detail="登录已失效，请重新登录")
    identity = await _repository_call(_repository.find_business_identity, user.get("business_user_id"))
    return _auth_response(user, identity)


async def require_http_user(request: Request) -> dict:
    """从真实 HTTP 会话返回身份，不接受调用方声明的用户。"""
    token = request.cookies.get(SESSION_COOKIE_NAME)
    if not token:
        raise HTTPException(status_code=401, detail="登录已失效，请重新登录")
    await _ensure_repository()
    user = await _repository_call(_repository.find_session_user, token)
    if user is None:
        raise HTTPException(status_code=401, detail="登录已失效，请重新登录")
    return user


@router.post("/logout", status_code=204)
async def logout(request: Request, response: Response) -> Response:
    """删除当前持久化会话并清除浏览器 Cookie。"""
    token = request.cookies.get(SESSION_COOKIE_NAME)
    if token:
        await _ensure_repository()
        await _repository_call(_repository.delete_session, token)
    response.delete_cookie(SESSION_COOKIE_NAME, path="/")
    # 直接返回注入的 Response 时，路由装饰器的 status_code 不会覆盖默认 200。
    response.status_code = 204
    return response


@router.post("/change-password")
async def change_own_password(request: Request, response: Response) -> dict:
    """已登录用户自助修改密码：验证原密码、更新哈希并轮换登录会话。"""
    session_user = await require_http_user(request)
    try:
        data = await request.json()
    except Exception:
        data = {}
    if not isinstance(data, dict):
        raise HTTPException(status_code=422, detail="请求体格式无效")
    current_password = data.get("current_password")
    new_password = data.get("new_password")
    if (
        not isinstance(current_password, str)
        or not isinstance(new_password, str)
        or not 8 <= len(new_password) <= 64
    ):
        raise HTTPException(status_code=422, detail="新密码长度须为 8–64 位")
    if current_password == new_password:
        raise HTTPException(status_code=422, detail="新密码不能与原密码相同")
    account = session_user.get("username") or ""
    record = await _repository_call(_repository.find_user_by_account, account)
    if record is None or not await asyncio.to_thread(_verify_password, current_password, record["password_hash"]):
        raise HTTPException(status_code=400, detail="原密码错误")
    new_password_hash = await asyncio.to_thread(_hash_password, new_password)
    changed = await _repository_call(
        _repository.change_own_password, session_user["user_id"], new_password_hash
    )
    if not changed:
        raise HTTPException(status_code=404, detail="认证账号不存在")
    new_token = await _repository_call(_repository.create_session, session_user["user_id"])
    _set_session_cookie(response, new_token)
    return {"changed": True}


async def _require_management_admin(request: Request) -> dict:
    user = await require_http_user(request)
    if not await is_admin_user(user):
        raise HTTPException(status_code=403, detail="仅平台管理员可以管理账号")
    return user


async def _management_payload(request: Request) -> dict:
    payload = bytearray()
    async for chunk in request.stream():
        if len(payload) + len(chunk) > 4096:
            raise HTTPException(status_code=413, detail="账号管理请求过长")
        payload.extend(chunk)
    try:
        data = json.loads(payload)
    except (ValueError, UnicodeError, RecursionError):
        raise HTTPException(status_code=422, detail="账号管理请求格式无效") from None
    if not isinstance(data, dict):
        raise HTTPException(status_code=422, detail="账号管理请求格式无效")
    return data


@router.get("/admin/accounts")
async def list_managed_accounts(request: Request, response: Response) -> list[dict]:
    await _require_management_admin(request)
    response.headers["Cache-Control"] = "no-store"
    return await _repository_call(_repository.managed_accounts)


@router.post("/admin/accounts", status_code=201)
async def create_managed_account(request: Request) -> dict:
    actor = await _require_management_admin(request)
    data = await _management_payload(request)
    account, business_username, password = data.get("account"), data.get("business_username"), data.get("password")
    if not isinstance(account, str) or not re.fullmatch(r"\d{6,20}", account) \
            or not isinstance(business_username, str) or not re.fullmatch(r"[A-Za-z0-9_.-]{2,50}", business_username) \
            or not isinstance(password, str) or not 8 <= len(password) <= 64:
        raise HTTPException(status_code=422, detail="账号、业务用户名或密码格式无效")
    try:
        password_hash = await asyncio.to_thread(_hash_password, password)
        created = await asyncio.to_thread(_repository.bind_business_account, account, business_username,
                                          password_hash=password_hash, allow_inactive=True,
                                          actor_user_id=actor["user_id"])
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status_code=409, detail="账号或业务人员已绑定") from None
    if not created:
        raise HTTPException(status_code=409, detail="业务人员不存在或账号已存在")
    return {"account": account, "business_username": business_username}


@router.post("/admin/accounts/bind")
async def bind_managed_account(request: Request) -> dict:
    actor = await _require_management_admin(request)
    data = await _management_payload(request)
    account, business_username = data.get("account"), data.get("business_username")
    if not isinstance(account, str) or not re.fullmatch(r"\d{6,20}", account) \
            or not isinstance(business_username, str) or not re.fullmatch(r"[A-Za-z0-9_.-]{2,50}", business_username):
        raise HTTPException(status_code=422, detail="账号或业务用户名格式无效")
    try:
        bound = await asyncio.to_thread(_repository.bind_business_account, account, business_username,
                                        allow_inactive=True, actor_user_id=actor["user_id"])
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status_code=409, detail="业务人员已绑定其他账号") from None
    if not bound:
        raise HTTPException(status_code=409, detail="账号不存在、业务人员不存在或账号已绑定其他人员")
    return {"account": account, "business_username": business_username}


@router.post("/admin/accounts/{business_user_id}/reset-password")
async def reset_managed_password(business_user_id: int, request: Request) -> dict:
    actor = await _require_management_admin(request)
    data = await _management_payload(request)
    password = data.get("password")
    if business_user_id <= 0 or not isinstance(password, str) or not 8 <= len(password) <= 64:
        raise HTTPException(status_code=422, detail="业务人员或密码格式无效")
    password_hash = await asyncio.to_thread(_hash_password, password)
    changed = await asyncio.to_thread(_repository.reset_managed_password, business_user_id,
                                      password_hash, actor["user_id"])
    if not changed:
        raise HTTPException(status_code=404, detail="业务人员尚未绑定认证账号")
    return {"reset": True}


@router.get("/admin/audit")
async def managed_account_audit(request: Request, response: Response,
                                current: int = Query(1, ge=1), size: int = Query(20, ge=1, le=100),
                                action: str = Query("", max_length=100),
                                target_account: str = Query("", max_length=100)) -> dict:
    await _require_management_admin(request)
    response.headers["Cache-Control"] = "no-store"
    return await _repository_call(_repository.managed_audit, current, size,
                                  action.strip(), target_account.strip())


def request_dependency(request: Request) -> Request:
    """FastAPI 依赖：把 Request 注入给业务端点，不能用 lambda（未标注参数会被当成 query）。"""
    return request


async def resolve_request_user_id(request: Request | None, declared: str | None) -> str:
    """业务端点的身份来源：有 HTTP 请求时强制取会话，杜绝伪造 user_id 越权。

    <p>单测直接调用端点函数时没有 Request（也无法带 Cookie），此时沿用声明值，
    保持既有测试契约；真实 HTTP 请求一定有 Request，身份只从会话派生。

    <p>这是 ADR 0010 的身份链路延伸：认证库 user_id 与业务库 app_user.id
    是两套编号，但会话里的 user_id 就是 auth_users.user_id，业务端点用它做归属键。
    """
    if request is None:
        if not declared:
            raise HTTPException(status_code=401, detail="缺少用户身份")
        return declared
    return (await require_http_user(request))["user_id"]


@router.get("/health", include_in_schema=False)
async def auth_health() -> Response:
    return Response(content="ok", media_type="text/plain")
