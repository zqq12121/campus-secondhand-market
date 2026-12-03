"""运维接口：存活 / 就绪检查、Prometheus 指标。"""
import logging

from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse, Response
from prometheus_client import CONTENT_TYPE_LATEST, generate_latest

from app.state import AppState, get_app_state

log = logging.getLogger("ai-service")
router = APIRouter()


@router.get("/api/v1/ai/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


@router.get("/api/v1/ai/ready")
async def ready(st: AppState = Depends(get_app_state)) -> JSONResponse:
    """就绪检查：Redis 能 ping 通、规则索引已建好，才把流量放进来。/health 只表示进程活着。"""
    checks = {"redis": False, "rules_index": False}
    try:
        checks["redis"] = bool(await st.redis.ping())
        checks["rules_index"] = st.rules_index is not None and await st.rules_index.ready()
    except Exception as e:
        log.warning("就绪检查失败: %s", e)
    ok = all(checks.values())
    return JSONResponse({"code": 0 if ok else 503, "message": "ok" if ok else "未就绪", "data": checks},
                        status_code=200 if ok else 503)


@router.get("/api/v1/ai/metrics")
async def metrics() -> Response:
    # 只给内网的 Prometheus 抓取；前端 Nginx 已屏蔽这个路径
    return Response(generate_latest(), media_type=CONTENT_TYPE_LATEST)
