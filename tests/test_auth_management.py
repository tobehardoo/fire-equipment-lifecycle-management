"""系统管理账号接口始终复查平台任职，且不回显密码。"""

import unittest
from unittest.mock import patch

from fastapi import FastAPI
from httpx import ASGITransport, AsyncClient

from api import auth


class ManagedRepository:
    def __init__(self):
        self.admin = True
        self.bound: dict[int, str] = {}
        self.password_hash = ""
        self.revoked = False

    def ensure_initialized(self):
        pass

    def find_session_user(self, token):
        return {"user_id": "admin-auth", "username": "12345678", "business_user_id": 1}

    def find_business_identity(self, business_user_id):
        return {"id": 1, "role": "admin", "platform_admin": self.admin}

    def managed_accounts(self):
        return [{"account": account, "business_user_id": user_id} for user_id, account in self.bound.items()]

    def bind_business_account(self, account, business_username, *, password_hash=None,
                              allow_inactive=False, actor_user_id=None):
        if business_username != "new_user" or not allow_inactive or actor_user_id != "admin-auth":
            return False
        self.bound[2] = account
        self.password_hash = password_hash or ""
        return True

    def reset_managed_password(self, business_user_id, password_hash, actor_user_id=None):
        if business_user_id not in self.bound:
            return False
        self.password_hash = password_hash
        self.revoked = True
        return True

    def managed_audit(self, current, size, action, target_account):
        return {"current": current, "size": size, "total": 1, "pages": 1,
                "records": [{"id": 1, "action": action, "target_account": target_account}]}


class AuthManagementTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.repository = ManagedRepository()
        self.enterContext(patch.object(auth, "_repository", self.repository))
        app = FastAPI()
        app.include_router(auth.router)
        self.client = await self.enterAsyncContext(AsyncClient(
            transport=ASGITransport(app=app), base_url="http://test",
            headers={"Cookie": "myagent_session=admin"},
        ))

    async def test_create_reset_and_revoke_platform_grant(self):
        response = await self.client.post("/auth/admin/accounts", json={
            "account": "98765432", "business_username": "new_user", "password": "initial-secret",
        })
        self.assertEqual(response.status_code, 201)
        self.assertNotIn("initial-secret", response.text)
        self.assertTrue(auth._verify_password("initial-secret", self.repository.password_hash))
        accounts = await self.client.get("/auth/admin/accounts")
        self.assertEqual(accounts.json(), [{"account": "98765432", "business_user_id": 2}])

        reset = await self.client.post("/auth/admin/accounts/2/reset-password", json={"password": "new-secret"})
        self.assertEqual(reset.status_code, 200)
        self.assertTrue(self.repository.revoked)
        self.assertNotIn("new-secret", reset.text)

        self.repository.admin = False
        for method, path in (("GET", "/auth/admin/accounts"), ("POST", "/auth/admin/accounts"),
                             ("POST", "/auth/admin/accounts/2/reset-password")):
            response = await self.client.request(method, path)
            self.assertEqual(response.status_code, 403)

    async def test_invalid_payload_never_echoes_secret(self):
        response = await self.client.post("/auth/admin/accounts", content=b'{"password":"secret-leak"',
                                          headers={"Content-Type": "application/json"})
        self.assertEqual(response.status_code, 422)
        self.assertNotIn("secret-leak", response.text)

    async def test_audit_filters_are_paged_and_require_live_admin(self):
        response = await self.client.get("/auth/admin/audit", params={
            "current": 2, "size": 10, "action": " agent_settings ", "target_account": " 1234 ",
        })
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["current"], 2)
        self.assertEqual(response.json()["records"][0]["action"], "agent_settings")
        self.assertEqual(response.json()["records"][0]["target_account"], "1234")
        self.assertEqual(response.headers["Cache-Control"], "no-store")
        self.assertEqual((await self.client.get("/auth/admin/audit", params={"size": 101})).status_code, 422)
        self.repository.admin = False
        self.assertEqual((await self.client.get("/auth/admin/audit")).status_code, 403)
