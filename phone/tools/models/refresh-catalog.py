#!/usr/bin/env python3
"""Rebuild core/src/main/resources/models/catalog.json from models.dev (MIT).

Only the providers Mika ships presets for are kept, keyed by the preset's base URL,
and only the fields Mika fills when a provider's own model list leaves them out:
context window (c), max output tokens (o), image input (v), tool calls (t), reasoning (r).

    python3 tools/models/refresh-catalog.py            # downloads https://models.dev/api.json
    python3 tools/models/refresh-catalog.py api.json   # uses a saved copy
"""
import json
import sys
import urllib.request
from pathlib import Path

# preset base URL (ProviderPresets.kt) -> models.dev provider ids; earlier ids win
PRESETS = {
    "https://api.deepseek.com": ["deepseek"],
    "https://dashscope.aliyuncs.com/compatible-mode/v1": ["alibaba-cn", "alibaba"],
    "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1": ["alibaba-token-plan-cn", "alibaba-cn"],
    "https://api.moonshot.cn/v1": ["moonshotai-cn", "moonshotai"],
    "https://open.bigmodel.cn/api/paas/v4": ["zhipuai"],
    "https://open.bigmodel.cn/api/coding/paas/v4": ["zhipuai-coding-plan", "zhipuai"],
    "https://api.siliconflow.cn/v1": ["siliconflow-cn", "siliconflow"],
    "https://ark.cn-beijing.volces.com/api/v3": ["volcengine"],
    "https://api.minimax.cn/v1": ["minimax-cn", "minimax"],
    "https://api.stepfun.com/v1": ["stepfun"],
    "https://tokenhub.tencentmaas.com/v1": ["tencent-tokenhub"],
    "https://openrouter.ai/api/v1": ["openrouter"],
    "https://opencode.ai/zen/go/v1": ["opencode-go"],
    "https://api.anthropic.com": ["anthropic"],
    "https://generativelanguage.googleapis.com": ["google"],
    "https://api.openai.com/v1": ["openai"],
    "https://api.x.ai/v1": ["xai"],
    "https://api.mistral.ai/v1": ["mistral"],
    "https://api.groq.com/openai/v1": ["groq"],
    "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1": ["cloudflare-workers-ai"],
}

OUT = Path(__file__).resolve().parents[2] / "core/src/main/resources/models/catalog.json"


def facts(m):
    f = {}
    limit = m.get("limit") or {}
    for key, short in (("context", "c"), ("output", "o")):
        n = limit.get(key)
        if isinstance(n, int) and not isinstance(n, bool) and n > 0:
            f[short] = n
    inputs = (m.get("modalities") or {}).get("input")
    if isinstance(inputs, list):
        f["v"] = "image" in inputs
    for key, short in (("tool_call", "t"), ("reasoning", "r")):
        if isinstance(m.get(key), bool):
            f[short] = m[key]
    return f


def build(data):
    """models.dev api.json -> {preset base URL: {model id (lowercase): facts}}; earlier provider ids win."""
    out = {}
    for url, ids in PRESETS.items():
        models = {}
        for pid in reversed(ids):
            for mid, m in (data.get(pid) or {}).get("models", {}).items():
                f = facts(m)
                if f:
                    models[mid.lower()] = f
        if models:
            out[url] = dict(sorted(models.items()))
    return out


def main():
    if len(sys.argv) > 1:
        data = json.loads(Path(sys.argv[1]).read_text())
    else:
        req = urllib.request.Request("https://models.dev/api.json", headers={"User-Agent": "catalog-refresh"})
        data = json.load(urllib.request.urlopen(req, timeout=60))
    out = build(data)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    body = {"source": "https://models.dev (MIT)", "providers": out}
    OUT.write_text(json.dumps(body, ensure_ascii=False, separators=(",", ":"), sort_keys=True) + "\n")
    print(f"{OUT}: {sum(len(v) for v in out.values())} models from {len(out)} providers")


if __name__ == "__main__":
    main()
