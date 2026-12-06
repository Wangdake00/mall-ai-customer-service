"""零依赖 CLI 联调入口：未安装 fastapi 时也能看到完整 SSE 事件流。

用法（在 mall-ai-agent/ 目录下）：
    python -m app.cli "银色星芒刺绣网纱底裤有货吗"
    python -m app.cli "订单多久不付款会自动取消"
    python -m app.cli --json "有哪些退货原因可选"
"""

from __future__ import annotations

import json
import sys

from .schemas import SSEEvent
from .workflow import default_deps, new_state, run_turn_sequential


def main(argv: list[str] | None = None) -> int:
    args = list(sys.argv[1:] if argv is None else argv)
    as_json = "--json" in args
    args = [a for a in args if a != "--json"]
    question = " ".join(args).strip() or "银色星芒刺绣网纱底裤有货吗"

    state = new_state("cli", question, member_id=1)
    events = run_turn_sequential(state, default_deps())

    if as_json:
        print(json.dumps({"request_id": state["request_id"], "events": events}, ensure_ascii=False, indent=2))
    else:
        for item in events:
            sys.stdout.write(SSEEvent(item["event"], item["data"]).format())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
