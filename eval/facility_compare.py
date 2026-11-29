"""同一份冻结设施数据上的人工查阅与 Agent 辅助查询对照。"""

from __future__ import annotations

import argparse
import asyncio
from collections.abc import Mapping
from dataclasses import asdict, dataclass
import json
import os
from pathlib import Path
from statistics import median
from time import perf_counter
from typing import Any

from dotenv import load_dotenv
from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage
from langchain_openai import ChatOpenAI
from pydantic import SecretStr


@dataclass(frozen=True)
class Answer:
    facts: tuple[str, ...]
    evidence: tuple[str, ...]
    insufficient: bool

    @classmethod
    def read(cls, value: Mapping[str, Any]) -> Answer:
        facts, evidence, insufficient = value.get("facts"), value.get("evidence"), value.get("insufficient")
        if (not isinstance(facts, list) or not all(isinstance(fact, str) for fact in facts)
                or not isinstance(evidence, list) or not all(isinstance(ref, str) for ref in evidence)
                or not isinstance(insufficient, bool)):
            raise ValueError("答案须包含 facts、evidence 字符串列表及布尔值 insufficient")
        return cls(tuple(facts), tuple(evidence), insufficient)


@dataclass(frozen=True)
class Measurement:
    answer: Answer
    elapsed_ms: int


def compare(expected: dict[str, Answer], measurements: dict[str, Measurement]) -> dict[str, Any]:
    results = []
    missing = []
    for case_id, truth in expected.items():
        if (entry := measurements.get(case_id)) is None:
            missing.append(case_id)
            continue
        answer = entry.answer
        expected_facts, observed_facts = set(truth.facts), set(answer.facts)
        actual_refs, expected_refs = set(answer.evidence), set(truth.evidence)
        results.append({
            "id": case_id, "exact": expected_facts == observed_facts and truth.insufficient == answer.insufficient,
            "omittedFacts": sorted(expected_facts - observed_facts), "extraFacts": sorted(observed_facts - expected_facts),
            "correctReferences": len(actual_refs & expected_refs), "returnedReferences": len(actual_refs),
            "requiredReferences": len(expected_refs), "elapsedMilliseconds": entry.elapsed_ms,
        })
    citations = sum(row["returnedReferences"] for row in results)
    required = sum(row["requiredReferences"] for row in results)
    correct = sum(row["correctReferences"] for row in results)
    return {
        "measured": len(results), "missing": missing, "exactAnswers": sum(row["exact"] for row in results),
        "omittedFacts": sum(len(row["omittedFacts"]) for row in results),
        "extraFacts": sum(len(row["extraFacts"]) for row in results),
        "referencePrecision": correct / citations if citations else None,
        "referenceRecall": correct / required if required else None,
        "medianMilliseconds": median(row["elapsedMilliseconds"] for row in results) if results else None,
        "cases": results,
    }


TOOLS = [
    {"type": "function", "function": {"name": "facility_outage_board", "description": "查询保护区域现场状态与还未解除的影响。",
                                     "parameters": {"type": "object", "properties": {}, "additionalProperties": False}}},
    {"type": "function", "function": {"name": "facility_outage_detail", "description": "按事项 ID 查询封存时点的处置、审批与证据。",
                                     "parameters": {"type": "object", "properties": {"case_id": {"type": "integer"}},
                                                    "required": ["case_id"], "additionalProperties": False}}},
]

SYSTEM = """你是消防设施运营的只读查询助手。先调用工具核对记录，再仅输出 JSON 对象，不输出 Markdown。
答案格式为 {"facts": ["AREA:数字ID:状态", "CASE:数字ID:状态"], "evidence": ["impact:数字ID", "event:数字ID"], "insufficient": false}。
按问题指定的事项和区域逐项回答。区域状态使用 AFFECTED 或 NO_ACTIVE_IMPACT。仅问现场状态时省略审批事实。
审批状态取真实字段。问题同时询问审批和实际停用时，两种事实分别列出。actualStartedAt 为 null 对应 CASE:数字ID:NOT_STARTED。
仅引用问题指定类型且直接支持结论的记录。影响记录使用 impactId 或详情 impacts 中的 id。引用尚未解除的影响时排除 RESTORED。
如果没有指定区域的证据，则输出 {"facts": [], "evidence": [], "insufficient": true}。"""


def evidence_result(name: str, arguments: dict[str, Any], sources: dict[str, Any]) -> dict[str, Any]:
    if name == "facility_outage_board":
        return {"areas": sources["areas"]}
    if name == "facility_outage_detail":
        detail = sources.get("case")
        if detail and detail["summary"]["id"] == arguments.get("case_id"):
            return detail
        return {"message": "冻结用例中没有该事项的证据"}
    raise ValueError(f"未知的设施查询工具 {name}")


async def observe(model: ChatOpenAI, case: dict[str, Any]) -> Measurement:
    messages: list[SystemMessage | HumanMessage | AIMessage | ToolMessage] = [
        SystemMessage(content=SYSTEM), HumanMessage(content=case["prompt"]),
    ]
    agent = model.bind_tools(TOOLS)
    began = perf_counter()
    used_tools = False
    for _ in range(5):
        answer = await agent.ainvoke(messages)
        if not isinstance(answer, AIMessage):
            raise ValueError("模型缺少助手消息")
        if not answer.tool_calls:
            if not used_tools or not isinstance(answer.content, str):
                raise ValueError("模型未给出经过工具核验的答案")
            content = answer.content.strip()
            if content.startswith("```") and content.endswith("```"):
                content = content.split("\n", 1)[1][:-3].strip()
            return Measurement(Answer.read(json.loads(content)), round((perf_counter() - began) * 1000))
        messages.append(answer)
        for call in answer.tool_calls:
            result = evidence_result(call["name"], call["args"], case["sources"])
            messages.append(ToolMessage(content=json.dumps(result, ensure_ascii=False), tool_call_id=call["id"] or ""))
        used_tools = True
    raise ValueError("模型超过评测轮次")


def load_measurements(path: Path | None) -> dict[str, Measurement]:
    if path is None:
        return {}
    contents = json.loads(path.read_text(encoding="utf-8"))
    measurements = {}
    for entry in contents["observations"]:
        if entry["answer"] is None and entry["elapsed_ms"] is None:
            continue
        elapsed = entry["elapsed_ms"]
        if not isinstance(elapsed, int) or elapsed < 0 or entry["case_id"] in measurements:
            raise ValueError("观察记录需要唯一案例编号和毫秒耗时")
        measurements[entry["case_id"]] = Measurement(Answer.read(entry["answer"]), elapsed)
    return measurements


def output(path: Path, value: Any) -> None:
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


async def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, required=True)
    parser.add_argument("--manual", type=Path)
    parser.add_argument("--manual-template", type=Path)
    parser.add_argument("--agent", type=Path)
    parser.add_argument("--capture-agent", type=Path)
    parser.add_argument("--run-agent", action="store_true")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    fixture = json.loads(args.fixture.read_text(encoding="utf-8"))
    cases = fixture["cases"]
    expected = {case["id"]: Answer.read(case["expected"]) for case in cases}
    if len(expected) != len(cases) or not cases:
        raise ValueError("评测集需要非空且唯一的案例编号")
    if args.manual_template:
        output(args.manual_template, {"observations": [
            {"case_id": case_id, "answer": None, "elapsed_ms": None} for case_id in expected
        ]})

    manual = load_measurements(args.manual)
    agent = load_measurements(args.agent)
    failures = {}
    model_name = None
    if args.run_agent:
        load_dotenv(Path(__file__).resolve().parents[1] / ".env")
        model_name = os.getenv("DEEPSEEK_MODEL") or "deepseek-v4-flash"
        key = os.getenv("DEEPSEEK_API_KEY")
        if not key:
            raise SystemExit("缺少 DEEPSEEK_API_KEY，无法采集真实模型结果。")
        model = ChatOpenAI(model=model_name, api_key=SecretStr(key),
                           base_url=os.getenv("DEEPSEEK_BASE_URL") or "https://api.deepseek.com",
                           temperature=0, max_tokens=600, timeout=30, max_retries=0,
                           extra_body={"thinking": {"type": "disabled"}})
        agent = {}
        for case in cases:
            try:
                agent[case["id"]] = await observe(model, case)
            except Exception as error:
                failures[case["id"]] = type(error).__name__
    if args.capture_agent:
        output(args.capture_agent, {"model": model_name, "observations": [
            {"case_id": case_id, **asdict(entry)} for case_id, entry in agent.items()
        ]})
    output(args.output, {"fixture": fixture["fixture"], "model": model_name, "agentErrors": failures,
                         "manual": compare(expected, manual), "agent": compare(expected, agent)})
    print(f"设施评测记录已保存。人工 {len(manual)} 条，Agent {len(agent)} 条，采集异常 {len(failures)} 条。")
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
