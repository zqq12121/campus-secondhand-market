"""模型构建：主模型（DeepSeek）、可选的备用模型，以及下游故障时切到备用模型的组合。"""
import openai
from langchain_core.runnables import Runnable
from langchain_deepseek import ChatDeepSeek
from langchain_openai import ChatOpenAI

from app.config import Settings
from app.observability import FALLBACK_TAG

# 只有下游故障才切备用模型：超时 / 连接失败、429、5xx。参数错误、鉴权失败换个模型也没用，直接报错
FALLBACK_ERRORS = (openai.APIConnectionError, openai.RateLimitError, openai.InternalServerError)


def build_llm(s: Settings) -> ChatDeepSeek:
    # 有备用模型时主模型不重试：失败一次就切备用，避免重试叠加超时让用户等好几分钟
    return ChatDeepSeek(model=s.deepseek_model, api_key=s.deepseek_api_key, api_base=s.deepseek_base_url,
                        extra_body={"thinking": {"type": s.deepseek_thinking}}, stream_usage=True,
                        max_retries=0 if s.fallback_enabled else 2, timeout=60)


def build_fallback_llm(s: Settings) -> ChatOpenAI | None:
    if not s.fallback_enabled:
        return None
    return ChatOpenAI(model=s.fallback_model, api_key=s.fallback_api_key, base_url=s.fallback_base_url or None,
                      stream_usage=True, max_retries=2, timeout=60)


def with_fallback(primary: Runnable, fallback: Runnable | None) -> Runnable:
    if fallback is None:
        return primary
    return primary.with_fallbacks([fallback.with_config(tags=[FALLBACK_TAG])], exceptions_to_handle=FALLBACK_ERRORS)
