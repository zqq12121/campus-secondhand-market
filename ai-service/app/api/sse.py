"""把 LangGraph 的流式输出翻译成前端的 SSE 事件：token / revise / tool / goods / listing / confirm。"""
import json
import time
from collections.abc import AsyncIterator
from dataclasses import dataclass
from typing import Any

from fastapi.responses import StreamingResponse
from langchain_core.messages import AIMessage, AIMessageChunk, ToolMessage
from langgraph.graph.state import CompiledStateGraph


def sse(event: str, data: Any) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


def sse_response(gen: AsyncIterator[str]) -> StreamingResponse:
    return StreamingResponse(gen, media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})


@dataclass
class TurnStats:
    """一轮对话里要写进指标和 chat_trace 的状态，由 graph_events 边流边更新。"""

    first_token_at: float | None = None  # 首个 token 的 monotonic 时刻，算 TTFT
    pending: bool = False  # 停在确认卡片等用户确认
    revised: bool = False  # 输出防护改写过回复
    memory_skipped: bool | None = None  # 没走到 save_memory（等待确认、出错）时为 None


async def graph_events(graph: CompiledStateGraph, graph_input: Any, config: dict[str, Any],
                       stats: TurnStats) -> AsyncIterator[str]:
    last_msg_id: str | None = None
    # 本轮 agent 每条发言的全文，输出防护改写某条时据此拼出整轮的新文本
    texts: dict[str, str] = {}
    async for mode, chunk in graph.astream(graph_input, config, stream_mode=["messages", "updates"]):
        if mode == "messages":
            msg, meta = chunk
            if meta.get("langgraph_node") == "agent" and isinstance(msg, AIMessageChunk) and msg.text:
                # 同一轮里 agent 调工具前后的多段发言，之间空一行
                if last_msg_id is not None and msg.id != last_msg_id:
                    yield sse("token", "\n\n")
                last_msg_id = msg.id
                texts[msg.id] = texts.get(msg.id, "") + msg.text
                if stats.first_token_at is None:
                    stats.first_token_at = time.monotonic()
                yield sse("token", msg.text)
            continue
        for node, update in chunk.items():
            if node == "save_memory":
                stats.memory_skipped = (update or {}).get("memory_skipped")
            if node == "__interrupt__":  # 写工具停下等用户确认
                stats.pending = True
                for it in update:
                    yield sse("confirm", {"interruptId": it.id, **it.value})
                continue
            for m in (update or {}).get("messages", []):
                if node == "output_guard" and isinstance(m, AIMessage):
                    # 回复已经流式发出去了，整轮文本替换成处理后的版本
                    stats.revised = True
                    # 正常情况下与流式片段同 id；对不上时它就是本轮最后一条发言
                    texts[m.id if m.id in texts or not texts else list(texts)[-1]] = m.text
                    yield sse("revise", "\n\n".join(texts.values()))
                elif isinstance(m, AIMessage):
                    for tc in m.tool_calls:
                        yield sse("tool", {"name": tc["name"], "status": "start"})
                elif isinstance(m, ToolMessage):
                    yield sse("tool", {"name": m.name, "status": "end"})
                    if card := goods_card(m):
                        yield sse("goods", [card])
                    if draft := listing_draft(m):
                        yield sse("listing", draft)


def _tool_json(m: ToolMessage, name: str) -> dict[str, Any] | None:
    if m.name != name:
        return None
    try:
        return json.loads(m.text)
    except ValueError:
        return None


def goods_card(m: ToolMessage) -> dict[str, Any] | None:
    """核实过且可购买的商品推送成卡片。"""
    d = _tool_json(m, "get_goods_detail")
    if not d or not d.get("available"):
        return None
    return {k: d.get(k) for k in ("id", "title", "price", "conditionLevel", "campusName", "coverUrl")}


def listing_draft(m: ToolMessage) -> dict[str, Any] | None:
    """用户确认后的发布草稿，前端拿去预填发布页。"""
    d = _tool_json(m, "suggest_listing")
    return d["draft"] if d and d.get("status") == "confirmed" else None
