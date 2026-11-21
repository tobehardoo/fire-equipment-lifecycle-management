"""Deterministic retrieval from the versioned, curated regulation corpus."""

from __future__ import annotations

from datetime import date, datetime, timedelta, timezone
from functools import lru_cache
import logging
from pathlib import Path
import re
from typing import Literal, TypedDict
from unicodedata import normalize

from pydantic import BaseModel, Field, HttpUrl, field_validator

logger = logging.getLogger(__name__)

_CORPUS_PATH = Path(__file__).with_name("regulation_corpus.json")
_DASHES = str.maketrans({character: "-" for character in "‐‑‒–—−"})
_STANDARD_ID = re.compile(r"(?<![a-z0-9])(?:gb|xf|ga)(?:/t)?\s*\d+(?:\.\d+)?(?:\s*-\s*\d{4})?(?![a-z0-9-])")
_DEPARTMENT_ORDER = re.compile(r"(?:公安部|应急管理部)令第?\s*\d+\s*号")
_CN_ARTICLE = re.compile(r"第[零〇一二三四五六七八九十百千万0-9]+条(?:第[一二三四五六七八九十0-9]+(?:项|款))?")
_STANDARD_ARTICLE = re.compile(r"(?<![\d.])\d{1,3}(?:\.\d{1,3}){2,3}(?![\d.])")
_VERSION_YEAR = re.compile(r"((?:19|20)\d{2})\s*(?:年\s*)?(?:版|修正|修订)")
_OVERVIEW = re.compile(r"(?:请问|查询|查看|介绍|是什么|是什么标准|有哪些条款|有哪些内容|规定|内容|条款|版本|全文|[《》:：?？。，、])+")
_CHINA_TIME = timezone(timedelta(hours=8))


class RegulationEvidence(TypedDict):
    document: str
    document_code: str
    version: str
    effective_on: str
    expires_on: str | None
    section: str
    scope: str
    summary: str
    source_url: str


class RegulationSearchResult(TypedDict):
    status: Literal["found", "no_match", "unavailable"]
    corpus_version: str | None
    verified_on: str | None
    as_of: str
    matches: list[RegulationEvidence]
    message: str


class _Section(BaseModel):
    section: str = Field(min_length=1)
    references: tuple[str, ...] = Field(min_length=1)
    scope: str = Field(min_length=1)
    summary: str = Field(min_length=1)
    source_url: HttpUrl
    topics: tuple[tuple[str, ...], ...] = Field(min_length=1)

    @field_validator("source_url")
    @classmethod
    def official_source_only(cls, url: HttpUrl) -> HttpUrl:
        host = url.host or ""
        if url.scheme != "https" or url.username or url.password:
            raise ValueError("source must use HTTPS without embedded credentials")
        if not (host.endswith(".gov.cn") or host == "hbba.sacinfo.org.cn"):
            raise ValueError("source must belong to an official site")
        return url

    @field_validator("topics")
    @classmethod
    def check_topic_terms(cls, topics: tuple[tuple[str, ...], ...]) -> tuple[tuple[str, ...], ...]:
        if any(not terms or any(len(term.strip()) < 2 for term in terms) for terms in topics):
            raise ValueError("topics require at least one specific term")
        return topics


class _Document(BaseModel):
    title: str = Field(min_length=1)
    code: str = Field(min_length=1)
    aliases: tuple[str, ...] = Field(min_length=1)
    version: str = Field(min_length=1)
    effective_on: date
    expires_on: date | None = None
    sections: tuple[_Section, ...] = Field(min_length=1)


class _Corpus(BaseModel):
    version: str = Field(min_length=1)
    verified_on: date
    documents: tuple[_Document, ...] = Field(min_length=1)


def _normal(text: str) -> str:
    return normalize("NFKC", text).translate(_DASHES).casefold()


def _compact(text: str) -> str:
    return re.sub(r"\s+", "", _normal(text))


@lru_cache(maxsize=1)
def _read_corpus(path: Path) -> _Corpus:
    return _Corpus.model_validate_json(path.read_text(encoding="utf-8"))


def _match_sections(text: str, corpus: _Corpus, as_of: date) -> list[tuple[int, _Document, _Section]]:
    compact = _compact(text)
    codes = {_compact(code) for code in (*_STANDARD_ID.findall(text), *_DEPARTMENT_ORDER.findall(text))}
    sections = set(_CN_ARTICLE.findall(compact)) | set(_STANDARD_ARTICLE.findall(compact))
    years = set(_VERSION_YEAR.findall(text)) if not codes else set()
    documents = [
        (document, {_compact(alias) for alias in (document.title, document.code, *document.aliases)})
        for document in corpus.documents
    ]
    names_in_query = {alias for _, aliases in documents for alias in aliases if alias in compact}
    matches = []
    for document, aliases in documents:
        if document.effective_on > as_of or (document.expires_on is not None and as_of >= document.expires_on):
            continue
        known_codes = aliases | {alias.rsplit("-", 1)[0] for alias in aliases if _STANDARD_ID.fullmatch(alias)}
        if codes and not codes.intersection(known_codes):
            continue
        if years and not any(year in document.version for year in years):
            continue
        name_matches = aliases & names_in_query
        if not codes and names_in_query and not name_matches:
            continue
        remainder = _VERSION_YEAR.sub("", compact)
        for alias in sorted(name_matches | (codes & known_codes), key=lambda value: (-len(value), value)):
            remainder = remainder.replace(alias, "")
        named = bool(name_matches or codes)
        overview = named and not _OVERVIEW.sub("", remainder)
        for section in document.sections:
            if sections and not sections.intersection(section.references):
                continue
            topic_score = max((
                sum(len(term) for term in topic)
                for topic in section.topics if all(_compact(term) in compact for term in topic)
            ), default=0)
            if topic_score or overview or (sections and named):
                matches.append((topic_score, document, section))
    return sorted(matches, key=lambda match: -match[0])


def search_regulations(query: str, limit: int = 3, as_of: date | None = None) -> RegulationSearchResult:
    """Return cited summaries from this snapshot or an explicit no-match result."""
    reference_date = as_of or datetime.now(_CHINA_TIME).date()
    try:
        corpus = _read_corpus(_CORPUS_PATH)
    except (OSError, ValueError) as error:
        logger.warning("Regulation corpus unavailable: %s", type(error).__name__)
        return {
            "status": "unavailable",
            "corpus_version": None,
            "verified_on": None,
            "as_of": reference_date.isoformat(),
            "matches": [],
            "message": "法规库暂不可用，无法核实条款出处。",
        }

    ranked = _match_sections(_normal(query), corpus, reference_date)
    matches: list[RegulationEvidence] = [
        {
            "document": document.title,
            "document_code": document.code,
            "version": document.version,
            "effective_on": document.effective_on.isoformat(),
            "expires_on": document.expires_on.isoformat() if document.expires_on else None,
            "section": section.section,
            "scope": section.scope,
            "summary": section.summary,
            "source_url": str(section.source_url),
        }
        for _, document, section in ranked[:max(1, min(5, limit))]
    ]
    return {
        "status": "found" if matches else "no_match",
        "corpus_version": corpus.version,
        "verified_on": corpus.verified_on.isoformat(),
        "as_of": reference_date.isoformat(),
        "matches": matches,
        "message": (
            "以下是已核验版本的条款摘要，适用范围见各条。"
            if matches else "当前法规库没有找到足以回答该问题的条款，无法确认。"
        ),
    }
