"""FastAPI 入口：/health、/tools（工具契约）、/chat（SSE）。

只依赖 fastapi / uvicorn；未安装时模块仍可 import（compileall 与 eval 不受影响），
create_app() 会给出明确错误提示。
"""

from __future__ import annotations

import asyncio
from typing import Any

try:
    from fastapi import FastAPI, Request
    from fastapi.responses import StreamingResponse

    _FASTAPI = True
except ImportError:  # pragma: no cover - 离线评估环境
    _FASTAPI = False
    FastAPI = None  # type: ignore[assignment]

from .config import settings
from .contracts import tool_schemas
from .schemas import SSEEvent, ChatRequest
from .workflow import default_deps, new_state, run_turn


def create_app():
    if not _FASTAPI:
        raise RuntimeError(
            "fastapi 未安装。请先执行: pip install -r requirements.txt "
            "（eval/run_eval.py 与纯函数层无需此依赖）"
        )

    app = FastAPI(title="mall-ai-agent", version="0.1.0-p0")
    deps = default_deps()

    @app.get("/health")
    def health() -> dict[str, Any]:
        return {
            "status": "ok",
            "version": "0.1.0-p0",
            "llm_mode": settings.llm_mode,
            "portal_mode": settings.portal_mode,
            "guide_enabled": settings.card_enabled,
            "note": "P0 骨架：无 key 时使用 StubLLM，portal 默认使用 fixture",
        }

    @app.get("/tools")
    def tools(include_disabled: bool = False) -> dict[str, Any]:
        """工具契约单一来源，可直接导入 Dify / Function Calling。"""
        return {
            "count": len(tool_schemas(include_disabled)),
            "schemas": tool_schemas(include_disabled),
            "portal_base_url": settings.portal_base_url,
        }

    @app.post("/chat")
    async def chat(request: Request):
        raw = await request.json()
        req = ChatRequest.from_dict(raw)
        state = new_state(
            session_id=req.session_id,
            message=req.message,
            member_id=req.member_id,
            current_product_id=req.current_product_id,
            channel=req.channel,
        )
        # 同步编排放到线程池，避免阻塞事件循环
        events = await asyncio.to_thread(run_turn, state, deps)

        def stream():
            for item in events:
                yield SSEEvent(item["event"], item["data"]).format()

        return StreamingResponse(
            stream(),
            media_type="text/event-stream",
            headers={
                "Cache-Control": "no-cache",
                "Connection": "keep-alive",
                "X-Accel-Buffering": "no",
            },
        )

    return app


app = create_app() if _FASTAPI else None
