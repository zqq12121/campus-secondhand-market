"""FastAPI lifespan：装配依赖和图、启动后台索引同步（选主），退出时按顺序收尾。"""
import asyncio
import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI
from langgraph.checkpoint.redis.aio import AsyncRedisSaver
from langgraph.store.redis.aio import AsyncRedisStore

from app.config import get_settings
from app.deps import build_deps
from app.graph.builder import build_graph
from app.llm import build_fallback_llm, build_llm
from app.observability import flush_langfuse, langfuse_handler
from app.redis_lock import RedisLock, run_as_leader
from app.state import AppState

log = logging.getLogger("ai-service")


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    s = get_settings()
    deps = await build_deps(s)
    redis, java, goods_index, rules_index = deps.redis, deps.java, deps.goods_index, deps.rules_index
    langfuse = langfuse_handler(s)
    if langfuse:
        log.info("已启用 Langfuse 链路追踪：%s", s.langfuse_base_url)
    # 多实例 / 多 worker 时只有拿到锁的实例跑同步，其他实例定期重试抢锁
    ttl = s.ai_leader_lock_ttl_seconds
    tasks = [asyncio.create_task(
        run_as_leader(RedisLock(redis, s.rules_sync_lock_key, ttl), rules_index.run_forever))]
    if s.ai_mysql_user:
        tasks.append(asyncio.create_task(
            run_as_leader(RedisLock(redis, s.goods_sync_lock_key, ttl), goods_index.run_forever)))
    else:
        log.warning("未配置 AI_MYSQL_USER，商品向量索引不会同步，检索只用关键词")
    async with (
        AsyncRedisSaver.from_conn_string(
            s.redis_url, ttl={"default_ttl": s.ai_session_ttl_days * 24 * 60, "refresh_on_read": True}
        ) as checkpointer,
        AsyncRedisStore.from_conn_string(s.redis_url, store_prefix="ai:memory") as store,
    ):
        await checkpointer.asetup()
        await store.setup()
        fallback = build_fallback_llm(s)
        if fallback:
            log.info("已启用备用模型：%s", s.fallback_model)
        graph = build_graph(build_llm(s), s, checkpointer, store, fallback)
        app.state.ai = AppState(s, redis, java, goods_index, graph, store, rules_index,
                                callbacks=[langfuse] if langfuse else [])
        yield
    for t in tasks:
        t.cancel()
    # 等它们释放完锁再关 Redis 连接
    await asyncio.gather(*tasks, return_exceptions=True)
    flush_langfuse(s)
    await deps.aclose()
