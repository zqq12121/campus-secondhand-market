"""进程级状态：lifespan 中创建，挂在 app.state.ai 上，路由经 get_app_state 取用。"""
import asyncio
import time
from typing import Any

from fastapi import Request
from langchain_core.callbacks import BaseCallbackHandler
from langgraph.graph.state import CompiledStateGraph
from langgraph.store.base import BaseStore
from redis.asyncio import Redis

from app.config import Settings
from app.java_client import JavaClient
from app.rag.goods_index import GoodsIndex
from app.rag.rules_index import RulesIndex

META_TTL_SECONDS = 600


class AppState:
    """进程级依赖，lifespan 中创建。分类 / 校区列表缓存 10 分钟。"""

    def __init__(self, settings: Settings, redis: Redis, java: JavaClient, goods_index: GoodsIndex,
                 graph: CompiledStateGraph, store: BaseStore, rules_index: RulesIndex | None = None,
                 callbacks: list[BaseCallbackHandler] | None = None) -> None:
        self.settings = settings
        self.redis = redis
        self.java = java
        self.goods_index = goods_index
        self.graph = graph
        self.store = store
        self.rules_index = rules_index
        # 所有请求共用的额外回调（Langfuse）；每个请求自己的 TraceCollector 在 stream_chat 里创建
        self.callbacks = callbacks or []
        self._meta: tuple[float, list[dict[str, Any]], list[dict[str, Any]]] | None = None

    async def meta(self) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
        if self._meta is None or time.time() - self._meta[0] > META_TTL_SECONDS:
            categories, campuses = await asyncio.gather(self.java.categories(), self.java.campuses())
            self._meta = (time.time(), categories, campuses)
        return self._meta[1], self._meta[2]


def get_app_state(request: Request) -> AppState:
    return request.app.state.ai
