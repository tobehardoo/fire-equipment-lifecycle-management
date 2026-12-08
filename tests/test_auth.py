"""PostgreSQL 认证接口的输入、凭据与会话回归测试。"""

from __future__ import annotations

import hashlib
import unittest
from unittest.mock import MagicMock, patch

from fastapi import HTTPException, Response
from pydantic import ValidationError
from starlette.requests import Request

from agent.schema import AuthRequest, RegisterRequest
from api import auth
from api import bind_business_account


class FakeAuthRepository:
    """隔离认证单元测试的内存仓储，接口与生产 PostgreSQL 仓储保持一致。"""

    def __init__(self) -> None:
        self.users: dict[str, dict[str, str | int]] = {}
        self.sessions: dict[str, str] = {}
        self.roles: dict[str, str] = {}
        self.business_ids: dict[str, int] = {}
        self.initialized = False

    def ensure_initialized(self) -> None:
        self.initialized = True

    def create_user(self, account: str, password_hash: str) -> dict[str, str] | None:
        if account in self.users:
            return None
        user_id = f"u-{account}"
        self.users[account] = {"user_id": user_id, "account": account, "password_hash": password_hash}
        return {"user_id": user_id, "username": account}

    def find_user_by_account(self, account: str) -> dict[str, str | int] | None:
        return self.users.get(account)

    def create_session(self, user_id: str) -> str:
        token = f"token-{user_id}"
        self.sessions[hashlib.sha256(token.encode("utf-8")).hexdigest()] = user_id
        return token

    def find_session_user(self, token: str) -> dict[str, str | int | None] | None:
        user_id = self.sessions.get(hashlib.sha256(token.encode("utf-8")).hexdigest())
        if user_id is None:
            return None
        account = next(account for account, user in self.users.items() if user["user_id"] == user_id)
        return {
            "user_id": user_id,
            "username": account,
            "business_user_id": self.users[account].get("business_user_id"),
        }

    def delete_session(self, token: str) -> None:
        self.sessions.pop(hashlib.sha256(token.encode("utf-8")).hexdigest(), None)

    def find_business_identity(self, business_user_id: int | None) -> dict | None:
        """模拟业务库 app_user 的身份查询；未建档返回 None。"""
        account = next((key for key, value in self.business_ids.items() if value == business_user_id), None)
        if account is None:
            return None
        return {"id": business_user_id, "role": self.roles[account]}


def make_request_with_cookie(token: str | None = None) -> Request:
    """创建只包含认证 Cookie 的最小 ASGI 请求。"""
    headers = [] if token is None else [(b"cookie", f"{auth.SESSION_COOKIE_NAME}={token}".encode("ascii"))]
    return Request({"type": "http", "method": "GET", "path": "/auth/me", "headers": headers})


class AuthPoolTests(unittest.TestCase):
    def test_lifespan_leases_each_database_from_its_own_pool(self) -> None:
        repository = auth.AuthRepository()
        auth_pool, erp_pool = MagicMock(), MagicMock()
        with (
            patch.object(auth, "ConnectionPool", side_effect=[auth_pool, erp_pool]) as create_pool,
            patch.object(auth.psycopg, "connect") as connect,
            repository.connection_pools(),
        ):
            for _ in range(2):
                with repository._connect() as connection:
                    self.assertIs(connection, auth_pool.connection.return_value.__enter__.return_value)
                with repository._connect_erp() as connection:
                    self.assertIs(connection, erp_pool.connection.return_value.__enter__.return_value)
            with repository._connect(database=False):
                pass
            self.assertEqual(connect.call_args.kwargs["dbname"], "postgres")
            self.assertEqual(connect.call_count, 1)
        self.assertEqual(
            [call.kwargs["kwargs"]["dbname"] for call in create_pool.call_args_list],
            [auth.PG_DATABASE, auth.PG_ERP_DATABASE],
        )
        for pool in (auth_pool, erp_pool):
            pool.open.assert_called_once()
            pool.close.assert_called_once()
            self.assertEqual(pool.connection.call_count, 2)

    def test_pools_close_on_error_and_new_lifespan_creates_fresh_pools(self) -> None:
        repository = auth.AuthRepository()
        pools = [MagicMock() for _ in range(4)]
        with patch.object(auth, "ConnectionPool", side_effect=pools):
            with self.assertRaisesRegex(RuntimeError, "shutdown"), repository.connection_pools():
                raise RuntimeError("shutdown")
            for pool in pools[:2]:
                pool.close.assert_called_once()
            with repository.connection_pools():
                self.assertIs(repository._auth_pool, pools[2])
                self.assertIs(repository._erp_pool, pools[3])


class ProvisioningTests(unittest.TestCase):
    def test_creation_hashes_password_before_saving(self) -> None:
        with (
            patch("sys.argv", ["bind_business_account", "12345678", "safety01", "--create"]),
            patch.object(bind_business_account, "getpass", side_effect=["test-password"] * 2),
            patch.object(bind_business_account, "AuthRepository") as repository,
            patch("builtins.print"),
        ):
            bind_business_account.main()
        args = repository.return_value.bind_business_account.call_args
        self.assertEqual(args.args, ("12345678", "safety01"))
        self.assertTrue(auth._verify_password("test-password", args.kwargs["password_hash"]))

    def test_confirmation_mismatch_does_not_create_an_account(self) -> None:
        with (
            patch("sys.argv", ["bind_business_account", "12345678", "safety01", "--create"]),
            patch.object(bind_business_account, "getpass", side_effect=["test-password", "different-password"]),
            patch.object(bind_business_account, "AuthRepository") as repository,
            self.assertRaisesRegex(SystemExit, "两次输入的密码不一致"),
        ):
            bind_business_account.main()
        repository.assert_not_called()


class AuthTests(unittest.IsolatedAsyncioTestCase):
    """验证账号密码规则、注册验证码和持久会话的接口契约。"""

    async def asyncSetUp(self) -> None:
        self.original_repository = auth._repository
        self.repository = FakeAuthRepository()
        auth._repository = self.repository
        auth._captchas.clear()
        auth._login_failures.clear()

    async def asyncTearDown(self) -> None:
        auth._repository = self.original_repository
        auth._captchas.clear()
        auth._login_failures.clear()

    async def test_register_requires_captcha_and_login_does_not(self) -> None:
        """注册消费验证码，登录只验证账号密码并创建 HttpOnly 会话。"""
        captcha = await auth.get_captcha()
        answer = auth._captchas[captcha.captcha_id].answer
        response = Response()
        created = await auth.register(
            RegisterRequest(account="123456", password="secure-pass", captcha_id=captcha.captcha_id, captcha=answer),
            response,
        )
        self.assertEqual(created.username, "123456")
        self.assertTrue(self.repository.initialized)
        self.assertIn("httponly", response.headers["set-cookie"].lower())

        login_response = Response()
        logged_in = await auth.login(AuthRequest(account="123456", password="secure-pass"), login_response)
        self.assertEqual(logged_in.user_id, created.user_id)
        self.assertIn("myagent_session=", login_response.headers["set-cookie"])

    async def test_invalid_credentials_and_session_are_rejected(self) -> None:
        """未知账号、错误密码和失效会话均返回明确的登录失败信息。"""
        with self.assertRaisesRegex(HTTPException, "账号或密码错误") as unknown:
            await auth.login(AuthRequest(account="123456", password="secure-pass"), Response())
        self.assertEqual(unknown.exception.status_code, 401)

        with self.assertRaisesRegex(HTTPException, "登录已失效") as expired:
            await auth.get_current_user(make_request_with_cookie("invalid"))
        self.assertEqual(expired.exception.status_code, 401)

    async def test_current_user_and_logout_follow_cookie_session(self) -> None:
        """登录态检查和退出必须读取并删除同一个持久化会话。"""
        captcha = await auth.get_captcha()
        created = await auth.register(
            RegisterRequest(
                account="123456",
                password="secure-pass",
                captcha_id=captcha.captcha_id,
                captcha=auth._captchas[captcha.captcha_id].answer,
            ),
            Response(),
        )
        token = self.repository.create_session(created.user_id)
        current = await auth.get_current_user(make_request_with_cookie(token))
        self.assertEqual(current, created)

        response = Response()
        await auth.logout(make_request_with_cookie(token), response)
        self.assertIn("Max-Age=0", response.headers["set-cookie"])
        with self.assertRaises(HTTPException):
            await auth.get_current_user(make_request_with_cookie(token))

    def test_account_and_password_rules_are_enforced(self) -> None:
        """普通账号仅允许 6-20 位数字、密码 8-64 位；登录放行固定 admin，注册仍禁止。"""
        for account, password in (("12345", "secure-pass"), ("123456", "short"), ("123456a", "secure-pass")):
            with self.assertRaises(ValidationError):
                AuthRequest(account=account, password=password)
        fixed_admin = AuthRequest(account="admin", password="admin")
        self.assertEqual((fixed_admin.account, fixed_admin.password), ("admin", "admin"))
        with self.assertRaises(ValidationError):
            RegisterRequest(account="admin", password="admin", captcha_id="c1", captcha="1234")

    async def test_role_is_returned_from_business_directory(self) -> None:
        """登录与 /auth/me 都返回业务角色；业务库未建档时为 None 而不是猜一个角色。"""
        captcha = await auth.get_captcha()
        self.repository.roles["123456"] = "safety_officer"
        self.repository.business_ids["123456"] = 7
        created = await auth.register(
            RegisterRequest(
                account="123456",
                password="secure-pass",
                captcha_id=captcha.captcha_id,
                captcha=auth._captchas[captcha.captcha_id].answer,
            ),
            Response(),
        )
        self.assertIsNone(created.role)
        self.assertIsNone(created.business_user_id)

        unbound = await auth.login(AuthRequest(account="123456", password="secure-pass"), Response())
        self.assertIsNone(unbound.role)
        self.repository.users["123456"]["business_user_id"] = 7

        logged_in = await auth.login(AuthRequest(account="123456", password="secure-pass"), Response())
        self.assertEqual(logged_in.role, "safety_officer")
        self.assertEqual(logged_in.business_user_id, 7)

        token = self.repository.create_session(created.user_id)
        current = await auth.get_current_user(make_request_with_cookie(token))
        self.assertEqual(current.role, "safety_officer")
        self.assertEqual(current.business_user_id, 7)

        # 业务目录里查不到的人（例如只注册了认证账号）必须得到 None，前端据此降级只读。
        other_captcha = await auth.get_captcha()
        await auth.register(
            RegisterRequest(
                account="654321",
                password="secure-pass",
                captcha_id=other_captcha.captcha_id,
                captcha=auth._captchas[other_captcha.captcha_id].answer,
            ),
            Response(),
        )
        unprovisioned = await auth.login(AuthRequest(account="654321", password="secure-pass"), Response())
        self.assertIsNone(unprovisioned.role)
        self.assertIsNone(unprovisioned.business_user_id)

    async def test_role_lookup_failure_degrades_to_read_only(self) -> None:
        """业务库不可用时 find_role 返回 None 并留下告警日志，而不是抛错或猜角色。"""
        repository = auth.AuthRepository()

        def broken_connection():
            raise auth.psycopg.OperationalError("business database is down")

        repository._connect_erp = broken_connection  # type: ignore[method-assign]
        with self.assertLogs("api.auth", level="WARNING"):
            self.assertIsNone(repository.find_business_identity(7))

    async def test_inactive_business_identity_retains_verified_binding_for_authorization(self) -> None:
        created = self.repository.create_user("123456", auth._hash_password("secure-pass"))
        self.repository.users["123456"]["business_user_id"] = 7
        token = self.repository.create_session(created["user_id"])

        current = await auth.get_current_user(make_request_with_cookie(token))

        self.assertIsNone(current.role)
        self.assertEqual(current.business_user_id, 7)


class IdentityGuardTests(unittest.IsolatedAsyncioTestCase):
    """业务端点身份必须以会话为准，不能被请求参数伪造。"""

    async def asyncSetUp(self) -> None:
        self.original_repository = auth._repository
        self.repository = FakeAuthRepository()
        auth._repository = self.repository
        auth._captchas.clear()
        auth._login_failures.clear()

    async def asyncTearDown(self) -> None:
        auth._repository = self.original_repository
        auth._captchas.clear()
        auth._login_failures.clear()

    def make_request(self, cookie: str | None) -> Request | None:
        if cookie is None:
            return Request({"type": "http", "method": "GET", "path": "/", "headers": []})
        return Request({
            "type": "http",
            "method": "GET",
            "path": "/",
            "headers": [(b"cookie", f"{auth.SESSION_COOKIE_NAME}={cookie}".encode("ascii"))],
        })

    async def test_session_identity_overrides_declared_user_id(self) -> None:
        captcha = await auth.get_captcha()
        created = await auth.register(
            RegisterRequest(
                account="123456",
                password="secure-pass",
                captcha_id=captcha.captcha_id,
                captcha=auth._captchas[captcha.captcha_id].answer,
            ),
            Response(),
        )
        token = self.repository.create_session(created.user_id)

        resolved = await auth.resolve_request_user_id(
            self.make_request(token), "attacker-user"
        )
        self.assertEqual(resolved, created.user_id)

    async def test_missing_cookie_is_rejected(self) -> None:
        with self.assertRaises(HTTPException) as ctx:
            await auth.resolve_request_user_id(self.make_request(None), "attacker-user")
        self.assertEqual(ctx.exception.status_code, 401)

    async def test_declared_user_id_cannot_override_session_in_http_context(self) -> None:
        """完整模拟 HTTP 依赖调用：请求里伪造 user_id 也不影响会话身份。"""
        captcha = await auth.get_captcha()
        created = await auth.register(
            RegisterRequest(
                account="654321",
                password="secure-pass",
                captcha_id=captcha.captcha_id,
                captcha=auth._captchas[captcha.captcha_id].answer,
            ),
            Response(),
        )
        token = self.repository.create_session(created.user_id)

        # 直接调用端点逻辑时会拿 Depends 注入的 Request；守卫必须用会话值
        async def endpoint(user_id: str, http_request) -> str:
            return await auth.resolve_request_user_id(http_request, user_id)

        resolved = await endpoint("forged-user", self.make_request(token))
        self.assertEqual(resolved, created.user_id)

    async def test_direct_function_call_keeps_declared_user_id_for_tests(self) -> None:
        # 单测直接调端点函数时没有 HTTP Request，保留声明值以兼容既有测试契约
        self.assertEqual(
            await auth.resolve_request_user_id(None, "u1"),
            "u1",
        )
