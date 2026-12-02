"""AgentLoader 的初始化回滚、资源释放及用户级并发回归测试。"""

from __future__ import annotations

import asyncio
import unittest
from dataclasses import replace
from functools import partial
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

from psycopg import AsyncConnection, OperationalError
from psycopg.pq import TransactionStatus
from psycopg_pool import AsyncConnectionPool

from agent.connection_settings import environment_settings
from api.agent_loader import AgentLoader


class AgentLoaderLifecycleTests(unittest.IsolatedAsyncioTestCase):
    """不连接外部资源，验证生命周期内的所有权和清理边界。"""

    def setUp(self) -> None:
        self.enterContext(patch(
            "api.agent_loader.read_agent_settings",
            return_value=replace(environment_settings(), deepseek_key="offline-test"),
        ))

    async def test_concurrent_initialization_builds_once(self) -> None:
        loader = AgentLoader()
        persistence = AsyncMock(return_value=(object(), object()))
        with (
            patch.dict("sys.modules", {"agent.main_agent": SimpleNamespace(create_main_agent=AsyncMock())}),
            patch("api.agent_loader.create_async_persistence", persistence),
            patch("api.agent_loader.SandboxManager") as manager,
            patch("api.agent_loader.ThreadHistoryReader") as reader,
        ):
            manager.return_value.initialize = AsyncMock()
            await asyncio.gather(loader.initialize(), loader.initialize())
        persistence.assert_awaited_once()
        manager.assert_called_once()
        manager.return_value.initialize.assert_awaited_once()
        reader.assert_called_once()
        self.assertTrue(loader._initialized)

    async def test_failed_reader_initialization_closes_acquired_resources(self) -> None:
        loader = AgentLoader()
        store, checkpointer = object(), object()
        manager = SimpleNamespace(initialize=AsyncMock(), close=AsyncMock())
        with (
            patch.dict("sys.modules", {"agent.main_agent": SimpleNamespace(create_main_agent=AsyncMock())}),
            patch("api.agent_loader.create_async_persistence", new=AsyncMock(return_value=(store, checkpointer))),
            patch("api.agent_loader.SandboxManager", return_value=manager),
            patch("api.agent_loader.ThreadHistoryReader", side_effect=ValueError("invalid graph")),
            patch("api.agent_loader.close_async_persistence", new=AsyncMock()) as close,
        ):
            with self.assertRaises(ValueError):
                await loader.initialize()
        manager.close.assert_awaited_once()
        close.assert_awaited_once_with(store, checkpointer)
        self.assertFalse(loader._initialized)
        self.assertIsNone(loader._store)

    async def test_shutdown_closes_database_even_when_manager_close_fails(self) -> None:
        loader = AgentLoader()
        loader._initialized = True
        store, checkpointer = object(), object()
        loader._store, loader._checkpointer = store, checkpointer
        loader._sandbox_manager = SimpleNamespace(close=AsyncMock(side_effect=OSError("close failed")))
        with patch("api.agent_loader.close_async_persistence", new=AsyncMock()) as close:
            with self.assertRaises(OSError):
                await loader.shutdown()
        close.assert_awaited_once_with(store, checkpointer)
        self.assertFalse(loader._initialized)

    async def test_slow_user_does_not_block_another_user(self) -> None:
        loader = AgentLoader()
        loader._initialized = True
        loader._store, loader._checkpointer = object(), object()
        loader._agent_factory = AsyncMock(side_effect=lambda *args, **kwargs: object())
        entered, release = asyncio.Event(), asyncio.Event()

        async def backend(user_id):
            if user_id == "slow":
                entered.set()
                await release.wait()
            return object()

        loader._sandbox_manager = SimpleNamespace(get_backend=backend)
        slow = asyncio.create_task(loader.get_agent_for_user("slow", "slow", "t1"))
        try:
            await asyncio.wait_for(entered.wait(), 2)
            other = await asyncio.wait_for(loader.get_agent_for_user("other", "other", "t2"), 2)
            self.assertIsNotNone(other)
        finally:
            release.set()
            await slow
        self.assertEqual(loader._agent_factory.await_count, 2)

    async def test_concurrent_same_user_builds_one_agent(self) -> None:
        loader = AgentLoader()
        loader._initialized = True
        loader._store, loader._checkpointer = object(), object()
        loader._agent_factory = AsyncMock(return_value=object())
        loader._sandbox_manager = SimpleNamespace(get_backend=AsyncMock(return_value=object()))
        agents = await asyncio.gather(
            loader.get_agent_for_user("u1", "user", "t1"),
            loader.get_agent_for_user("u1", "user", "t2"),
        )
        self.assertIs(agents[0], agents[1])
        loader._agent_factory.assert_awaited_once()
        self.assertEqual(loader._user_groups["u1"].thread_ids, {"t1", "t2"})


class PersistenceLifecycleTests(unittest.IsolatedAsyncioTestCase):
    """数据库资源的部分初始化失败和关闭异常回归。"""

    async def test_layer_replaces_broken_store_and_checkpoint_connections(self) -> None:
        from agent.config import close_async_persistence, create_async_persistence

        def connection() -> MagicMock:
            conn = MagicMock(spec=AsyncConnection)
            conn.autocommit = True
            conn.pgconn = SimpleNamespace(transaction_status=TransactionStatus.IDLE)
            conn.__aenter__.return_value = conn
            return conn

        store_connection, checkpoint_connection = connection(), connection()
        new_store_connection, new_checkpoint_connection = connection(), connection()

        async def disconnect(conn: MagicMock, _query: str) -> None:
            conn.pgconn.transaction_status = TransactionStatus.UNKNOWN
            raise OperationalError("connection lost")

        store_connection.execute.side_effect = partial(disconnect, store_connection)
        checkpoint_connection.execute.side_effect = partial(disconnect, checkpoint_connection)
        with (
            patch("psycopg.AsyncConnection.connect", new=AsyncMock(side_effect=[
                store_connection, checkpoint_connection, new_store_connection, new_checkpoint_connection,
            ])),
            patch("langgraph.store.postgres.aio.AsyncPostgresStore.setup", new_callable=AsyncMock),
            patch("langgraph.checkpoint.postgres.aio.AsyncPostgresSaver.setup", new_callable=AsyncMock),
        ):
            store, checkpointer = await create_async_persistence()
            try:
                self.assertIsInstance(store.conn, AsyncConnectionPool)
                self.assertIsInstance(checkpointer.conn, AsyncConnectionPool)
                async with store.conn.connection() as current:
                    self.assertIs(current, new_store_connection)
                async with checkpointer.conn.connection() as current:
                    self.assertIs(current, new_checkpoint_connection)
            finally:
                await close_async_persistence(store, checkpointer)

    async def test_second_pool_open_failure_closes_both(self) -> None:
        """
        第二个池打开失败时不能遗留已打开的池。
        """
        first = SimpleNamespace(open=AsyncMock(), close=AsyncMock())
        second = SimpleNamespace(open=AsyncMock(side_effect=OSError("offline")), close=AsyncMock())
        with patch("psycopg_pool.AsyncConnectionPool", side_effect=[first, second]):
            with self.assertRaises(OSError):
                from agent.config import create_async_persistence

                await create_async_persistence()
        first.close.assert_awaited_once()
        second.close.assert_awaited_once()

    async def test_setup_cancellation_closes_both_pools(self) -> None:
        """
        取消初始化时，所有已打开的池仍必须被回收。
        """
        first = SimpleNamespace(open=AsyncMock(), close=AsyncMock())
        second = SimpleNamespace(open=AsyncMock(), close=AsyncMock())
        with (
            patch("psycopg_pool.AsyncConnectionPool", side_effect=[first, second]),
            patch("langgraph.store.postgres.aio.AsyncPostgresStore") as store,
            patch("langgraph.checkpoint.postgres.aio.AsyncPostgresSaver") as saver,
        ):
            store.return_value.setup = AsyncMock()
            saver.return_value.setup = AsyncMock(side_effect=asyncio.CancelledError())
            with self.assertRaises(asyncio.CancelledError):
                from agent.config import create_async_persistence

                await create_async_persistence()
        first.close.assert_awaited_once()
        second.close.assert_awaited_once()

    async def test_close_failure_does_not_skip_other_pool(self) -> None:
        """
        一个池关闭报错不影响另一个池的回收。
        """
        first = SimpleNamespace(conn=SimpleNamespace(close=AsyncMock()))
        second = SimpleNamespace(conn=SimpleNamespace(close=AsyncMock(side_effect=OSError("closed"))))
        with self.assertRaises(OSError):
            from agent.config import close_async_persistence

            await close_async_persistence(first, second)
        first.conn.close.assert_awaited_once()
