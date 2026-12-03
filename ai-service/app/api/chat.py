"""对话接口：/chat 与 /resume（SSE 流式）。同一会话按 thread_id 加锁，锁覆盖整个流。"""
import asyncio
import json
import logging
import time
import uuid
from collections.abc import AsyncIterator
from typing import Any, Literal

from fastapi import APIRouter, Depends, HTTPException
from fastapi import Path as PathParam
from fastapi.responses import StreamingResponse
from langchain_core.messages import HumanMessage, ToolMessage
from langgraph.graph.state import CompiledStateGraph
from langgraph.types import Command
from pydantic import BaseModel, Field

from app.api.auth import current_profile
from app.api.sse import TurnStats, graph_events, sse, sse_response
from app.graph.context import RequestContext
from app.graph.images import human_content
from app.guard import INPUT_REFUSAL, is_injection
from app.metrics import GUARD_TRIGGERS, REQUEST_SECONDS, REQUESTS, TTFT_SECONDS, observe_trace
from app.observability import TraceCollector
from app.ratelimit import check_rate
from app.redis_lock import RedisLock
from app.state import AppState, get_app_state

log = logging.getLogger("ai-service")
router = APIRouter()

CONV_ID_PATTERN = r"^[0-9a-f-]{36}$"
CANCELLED_BY_NEW_MESSAGE = "用户没有确认就发送了新消息，本次操作已取消。"
CONVERSATION_BUSY = "上一条消息还在处理，请稍后"


class ChatRequest(BaseModel):
    conversationId: str | None = Field(default=None, pattern=CONV_ID_PATTERN)
    message: str = Field(min_length=1, max_length=1000)
    # 先调 Java POST /files 上传，再把返回的地址传进来
    images: list[str] = Field(default_factory=list, max_length=3)


class ResumeRequest(BaseModel):
    interruptId: str = Field(min_length=1, max_length=64)
    decision: Literal["confirm", "cancel"]
    edits: dict[str, Any] | None = None


def thread_config(ctx: RequestContext, conv_id: str) -> dict[str, Any]:
    # thread_id 含用户 id：别人拿到会话 id 也续不上、恢复不了
    return {"configurable": {"thread_id": f"{ctx.user['id']}:{conv_id}", "ctx": ctx}, "recursion_limit": 40}


async def lock_conversation(st: AppState, ctx: RequestContext, conv_id: str, endpoint: str) -> RedisLock:
    """按 thread_id 加锁：用户连点两次发送、/chat 和 /resume 同时到达时，两次图执行不会并发读写同一个 checkpoint。"""
    lock = RedisLock(st.redis, f"ai:conv_lock:{ctx.user['id']}:{conv_id}",
                     st.settings.ai_conversation_lock_ttl_seconds)
    if not await lock.acquire():
        REQUESTS.labels(endpoint, "busy").inc()
        raise HTTPException(409, CONVERSATION_BUSY)
    return lock


async def release_lock(lock: RedisLock | None) -> None:
    if lock is None:
        return
    try:
        # 客户端断开时生成器会被取消；shield 保证释放这一步照样执行完
        await asyncio.shield(lock.release())
    except Exception:
        log.warning("释放会话锁失败 key=%s，等待过期", lock.key)


async def stream_chat(st: AppState, ctx: RequestContext, conv_id: str, graph_input: Any,
                      lock: RedisLock | None = None, endpoint: str = "chat") -> AsyncIterator[str]:
    trace = TraceCollector(st.settings.ai_price_input_per_m, st.settings.ai_price_output_per_m,
                           st.settings.ai_price_cached_input_per_m)
    config = {**thread_config(ctx, conv_id), "callbacks": [trace, *st.callbacks],
              # Langfuse 按这两个字段归组用户和会话
              "metadata": {"langfuse_user_id": str(ctx.user["id"]), "langfuse_session_id": conv_id}}
    started = time.monotonic()
    stats = TurnStats()
    result = "aborted"  # 没走到 done / error 就结束，说明客户端中途断开
    try:
        async for event in graph_events(st.graph, graph_input, config, stats):
            yield event
        result = "pending" if stats.pending else "ok"
        yield sse("done", {"conversationId": conv_id, "usage": trace.usage(), "pending": stats.pending})
    except Exception:
        result = "error"
        log.exception("对话失败 user=%s conv=%s", ctx.user["id"], conv_id)
        yield sse("error", {"code": 500, "message": "助手暂时不可用，请稍后再试"})
    finally:
        # 先释放会话锁：后面的统计和日志即使出错，也不会把锁留到 TTL 过期
        await release_lock(lock)
        _record_turn(ctx, conv_id, endpoint, result, started, stats, trace)


def _record_turn(ctx: RequestContext, conv_id: str, endpoint: str, result: str, started: float,
                 stats: TurnStats, trace: TraceCollector) -> None:
    """一轮对话结束后记 Prometheus 指标和一行 chat_trace 日志。"""
    elapsed = time.monotonic() - started
    ttft = stats.first_token_at - started if stats.first_token_at is not None else None
    REQUESTS.labels(endpoint, result).inc()
    REQUEST_SECONDS.labels(endpoint).observe(elapsed)
    if ttft is not None:
        TTFT_SECONDS.labels(endpoint).observe(ttft)
    observe_trace(trace)
    # 每个请求一行 JSON：各次模型调用和工具调用的耗时、用量、成本，不记录对话内容
    log.info("chat_trace %s", json.dumps({
        "user": ctx.user["id"], "conv": conv_id, "ms": int(elapsed * 1000),
        "ttft_ms": int(ttft * 1000) if ttft is not None else None, "pending": stats.pending,
        "revised": stats.revised, "memory_skipped": stats.memory_skipped, **trace.summary(),
    }, ensure_ascii=False))


async def cancel_pending(graph: CompiledStateGraph, config: dict[str, Any]) -> None:
    """会话里还有没确认的写操作时，用户直接发了新消息：给这些工具调用补上「已取消」结果，再开始新一轮。"""
    state = await graph.aget_state(config)
    if not state.interrupts:
        return
    last = state.values["messages"][-1]
    cancelled = json.dumps({"status": "cancelled", "reason": CANCELLED_BY_NEW_MESSAGE}, ensure_ascii=False)
    await graph.aupdate_state(config, {"messages": [
        ToolMessage(cancelled, tool_call_id=tc["id"], name=tc["name"]) for tc in last.tool_calls
    ]}, as_node="tools")


async def guarded_context(st: AppState, token: str, me: dict[str, Any], endpoint: str) -> RequestContext:
    retry_after = await check_rate(st.redis, me["id"], st.settings.ai_rate_per_minute, st.settings.ai_rate_per_day)
    if retry_after is not None:
        REQUESTS.labels(endpoint, "rate_limited").inc()
        raise HTTPException(429, "提问太频繁，请稍后再试", headers={"Retry-After": str(retry_after)})
    categories, campuses = await st.meta()
    return RequestContext(token=token, user=me, java=st.java, goods_index=st.goods_index,
                          categories=categories, campuses=campuses, rules_index=st.rules_index)


async def refusal(st: AppState, ctx: RequestContext, conv_id: str,
                  lock: RedisLock | None = None) -> AsyncIterator[str]:
    try:
        state = await st.graph.aget_state(thread_config(ctx, conv_id))
        yield sse("token", INPUT_REFUSAL)
        yield sse("done", {"conversationId": conv_id, "usage": {"input_tokens": 0, "output_tokens": 0},
                           "pending": bool(state.interrupts)})
    finally:
        await release_lock(lock)


@router.post("/api/v1/ai/chat")
async def chat(body: ChatRequest, user: tuple[str, dict[str, Any]] = Depends(current_profile),
               st: AppState = Depends(get_app_state)) -> StreamingResponse:
    token, me = user
    prefix = st.settings.upload_public_base_url.rstrip("/") + "/"
    if any(not u.startswith(prefix) for u in body.images):
        raise HTTPException(400, "图片必须先上传到平台")
    ctx = await guarded_context(st, token, me, "chat")
    conv_id = body.conversationId or str(uuid.uuid4())
    # 拒答和取消待确认卡片都会读写会话状态，也要在锁内；锁由流结束时释放
    lock = await lock_conversation(st, ctx, conv_id, "chat")
    try:
        if is_injection(body.message):
            # 不进模型、不写入会话历史，也不取消待确认的卡片
            log.warning("输入防护拦截 user=%s conv=%s", me["id"], conv_id)
            GUARD_TRIGGERS.labels("input_blocked").inc()
            REQUESTS.labels("chat", "refused").inc()
            return sse_response(refusal(st, ctx, conv_id, lock))
        await cancel_pending(st.graph, thread_config(ctx, conv_id))
        message = HumanMessage(human_content(body.message, body.images))
        return sse_response(stream_chat(st, ctx, conv_id, {"messages": [message]}, lock))
    except BaseException:
        await release_lock(lock)
        raise


@router.post("/api/v1/ai/chat/{conversation_id}/resume")
async def resume(body: ResumeRequest, conversation_id: str = PathParam(pattern=CONV_ID_PATTERN),
                 user: tuple[str, dict[str, Any]] = Depends(current_profile),
                 st: AppState = Depends(get_app_state)) -> StreamingResponse:
    """确认卡片的回调：用户确认 / 修改后确认 / 取消一个写操作。"""
    token, me = user
    ctx = await guarded_context(st, token, me, "resume")
    lock = await lock_conversation(st, ctx, conversation_id, "resume")
    try:
        state = await st.graph.aget_state(thread_config(ctx, conversation_id))
        if body.interruptId not in {i.id for i in state.interrupts}:
            raise HTTPException(409, "没有待确认的操作，可能已处理或已取消")
        command = Command(resume={body.interruptId: {"decision": body.decision, "edits": body.edits}})
        return sse_response(stream_chat(st, ctx, conversation_id, command, lock, "resume"))
    except BaseException:
        await release_lock(lock)
        raise
