"""ai-service 入口：创建 FastAPI 应用、挂路由。接口实现见 app/api/，启动装配见 app/lifespan.py。"""
import logging

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse

from app.api import chat, memory, ops
from app.lifespan import lifespan

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")

app = FastAPI(title="campus-trade-ai", lifespan=lifespan)
app.include_router(chat.router)
app.include_router(memory.router)
app.include_router(ops.router)


@app.exception_handler(HTTPException)
async def http_error(_: Request, exc: HTTPException) -> JSONResponse:
    # 与 Java 统一响应格式保持一致
    return JSONResponse({"code": exc.status_code, "message": exc.detail, "data": None},
                        status_code=exc.status_code, headers=exc.headers)
