"""登录校验依赖：current_user 只认会话，current_profile 额外取用户资料。"""
from typing import Any

from fastapi import Depends, HTTPException, Request

from app.java_client import JavaApiError, JavaAuthError
from app.session import USER_COOKIE, resolve_user_id
from app.state import AppState, get_app_state


async def current_user(request: Request, st: AppState = Depends(get_app_state)) -> tuple[str, str]:
    """登录校验直接读 Redis 里 Java 写的会话，不再调 Java；返回 (会话 ID, 用户 ID)。

    退出登录、改密码、封禁时 Java 会删掉会话，这里读不到就是 401。
    """
    sid = request.cookies.get(USER_COOKIE)
    user_id = await resolve_user_id(st.redis, sid)
    if sid is None or user_id is None:
        raise HTTPException(401, "未登录或登录已失效")
    return sid, user_id


async def current_profile(user: tuple[str, str] = Depends(current_user),
                          st: AppState = Depends(get_app_state)) -> tuple[str, dict[str, Any]]:
    """对话还需要昵称、校区等资料，经 Java /users/me 取（调用时转发用户的会话 Cookie）。"""
    sid, _ = user
    try:
        return sid, await st.java.get_me(sid)
    except JavaAuthError:
        raise HTTPException(401, "登录已失效")
    except JavaApiError as e:
        if e.code == 403:
            raise HTTPException(403, "账号已被限制")
        if e.code == 503:  # Java 熔断中
            raise HTTPException(503, e.message)
        raise
