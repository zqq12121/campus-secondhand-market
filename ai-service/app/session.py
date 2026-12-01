"""读 Java 写在 Redis 里的登录会话（与 Java 共用同一个 Redis 实例）。

键格式与 backend/.../security/SessionStore.java 一致，两边改动要同步：
  session:user:{sid} → 用户 ID（字符串），过期即失效；退出登录、改密码、封禁时 Java 直接删除。
浏览器经 Nginx 同源访问 /api/v1/ai，会自动带上 Java 写的 HttpOnly Cookie CT_SESSION。
"""
from redis.asyncio import Redis

USER_COOKIE = "CT_SESSION"


async def resolve_user_id(redis: Redis, sid: str | None) -> str | None:
    """会话有效返回用户 ID，否则返回 None。"""
    if not sid:
        return None
    value = await redis.get(f"session:user:{sid}")
    if value is None:
        return None
    return value.decode() if isinstance(value, bytes) else str(value)
