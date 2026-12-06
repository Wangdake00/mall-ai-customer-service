"""P0 FAQ 检索：零依赖中文 BM25。

本机 docker-compose-local.yml 未包含 Elasticsearch，因此 P0 不接 ES；
P1 只需替换 search() 实现为 BM25 + script_score 混合检索，上层 workflow 不变。
中文按「单字 + bigram」切分，避免引入分词器依赖。
"""

from __future__ import annotations

import json
import math
import re
from collections import Counter
from pathlib import Path
from typing import Any

from .config import settings

_CJK = re.compile(r"[\u4e00-\u9fff]")


def tokenize(text: str) -> list[str]:
    s = re.sub(r"\s+", "", (text or "").lower())
    chars = list(s)
    tokens: list[str] = []
    for i, ch in enumerate(chars):
        usable = ch.isalnum() or bool(_CJK.match(ch))
        if usable:
            tokens.append(ch)
        if i + 1 < len(chars):
            nxt = chars[i + 1]
            if usable and (nxt.isalnum() or bool(_CJK.match(nxt))):
                tokens.append(ch + nxt)
    return tokens


def load_seed(path: Path | str | None = None) -> list[dict[str, Any]]:
    p = Path(path or settings.faq_seed_path)
    docs = json.loads(p.read_text(encoding="utf-8"))
    return [d for d in docs if isinstance(d, dict) and d.get("content")]


class BM25Retriever:
    def __init__(self, docs: list[dict[str, Any]], k1: float = 1.5, b: float = 0.75):
        self.docs = docs
        self.k1 = k1
        self.b = b
        self.doc_tokens = [tokenize(f"{d.get('title', '')} {d.get('content', '')}") for d in docs]
        self.doc_len = [len(t) for t in self.doc_tokens]
        self.avgdl = (sum(self.doc_len) / len(self.doc_len)) if self.doc_len else 1.0
        self.tf = [Counter(t) for t in self.doc_tokens]
        self.df: Counter[str] = Counter()
        for t in self.doc_tokens:
            self.df.update(set(t))
        self.n = len(docs)

    def _idf(self, term: str) -> float:
        df = self.df.get(term, 0)
        return math.log(1.0 + (self.n - df + 0.5) / (df + 0.5))

    def search(self, query: str, top_k: int = 5, min_score: float | None = None) -> list[dict[str, Any]]:
        threshold = settings.min_retrieval_score if min_score is None else min_score
        q_terms = tokenize(query)
        if not q_terms or not self.n:
            return []
        # 中文单字信息量太低，任意中文查询都可能与 FAQ 共享单字造成误召回。
        # 硬门槛：必须命中至少一个长度 >= 2 的 bigram/词，否则判定为无关并拒答。
        meaningful = {t for t in q_terms if len(t) >= 2}
        results: list[dict[str, Any]] = []
        for i, doc in enumerate(self.docs):
            if meaningful and not any(self.tf[i].get(t, 0) for t in meaningful):
                continue
            dl = self.doc_len[i] or 1
            score = 0.0
            for term in set(q_terms):
                f = self.tf[i].get(term, 0)
                if not f:
                    continue
                denom = f + self.k1 * (1 - self.b + self.b * dl / self.avgdl)
                score += self._idf(term) * (f * (self.k1 + 1)) / denom
            # 压缩到 (0,1)，使 min_score 阈值可解释；原始 BM25 无上界
            normalized = score / (score + 3.0) if score > 0 else 0.0
            if normalized >= threshold:
                results.append({**doc, "score": round(normalized, 4), "raw_score": round(score, 4)})
        results.sort(key=lambda x: x["score"], reverse=True)
        return results[:top_k]

    @staticmethod
    def format_context(results: list[dict[str, Any]]) -> str:
        """带 doc_id 的引用上下文，生成侧必须据此标注来源（设计 5.4 节）。"""
        return "\n".join(
            f"[{r['doc_id']}] {r.get('title', '')}：{r['content']}（来源：{r.get('source', '')}）"
            for r in results
        )


def default_retriever() -> BM25Retriever:
    return BM25Retriever(load_seed())
