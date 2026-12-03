"""商品和规则两套混合检索共用的步骤：多路召回（单路失败降级）、RRF 合并、重排（失败保持原顺序）。"""
import asyncio
import logging
from collections.abc import Awaitable, Callable
from typing import Any, TypeVar

from app.rag.reranker import Reranker, rerank

log = logging.getLogger(__name__)

T = TypeVar("T")
RRF_K = 60


async def gather_lenient(*recalls: Awaitable[list[Any]], labels: tuple[str, ...]) -> list[list[Any]]:
    """并发执行各路召回；某一路抛异常时记日志并当作空结果，只用其余几路。"""
    results = await asyncio.gather(*recalls, return_exceptions=True)
    out: list[list[Any]] = []
    for label, r in zip(labels, results):
        if isinstance(r, Exception):
            log.warning("%s失败，只用其余召回结果: %s", label, r)
            r = []
        out.append(r)
    return out


def rrf_merge(*ranked: list[str], k: int = RRF_K) -> list[str]:
    """Reciprocal Rank Fusion：每路排名 r 贡献 1/(k+r)，按总分降序。"""
    scores: dict[str, float] = {}
    for ids in ranked:
        for rank, gid in enumerate(ids, start=1):
            scores[gid] = scores.get(gid, 0.0) + 1.0 / (k + rank)
    return sorted(scores, key=lambda g: scores[g], reverse=True)


async def rerank_or_keep(reranker: Reranker | None, query: str, items: list[T],
                         text: Callable[[T], str]) -> list[T]:
    """有重排序模型且候选多于 1 条时按相关度重排；重排失败时保持原顺序。"""
    if reranker is None or len(items) <= 1:
        return items
    try:
        order = await rerank(reranker, query, [text(x) for x in items])
    except Exception as e:
        log.warning("重排序失败，使用 RRF 顺序: %s", e)
        return items
    return [items[i] for i in order]
