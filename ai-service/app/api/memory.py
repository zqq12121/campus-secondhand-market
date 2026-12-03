"""「我的偏好」：查看、删除长期记忆。"""
from typing import Any

from fastapi import APIRouter, Depends, HTTPException

from app.api.auth import current_user
from app.graph.memory import SLOTS, namespace
from app.state import AppState, get_app_state

router = APIRouter()


@router.get("/api/v1/ai/memory")
async def list_memory(user: tuple[str, str] = Depends(current_user),
                      st: AppState = Depends(get_app_state)) -> dict[str, Any]:
    """「我的偏好」：查看长期记忆。"""
    items = await st.store.asearch(namespace(user[1]), limit=len(SLOTS))
    data = [{"key": i.key, "label": SLOTS[i.key], "value": i.value["value"],
             "updatedAt": i.updated_at.astimezone().strftime("%Y-%m-%d %H:%M:%S")}
            for i in items if i.key in SLOTS]
    return {"code": 0, "message": "ok", "data": data}


@router.delete("/api/v1/ai/memory/{key}")
async def delete_memory(key: str, user: tuple[str, str] = Depends(current_user),
                        st: AppState = Depends(get_app_state)) -> dict[str, Any]:
    if key not in SLOTS:
        raise HTTPException(404, "偏好不存在")
    await st.store.adelete(namespace(user[1]), key)
    return {"code": 0, "message": "ok", "data": None}


@router.delete("/api/v1/ai/memory")
async def clear_memory(user: tuple[str, str] = Depends(current_user),
                       st: AppState = Depends(get_app_state)) -> dict[str, Any]:
    for key in SLOTS:
        await st.store.adelete(namespace(user[1]), key)
    return {"code": 0, "message": "ok", "data": None}
