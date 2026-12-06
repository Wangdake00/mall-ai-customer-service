"""环境变量配置，零第三方依赖。

所有密钥只从环境变量读取，禁止写进配置文件或源码。
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

_ROOT = Path(__file__).resolve().parent.parent


def _str(name: str, default: str = "") -> str:
    return os.environ.get(name, default)


def _int(name: str, default: int) -> int:
    try:
        return int(os.environ.get(name, str(default)))
    except ValueError:
        return default


def _float(name: str, default: float) -> float:
    try:
        return float(os.environ.get(name, str(default)))
    except ValueError:
        return default


def _bool(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None:
        return default
    return raw.strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    # 真实 portal 接口经网关暴露（StripPrefix=1 后由 mall-portal 处理）
    portal_base_url: str = field(
        default_factory=lambda: _str("PORTAL_BASE_URL", "http://127.0.0.1:8201/mall-portal")
    )
    portal_token: str = field(default_factory=lambda: _str("PORTAL_TOKEN"))
    portal_timeout: float = field(default_factory=lambda: _float("PORTAL_TIMEOUT", 3.0))
    # 本机未起 mall-portal 时默认走 fixture，见实施手册 Step 1「已知边界」
    use_fake_portal: bool = field(default_factory=lambda: _bool("USE_FAKE_PORTAL", True))

    llm_api_key: str = field(default_factory=lambda: _str("AI_MODEL_API_KEY"))
    llm_base_url: str = field(
        default_factory=lambda: _str(
            "AI_MODEL_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1"
        )
    )
    llm_model: str = field(default_factory=lambda: _str("AI_MODEL_NAME", "qwen-plus"))

    card_enabled: bool = field(default_factory=lambda: _bool("AI_CARD_ENABLED", True))
    card_max: int = field(default_factory=lambda: _int("AI_CARD_MAX", 3))
    confidence_threshold: float = field(
        default_factory=lambda: _float("AI_CONFIDENCE_THRESHOLD", 0.7)
    )
    min_retrieval_score: float = field(
        default_factory=lambda: _float("AI_MIN_RETRIEVAL_SCORE", 0.35)
    )
    service_port: int = field(default_factory=lambda: _int("AI_SERVICE_PORT", 8090))

    faq_seed_path: Path = field(default_factory=lambda: _ROOT / "data" / "faq_seed.json")
    fixture_path: Path = field(default_factory=lambda: _ROOT / "data" / "fixtures" / "products.json")
    eval_cases_path: Path = field(
        default_factory=lambda: _ROOT / "eval" / "contract_cases.jsonl"
    )
    report_path: Path = field(default_factory=lambda: _ROOT / "eval" / "report.md")

    @property
    def llm_mode(self) -> str:
        return "remote" if self.llm_api_key else "stub"

    @property
    def portal_mode(self) -> str:
        return "fake" if self.use_fake_portal else "live"


settings = Settings()
