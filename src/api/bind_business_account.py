"""本地运维命令：核验人员后绑定认证账号与业务人员。"""

from __future__ import annotations

import argparse
from getpass import getpass

import psycopg
from pydantic import ValidationError

from agent.schema import AuthRequest
from api.auth import AuthRepository, _hash_password


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("account", help="已核验归属的数字认证账号")
    parser.add_argument("business_username", help="app_user 中启用的业务人员用户名")
    parser.add_argument("--create", action="store_true", help="创建新的认证账号并绑定")
    args = parser.parse_args()

    password_hash = None
    if args.create:
        password = getpass("新认证账号密码：")
        if getpass("再次输入密码：") != password:
            raise SystemExit("两次输入的密码不一致。")
        try:
            AuthRequest(account=args.account, password=password)
        except ValidationError:
            raise SystemExit("认证账号须为 6–20 位数字，密码须为 8–64 个字符。") from None
        password_hash = _hash_password(password)
    repository = AuthRepository()
    try:
        repository.ensure_initialized()
        bound = repository.bind_business_account(args.account, args.business_username, password_hash=password_hash)
    except psycopg.errors.UniqueViolation:
        raise SystemExit("业务人员已绑定到另一个认证账号。") from None
    if not bound:
        raise SystemExit("账号或业务人员状态不符合本次操作。请核对账号是否存在和绑定情况。")
    print("绑定成功，请重新登录。")


if __name__ == "__main__":
    main()
