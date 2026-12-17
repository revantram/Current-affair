#!/usr/bin/env python3
"""Synchronizes docs/data/latest.json for the GitHub Pages iOS/Web PWA so it matches
the Android app's CurrentAffairsAiEngine & SyncAndVersionEngine 1:1.

Pipeline (mirrors Android):
1. Curated Gemini Share snapshot batches (when available).
2. Official Utkarsh YouTube RSS + /streams + youtubei/v1/search + /watch metadata discovery.
3. Exact 3-tier Grounded AI Extraction:
   - Path A: Chunked YouTube Hindi transcript (skipping first 20 min for regular National;
             00:00 for Rajasthan & Revision/Maha-Revision classes).
   - Path B: Direct YouTube video understanding via `fileData` (`mimeType: "video/mp4"`)
             with the exact Android system instruction & Hindi prompt.
   - Path C: Grounded Google Search (`tools: [{"google_search": {}}]`) strictly scoped
             to that discovered Utkarsh class title, channel, and watch URL.
4. Pass 2: Fact verification via Google Search (names, villages, districts, awards, dates).
"""

from __future__ import annotations

import datetime as dt
import html as htmllib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
DATA_FILE = REPO_ROOT / "docs" / "data" / "latest.json"
GOOGLE_SERVICES_FILE = REPO_ROOT / "app" / "google-services.json"
DEFAULT_SHARE_URL = os.environ.get(
    "GEMINI_SHARE_URL", "https://share.gemini.google/gqng4O7Qce8k"
)

ENGINE_VERSION = 2

IST_OFFSET = dt.timedelta(hours=5, minutes=30)
IST_TZ = dt.timezone(IST_OFFSET)

CHANNELS = {
    "national_international": {
        "id": "UC_yuiK5r5fo4i2orrgvub5A",
        "handle": "@UTKARSHCLASSES13",
        "labelHi": "राष्ट्रीय एवं अंतर्राष्ट्रीय",
    },
    "rajasthan": {
        "id": "UCxqCowPF4OO0AN17m12Nr0g",
        "handle": "@UtkarshRajasthanExams",
        "labelHi": "राजस्थान करंट अफेयर",
    },
}

UA_DESKTOP = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
UA_MOBILE = (
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
)
GEMINI_COOKIE = "CONSENT=YES+cb; SOCS=CAESEwgDEgk0ODE3Nzk3MjQaAmhpIAEaBgiA_LyaBg"

MONTH_MAP = {
    "jan": 1, "january": 1, "जनवरी": 1,
    "feb": 2, "february": 2, "फरवरी": 2, "फ़रवरी": 2,
    "mar": 3, "march": 3, "मार्च": 3,
    "apr": 4, "april": 4, "अप्रैल": 4,
    "may": 5, "मई": 5,
    "jun": 6, "june": 6, "जून": 6,
    "jul": 7, "july": 7, "जुलाई": 7,
    "aug": 8, "august": 8, "अगस्त": 8,
    "sep": 9, "sept": 9, "september": 9, "सितंबर": 9, "सितम्बर": 9,
    "oct": 10, "october": 10, "अक्टूबर": 10, "अक्तूबर": 10,
    "nov": 11, "november": 11, "नवंबर": 11, "नवम्बर": 11,
    "dec": 12, "december": 12, "दिसंबर": 12, "दिसम्बर": 12,
}

ENGLISH_MONTH_NAMES = [
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
]

NOISE_MARKERS = (
    "python script",
    "youtube-transcript-api",
    "एक तय समय चुनें",
    "scheduled actions",
    "github actions",
    "ऑटोमेटिक (अपने आप) करने के लिए",
    "करंट अफेयर्स के प्रश्न-उत्तर तैयार चाहते हैं",
    "आपको उत्तर भारत घूमने",
    "माफ़ी के लिए मैसेज",
    "क्लास नहीं मिल पा रही",
    "वीडियो अभी उपलब्ध नहीं हुआ है",
    "लाइव/प्रोसेसिंग चरण में है",
)

# Exact copy of CurrentAffairsAiEngine.systemPrompt from Android app
ANDROID_SYSTEM_PROMPT = """आप राजस्थान (RPSC/RAS/REET/Patwar) और राष्ट्रीय-अंतर्राष्ट्रीय (SSC/UPSC/Railway) प्रतियोगी परीक्षाओं के विशेषज्ञ हिंदी करंट अफेयर शिक्षक हैं।
कठोर नियम (तथ्य-आधारित एवं परीक्षा-उपयोगी पैटर्न):
1. केवल दिए गए क्लास ट्रांसक्रिप्ट या यूट्यूब क्लास वीडियो में वास्तव में पढ़ाए गए करंट अफेयर प्रश्नों और तथ्यों से ही प्रश्न-उत्तर तैयार करें।
2. अपनी कल्पना या अनुमान से कोई भी तारीख, नाम, गाँव, जिला, पुरस्कार, योजना या आंकड़ा बिल्कुल न बनाएं। यदि वीडियो/ट्रांसक्रिप्ट में कोई तथ्य या स्थानीय नाम अस्पष्ट हो तो उसे छोड़ दें या अपनी तरफ से न जोड़ें।
3. प्रत्येक प्रश्न का आउटपुट सटीक पैटर्न में रखें: संक्षिप्त शीर्षक, स्पष्ट प्रश्न, अति-संक्षिप्त उत्तर (केवल 1 से 5 शब्द — जैसे केवल नाम, स्थान, तिथि या संख्या, ताकि उससे आसानी से MCQ बन सके; अतिरिक्त जानकारी उत्तर में न लिखें बल्कि प्रश्न या मुख्य बिंदुओं/विवरण में डालें), और 2 से 3 संक्षिप्त मुख्य बिंदु (keyPoints — जैसे **थीम 2026**, **मुख्य तथ्य**, **अतिरिक्त परीक्षा तथ्य**)।
4. मुख्य बिंदुओं में प्रमुख नाम, स्थान, तारीख, पुरस्कार व आंकड़ों को **डबल स्टार बोल्ड** (जैसे **जयपुर**, **14 दिसंबर 2026**) में उभारें।
5. कोई भी टाइमस्टैम्प (00:00), YouTube लिंक, चैनल प्रमोशन, कोर्स/बैच विज्ञापन, या तकनीकी शब्द शामिल न करें। केवल शुद्ध देवनागरी हिंदी का प्रयोग करें।"""


def now_ist() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc).astimezone(IST_TZ)


def format_ist_label(d: dt.datetime) -> str:
    return d.strftime("%Y-%m-%d %I:%M %p IST")


def http_get_with_url(
    url: str, headers: dict[str, str] | None = None, timeout: int = 25
) -> tuple[str, str]:
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": UA_DESKTOP,
            "Accept-Language": "hi-IN,hi;q=0.9,en;q=0.8",
            "Cookie": "CONSENT=YES+cb",
            **(headers or {}),
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.geturl(), resp.read().decode("utf-8", errors="replace")


def http_get(url: str, headers: dict[str, str] | None = None, timeout: int = 25) -> str:
    _, body = http_get_with_url(url, headers=headers, timeout=timeout)
    return body


def http_post_json(
    url: str, payload: dict[str, Any], headers: dict[str, str] | None = None, timeout: int = 60
) -> dict[str, Any]:
    body = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        headers={
            "Content-Type": "application/json; charset=utf-8",
            "User-Agent": UA_DESKTOP,
            **(headers or {}),
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8", errors="replace"))


def extract_all_dates_from_text(text: str, fallback_year: int) -> list[str]:
    lower = text.lower()
    found: list[str] = []

    def add_valid(y: int, mo: int, d: int) -> None:
        if 2020 <= y <= 2099 and 1 <= mo <= 12 and 1 <= d <= 31:
            try:
                dt.date(y, mo, d)
            except ValueError:
                return
            val = f"{y:04d}-{mo:02d}-{d:02d}"
            if val not in found:
                found.append(val)

    for m in re.finditer(r"\b(20\d{2})[-/](0?[1-9]|1[0-2])[-/](0?[1-9]|[12]\d|3[01])\b", lower):
        add_valid(int(m.group(1)), int(m.group(2)), int(m.group(3)))
    for m in re.finditer(r"\b(0?[1-9]|[12]\d|3[01])[-/.](0?[1-9]|1[0-2])[-/.](20\d{2})\b", lower):
        add_valid(int(m.group(3)), int(m.group(2)), int(m.group(1)))

    month_pat = "|".join(sorted((re.escape(k) for k in MONTH_MAP), key=len, reverse=True))
    for m in re.finditer(
        rf"(?:^|[^\d])(0?[1-9]|[12]\d|3[01])(?:st|nd|rd|th)?\s*(?:-|–|—|to|से)\s*(0?[1-9]|[12]\d|3[01])(?:st|nd|rd|th)?\s*[-,./]?\s*({month_pat})(?:\s*[-,./]?\s*(20\d{{2}}))?",
        lower,
    ):
        mo = MONTH_MAP.get(m.group(3), 0)
        yr = int(m.group(4)) if m.group(4) else fallback_year
        add_valid(yr, mo, int(m.group(1)))
        add_valid(yr, mo, int(m.group(2)))

    for m in re.finditer(
        rf"(?:^|[^\d])(0?[1-9]|[12]\d|3[01])(?:st|nd|rd|th)?\s*[-,./]?\s*({month_pat})(?:\s*[-,./]?\s*(20\d{{2}}))?",
        lower,
    ):
        mo = MONTH_MAP.get(m.group(2), 0)
        yr = int(m.group(3)) if m.group(3) else fallback_year
        add_valid(yr, mo, int(m.group(1)))

    return found


def extract_date_from_text(text: str, fallback_year: int) -> str | None:
    dates = extract_all_dates_from_text(text, fallback_year)
    return max(dates) if dates else None


def is_meaningful_ca_text(text: str) -> bool:
    if not text or len(text) < 120:
        return False
    low = text.lower()
    has_qa = "प्रश्न" in text and "उत्तर" in text
    if any(marker in low for marker in NOISE_MARKERS) and not has_qa:
        return False
    return has_qa


def unescape_json_string(raw: str) -> str:
    try:
        return json.loads('"' + raw + '"')
    except Exception:
        return (
            raw.replace("\\n", "\n")
            .replace("\\r", "\n")
            .replace('\\"', '"')
            .replace("\\\\", "\\")
        )


def extract_turns_from_batchexecute(rpc_body: str) -> list[str]:
    marker = '"ujx1Bf","'
    idx = rpc_body.find(marker)
    if idx < 0:
        return []
    start = idx + len(marker)
    i = start
    esc = False
    n = len(rpc_body)
    while i < n:
        c = rpc_body[i]
        if esc:
            esc = False
        elif c == "\\":
            esc = True
        elif c == '"':
            break
        i += 1
    if i <= start or i >= n:
        return []

    inner_json = unescape_json_string(rpc_body[start:i])
    turns: list[str] = []
    pos = 0
    inner_len = len(inner_json)
    while pos < inner_len:
        rc = inner_json.find('["rc_', pos)
        if rc < 0:
            break
        arr = inner_json.find(',["', rc)
        if arr < 0 or arr - rc > 80:
            pos = rc + 6
            continue
        s = arr + 3
        j = s
        e = False
        while j < inner_len:
            c = inner_json[j]
            if e:
                e = False
            elif c == "\\":
                e = True
            elif c == '"':
                break
            j += 1
        if j < inner_len and j > s:
            decoded = unescape_json_string(inner_json[s:j])
            if is_meaningful_ca_text(decoded):
                turns.append(decoded)
        pos = j + 1
    return turns


def fetch_gemini_share_texts(share_url: str, recent_dates: set[str]) -> list[str]:
    try:
        resolved_url, html = http_get_with_url(
            share_url,
            headers={"User-Agent": UA_MOBILE, "Cookie": GEMINI_COOKIE},
            timeout=25,
        )
    except Exception as exc:
        print(f"Share URL fetch skipped: {exc}", file=sys.stderr)
        return []

    share_id_m = re.search(r"/share/([A-Za-z0-9_-]+)", resolved_url)
    if share_id_m:
        share_id = share_id_m.group(1)
        fsid_m = re.search(r'"FdrFJe":"([^"]+)"', html)
        bl_m = re.search(r'"cfb2h":"([^"]+)"', html)
        qs: dict[str, str] = {
            "rpcids": "ujx1Bf",
            "source-path": f"/share/{share_id}",
            "hl": "hi",
            "rt": "c",
        }
        if bl_m:
            qs["bl"] = bl_m.group(1)
        if fsid_m:
            qs["f.sid"] = fsid_m.group(1)
        rpc_url = "https://gemini.google.com/_/BardChatUi/data/batchexecute?" + urllib.parse.urlencode(qs)
        f_req = json.dumps([[["ujx1Bf", json.dumps([None, share_id]), None, "generic"]]])
        body = urllib.parse.urlencode({"f.req": f_req}).encode("utf-8")
        req = urllib.request.Request(
            rpc_url,
            data=body,
            headers={
                "User-Agent": UA_MOBILE,
                "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                "Origin": "https://gemini.google.com",
                "Referer": resolved_url,
                "Cookie": GEMINI_COOKIE,
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                rpc_raw = resp.read().decode("utf-8", errors="replace")
            turns = extract_turns_from_batchexecute(rpc_raw)
            if turns:
                if len(turns) > 16:
                    recent_idxs = [
                        idx
                        for idx, t in enumerate(turns)
                        if any(d in recent_dates for d in extract_all_dates_from_text(t[:650], now_ist().year))
                    ]
                    min_idx = min(recent_idxs) if recent_idxs else (len(turns) - 16)
                    min_idx = max(len(turns) - 24, min(min_idx, len(turns) - 14))
                    return turns[min_idx:]
                return turns
        except Exception as exc:
            print(f"batchexecute skipped: {exc}", file=sys.stderr)

    fallback_turns: list[str] = []
    for lit in re.findall(r'"((?:\\.|[^"\\]){140,})"', html):
        if "\\u09" not in lit and not re.search(r"[\u0900-\u097F]", lit):
            continue
        decoded = unescape_json_string(lit)
        if is_meaningful_ca_text(decoded) and decoded not in fallback_turns:
            fallback_turns.append(decoded)
    return fallback_turns[-16:]


def normalize_youtube_url(url: str) -> str:
    m = re.search(r"(?:youtu\.be/|youtube\.com/(?:watch\?.*v=|live/|embed/))([A-Za-z0-9_-]{6,})", url)
    if m:
        return f"https://www.youtube.com/watch?v={m.group(1)}"
    return ""


def clean_md(text: str) -> str:
    text = text.replace("**", "").strip()
    return re.sub(r"(?<!\*)\*([^*]+)\*(?!\*)", r"\1", text).strip()


def detect_section_category(line: str) -> str | None:
    low = line.lower()
    if re.search(r"(?:राजस्थान\s*(?:करंट|करेंट|समसामयिक|विशेष|समाचार)|rajasthan\s*(?:current|special|gk))", low):
        return "rajasthan"
    if re.search(r"(?:राष्ट्रीय\s*(?:एवं|और|व|/|-)\s*(?:अंतर्राष्ट्रीय|अन्तर्राष्ट्रीय|अंतरराष्ट्रीय)|राष्ट्रीय\s*(?:करंट|करेंट)|national\s*(?:&|and|/)?\s*international)", low):
        return "national_international"
    return None


def is_corrupted_item(item: dict[str, str]) -> bool:
    combined = f"{item.get('title','')}\n{item.get('question','')}\n{item.get('answer','')}\n{item.get('detail','')}".lower()
    if any(m in combined for m in NOISE_MARKERS):
        return True
    dev_cnt = len(re.findall(r"[\u0900-\u097F]", combined))
    return dev_cnt < 10


def parse_share_turns_to_records(texts: list[str], default_year: int) -> list[dict[str, Any]]:
    records_by_key: dict[str, dict[str, Any]] = {}
    for raw in texts:
        lines = [ln.strip() for ln in raw.replace("\r\n", "\n").splitlines() if ln.strip()]
        current_date = extract_date_from_text(raw[:500], default_year)
        if not current_date:
            continue
        current_cat = "national_international"
        video_by_cat: dict[str, str] = {}

        for ln in lines[:35]:
            yt = normalize_youtube_url(ln)
            if not yt:
                continue
            low_ln = ln.lower()
            if "राजस्थान" in low_ln or "rajasthan" in low_ln or "narendra" in low_ln:
                video_by_cat["rajasthan"] = yt
            elif "राष्ट्रीय" in low_ln or "अंतर्राष्ट्रीय" in low_ln or "kumar gaurav" in low_ln or "episode" in low_ln or "रिवीजन" in low_ln:
                video_by_cat["national_international"] = yt
            elif current_cat not in video_by_cat:
                video_by_cat[current_cat] = yt

        for idx, ln in enumerate(lines[:35]):
            yt = normalize_youtube_url(ln)
            if not yt:
                continue
            ctx_txt = " ".join(lines[max(0, idx - 2) : idx + 1]).lower()
            if "राजस्थान" in ctx_txt or "rajasthan" in ctx_txt or "narendra" in ctx_txt:
                video_by_cat.setdefault("rajasthan", yt)
            elif "राष्ट्रीय" in ctx_txt or "कुमार गौरव" in ctx_txt or "episode" in ctx_txt or "रिवीजन" in ctx_txt:
                video_by_cat.setdefault("national_international", yt)

        current_item: dict[str, Any] | None = None
        items_by_key: dict[str, list[dict[str, Any]]] = {}

        def flush_item() -> None:
            nonlocal current_item
            if not current_item or not current_date:
                current_item = None
                return
            if current_item["question"] and current_item["answer"] and not is_corrupted_item(current_item):
                key = f"{current_date}_{current_cat}"
                items_by_key.setdefault(key, []).append(current_item)
            current_item = None

        for ln in lines:
            sec = detect_section_category(ln)
            is_heading = ln.startswith("#") or len(ln) < 120
            if sec and is_heading and not re.match(r"^\d+[.)]\s+\*\*(?:राष्ट्रीय|राजस्थान)", ln):
                flush_item()
                current_cat = sec
                d = extract_date_from_text(ln, default_year)
                if d:
                    current_date = d
                continue

            yt = normalize_youtube_url(ln)
            if yt:
                low_ln = ln.lower()
                if "राजस्थान" in low_ln or "rajasthan" in low_ln or "narendra" in low_ln:
                    video_by_cat["rajasthan"] = yt
                else:
                    video_by_cat.setdefault(current_cat, yt)

            maybe_date = extract_date_from_text(ln, default_year)
            if maybe_date and ("करंट" in ln.lower() or "करेंट" in ln.lower() or "रिवीजन" in ln.lower()) and len(ln) < 130:
                if "###" in ln or "भाग" in ln or "आज " in ln:
                    flush_item()
                    current_date = maybe_date
                    continue

            q_start = re.match(r"^(?:###\s*)?(?:\*\*)?(\d{1,2})[.)]\s+(.+)$", ln)
            if q_start and not re.match(r"^\d{1,2}[.)]\s+\*?(?:राष्ट्रीय|राजस्थान)", ln):
                flush_item()
                title = clean_md(f"{q_start.group(1)}. {q_start.group(2)}")
                key_preview = f"{current_date}_{current_cat}"
                seq = len(items_by_key.get(key_preview, [])) + 1
                current_item = {
                    "id": f"{current_cat[:3]}_{current_date.replace('-', '_')}_{seq}",
                    "title": title,
                    "question": "",
                    "answer": "",
                    "detail": "",
                }
                continue

            cleaned = clean_md(re.sub(r"^[*•▸▪-]+\s*", "", ln))
            if re.match(r"^प्रश्न\s*(?:\d+\s*)?[:：]", cleaned):
                if current_item is None:
                    key_preview = f"{current_date}_{current_cat}"
                    seq = len(items_by_key.get(key_preview, [])) + 1
                    current_item = {
                        "id": f"{current_cat[:3]}_{current_date.replace('-', '_')}_{seq}",
                        "title": f"{seq}. करंट अफेयर प्रश्न",
                        "question": "",
                        "answer": "",
                        "detail": "",
                    }
                current_item["question"] = re.sub(r"^प्रश्न\s*(?:\d+\s*)?[:：]\s*", "", cleaned).strip()
            elif re.match(r"^उत्तर\s*[:：]", cleaned) and current_item is not None:
                current_item["answer"] = re.sub(r"^उत्तर\s*[:：]\s*", "", cleaned).strip()
            elif re.match(r"^(?:विवरण|मुख्य बिंदु|व्याख्या)\s*[:：]", cleaned) and current_item is not None:
                tail = re.sub(r"^(?:विवरण|मुख्य बिंदु|व्याख्या)\s*[:：]\s*", "", cleaned).strip()
                if tail and not tail.startswith("(") and not tail.startswith("*(अन्य"):
                    current_item["detail"] = f"• {tail}"
            elif current_item is not None and current_item["answer"]:
                pt = cleaned.strip()
                if pt and not pt.startswith("(अन्य") and not yt and not ln.startswith("---"):
                    if not current_item["detail"]:
                        current_item["detail"] = f"• {pt}"
                    else:
                        current_item["detail"] += f"\n• {pt}"

        flush_item()
        now_ms = int(now_ist().timestamp() * 1000)
        for key, items in items_by_key.items():
            if not items:
                continue
            if key.endswith("_rajasthan"):
                cat = "rajasthan"
                date_str = key[: -len("_rajasthan")]
            else:
                cat = "national_international"
                date_str = key[: -len("_national_international")]
            if not re.match(r"^\d{4}-\d{2}-\d{2}$", date_str):
                continue
            prev = records_by_key.get(key)
            if prev is None or len(items) >= len(prev["items"]):
                records_by_key[key] = {
                    "id": key,
                    "date": date_str,
                    "category": cat,
                    "videoUrl": video_by_cat.get(cat, ""),
                    "createdAt": now_ms,
                    "engineVersion": ENGINE_VERSION,
                    "source": "gemini_share",
                    "items": items,
                }
    return list(records_by_key.values())


def is_revision_or_maha_revision_class(title: str) -> bool:
    low = (title or "").lower()
    return any(
        k in low
        for k in (
            "रिवीजन",
            "महारिवीजन",
            "महा-रिवीजन",
            "revision",
            "maha revision",
            "maharevision",
            "weekly",
            "monthly",
            "सप्ताहिक",
            "साप्ताहिक",
            "मासिक",
            "marathon",
            "मैराथन",
        )
    )


def is_eligible_utkarsh_title(title: str, category: str) -> bool:
    low = (title or "").lower()
    if any(b in low for b in ("#shorts", "shorts", "promo", "trailer", "teaser", "course launch", "offer alert")):
        return False
    if category == "rajasthan":
        return any(k in low for k in ("current affair", "करंट", "करेंट", "rajasthan current"))
    return any(k in low for k in ("current affair", "करंट", "करेंट", "फूल पत्ती", "kumar gaurav"))


def resolve_transcript_start_offset_ms(category: str, class_title: str) -> int:
    if is_revision_or_maha_revision_class(class_title):
        return 0
    return 20 * 60 * 1000 if category == "national_international" else 0


def prompt_instruction_for_category(category: str, is_revision: bool = False) -> str:
    if is_revision:
        return "यह एक रिवीजन / महारिवीजन क्लास है। इस पूरी क्लास में शुरुआत से अंत तक जितने भी करंट अफेयर्स प्रश्न बताए गए हैं, उन सभी प्रश्नों को बिना एक भी प्रश्न छोड़े सटीक उत्तर और संक्षिप्त मुख्य बिंदुओं (डिटेल) के साथ क्रमवार सूची बनाकर दो।"
    if category == "national_international":
        return "इस वीडियो में 20 मिनट के बाद चर्चा किए गए प्रमुख करंट अफेयर्स प्रश्नों को पूरी डिटेल के साथ बना कर दो।"
    return "इस क्लास में दिए गए सभी करंट अफेयर्स प्रश्नों की सूची दो थोड़ी डिटेल में।"


def fetch_rss_entries(channel_id: str) -> list[tuple[str, str, str, str]]:
    out: list[tuple[str, str, str, str]] = []
    try:
        xml_text = http_get(f"https://www.youtube.com/feeds/videos.xml?channel_id={channel_id}", timeout=20)
        root = ET.fromstring(xml_text)
        ns = {
            "atom": "http://www.w3.org/2005/Atom",
            "yt": "http://www.youtube.com/xml/schemas/2015",
            "media": "http://search.yahoo.com/mrss/",
        }
        for entry in root.findall("atom:entry", ns):
            vid_el = entry.find("yt:videoId", ns)
            title_el = entry.find("atom:title", ns)
            pub_el = entry.find("atom:published", ns)
            desc_el = entry.find("media:group/media:description", ns)
            if vid_el is None or title_el is None:
                continue
            pub_date = ""
            if pub_el is not None and pub_el.text:
                try:
                    pub_date = dt.datetime.fromisoformat(pub_el.text.replace("Z", "+00:00")).astimezone(IST_TZ).strftime("%Y-%m-%d")
                except Exception:
                    pass
            desc_txt = (desc_el.text or "").strip() if desc_el is not None else ""
            out.append(((vid_el.text or "").strip(), (title_el.text or "").strip(), pub_date, desc_txt))
    except Exception as exc:
        print(f"RSS fetch skipped: {exc}", file=sys.stderr)
    return out


def fetch_stream_entries(handle: str) -> list[tuple[str, str, str, str]]:
    out: list[tuple[str, str, str, str]] = []
    seen: set[str] = set()
    try:
        html = http_get(f"https://www.youtube.com/{handle}/streams", timeout=20)
        chunks = re.split(r'"(?:videoRenderer|gridVideoRenderer|videoWithContextRenderer|lockupViewModel)":\{', html)[1:45]
        for blk in chunks:
            b = blk[:5500]
            vm = re.search(r'"(?:videoId|contentId)":"([A-Za-z0-9_-]{11})"', b)
            tm = re.search(r'"title":\{(?:"runs":\[\{"text":"|"simpleText":"|"content":")((?:\\.|[^"\\])*)"', b)
            if not vm or not tm:
                continue
            vid = vm.group(1)
            if vid in seen:
                continue
            if '"upcomingEventData"' in b or "BADGE_STYLE_TYPE_UPCOMING" in b or "BADGE_STYLE_TYPE_LIVE_NOW" in b:
                continue
            seen.add(vid)
            out.append((vid, unescape_json_string(tm.group(1)).strip(), "", ""))
    except Exception as exc:
        print(f"/streams skipped for {handle}: {exc}", file=sys.stderr)
    return out


def fetch_innertube_search_entries(category: str, target_date: str) -> list[tuple[str, str, str, str]]:
    out: list[tuple[str, str, str, str]] = []
    y, m, d = [int(x) for x in target_date.split("-")]
    human = f"{d} {ENGLISH_MONTH_NAMES[m - 1]} {y}"
    query = (
        f"{human} Rajasthan Current Affairs Narendra Sir Utkarsh"
        if category == "rajasthan"
        else f"{human} Current Affairs Kumar Gaurav Utkarsh Classes"
    )
    try:
        resp = http_post_json(
            "https://www.youtube.com/youtubei/v1/search?prettyPrint=false",
            {
                "query": query,
                "context": {"client": {"clientName": "WEB", "clientVersion": "2.20250501.00.00", "hl": "hi", "gl": "IN"}},
            },
            timeout=20,
        )
        raw = json.dumps(resp, ensure_ascii=False)
        chunks = re.split(r'"(?:videoRenderer|videoWithContextRenderer)":\{', raw)[1:15]
        for blk in chunks:
            b = blk[:4500]
            if "utkarsh" not in b.lower() and "उत्कर्ष" not in b.lower():
                continue
            if '"upcomingEventData"' in b or "BADGE_STYLE_TYPE_UPCOMING" in b or "BADGE_STYLE_TYPE_LIVE_NOW" in b:
                continue
            vm = re.search(r'"videoId":\s*"([A-Za-z0-9_-]{11})"', b)
            tm = re.search(r'"title":\s*\{(?:"runs":\s*\[\{"text":\s*"|"simpleText":\s*")((?:\\.|[^"\\])*)"', b)
            if vm and tm:
                out.append((vm.group(1), unescape_json_string(tm.group(1)).strip(), "", ""))
    except Exception as exc:
        print(f"Search skipped for {target_date}: {exc}", file=sys.stderr)
    return out


def fetch_watch_metadata(vid: str) -> dict[str, Any]:
    """Extracts broadcast date (IST), full title, author, description, live status & caption tracks."""
    meta: dict[str, Any] = {
        "title": "",
        "author": "",
        "description": "",
        "broadcastDate": "",
        "isLiveOrUpcoming": False,
        "tracks": [],
    }
    try:
        watch_html = http_get(f"https://www.youtube.com/watch?v={vid}", timeout=20)
        live_now = '"isLiveNow":true' in watch_html or '"isLive":true' in watch_html
        upcoming = '"isUpcoming":true' in watch_html
        if live_now or upcoming:
            meta["isLiveOrUpcoming"] = True

        m = re.search(r"var\s+ytInitialPlayerResponse\s*=\s*(\{.*?\});\s*(?:</script>|var\s+)", watch_html, re.S)
        if m:
            pr = json.loads(m.group(1))
            vd = pr.get("videoDetails", {}) or {}
            if vd.get("isLive") or vd.get("isUpcoming"):
                meta["isLiveOrUpcoming"] = True
            meta["title"] = str(vd.get("title", "")).strip()
            meta["author"] = str(vd.get("author", "")).strip()
            meta["description"] = str(vd.get("shortDescription", "")).strip()
            meta["tracks"] = (
                pr.get("captions", {})
                .get("playerCaptionsTracklistRenderer", {})
                .get("captionTracks", [])
            )
            mf = pr.get("microformat", {}).get("playerMicroformatRenderer", {}) or {}
            lbd = mf.get("liveBroadcastDetails", {}) or {}
            raw_iso = str(lbd.get("startTimestamp") or mf.get("publishDate") or mf.get("uploadDate") or "").strip()
            if raw_iso:
                if len(raw_iso) == 10 and re.match(r"^\d{4}-\d{2}-\d{2}$", raw_iso):
                    meta["broadcastDate"] = raw_iso
                else:
                    try:
                        parsed_dt = dt.datetime.fromisoformat(raw_iso.replace("Z", "+00:00"))
                        meta["broadcastDate"] = parsed_dt.astimezone(IST_TZ).strftime("%Y-%m-%d")
                    except Exception:
                        pass
    except Exception:
        pass
    return meta


def discover_utkarsh_class(category: str, target_date: str) -> tuple[str, str, str, str, list[dict[str, Any]]] | None:
    cfg = CHANNELS[category]
    raw_pool = (
        fetch_rss_entries(cfg["id"])
        + fetch_stream_entries(cfg["handle"])
        + fetch_innertube_search_entries(category, target_date)
    )
    year = int(target_date[:4])

    def cand_score(item: tuple[str, str, str, str]) -> int:
        _, title, pub_date, _ = item
        low = (title or "").lower()
        t_dates = extract_all_dates_from_text(title, year)
        s = 100 if target_date in t_dates else (70 if pub_date == target_date else 10)
        if category == "rajasthan":
            if "narendra sir" in low or "नरेंद्र सर" in low:
                s += 25
            if "daily current" in low or "दैनिक करंट" in low:
                s += 15
            if "#" in low and "daily" not in low and "narendra" not in low:
                s -= 20
        else:
            if "kumar gaurav" in low or "कुमार गौरव" in low or "फूल पत्ती" in low:
                s += 25
            if "episode" in low:
                s += 15
            if "#" in low and "kumar gaurav" not in low and "episode" not in low:
                s -= 20
        return s

    pool = sorted(raw_pool, key=cand_score, reverse=True)
    seen: set[str] = set()
    best_undated: tuple[str, str, str] | None = None
    watch_checks = 0
    for vid, title, pub_date, desc_txt in pool:
        if not vid or vid in seen or not is_eligible_utkarsh_title(title, category):
            continue
        seen.add(vid)
        title_dates = extract_all_dates_from_text(title, year)
        watch_url = f"https://www.youtube.com/watch?v={vid}"
        if target_date in title_dates:
            meta = fetch_watch_metadata(vid)
            if meta["isLiveOrUpcoming"]:
                continue
            return (
                meta["title"] or title,
                watch_url,
                meta["description"] or desc_txt,
                meta["author"] or cfg["handle"],
                meta["tracks"],
            )
        if not title_dates and pub_date == target_date and best_undated is None:
            best_undated = (vid, title, desc_txt)
        elif not title_dates and not pub_date and watch_checks < 4:
            watch_checks += 1
            meta = fetch_watch_metadata(vid)
            if meta["isLiveOrUpcoming"]:
                continue
            resolved_title = meta["title"] or title
            m_dates = extract_all_dates_from_text(resolved_title, year)
            exact = target_date in m_dates or (not m_dates and meta["broadcastDate"] == target_date)
            if exact:
                return (
                    resolved_title,
                    watch_url,
                    meta["description"] or desc_txt,
                    meta["author"] or cfg["handle"],
                    meta["tracks"],
                )

    if best_undated is not None:
        vid, title, desc_txt = best_undated
        meta = fetch_watch_metadata(vid)
        if not meta["isLiveOrUpcoming"]:
            return (
                meta["title"] or title,
                f"https://www.youtube.com/watch?v={vid}",
                meta["description"] or desc_txt,
                meta["author"] or cfg["handle"],
                meta["tracks"],
            )
    return None


def fetch_caption_text(
    video_url: str,
    min_start_ms: int,
    prefetched_tracks: list[dict[str, Any]] | None = None,
) -> str:
    vid_m = re.search(r"v=([A-Za-z0-9_-]{6,})", video_url)
    if not vid_m:
        return ""
    vid = vid_m.group(1)
    tracks: list[dict[str, Any]] = list(prefetched_tracks or [])

    if not tracks:
        meta = fetch_watch_metadata(vid)
        tracks = meta.get("tracks", [])

    if not tracks:
        for client_name, client_ver, ua in [
            ("ANDROID", "20.10.38", "com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US)"),
            ("IOS", "19.45.4", "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X)"),
        ]:
            try:
                player = http_post_json(
                    "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                    {
                        "videoId": vid,
                        "context": {
                            "client": {
                                "clientName": client_name,
                                "clientVersion": client_ver,
                                "hl": "hi",
                                "gl": "IN",
                            }
                        },
                        "contentCheckOk": True,
                        "racyCheckOk": True,
                    },
                    headers={"User-Agent": ua},
                    timeout=20,
                )
                tracks = (
                    player.get("captions", {})
                    .get("playerCaptionsTracklistRenderer", {})
                    .get("captionTracks", [])
                )
                if tracks:
                    break
            except Exception as exc:
                print(f"Innertube {client_name} caption lookup skipped for {vid}: {exc}", file=sys.stderr)

    if not tracks:
        return ""

    chosen = next((t for t in tracks if str(t.get("languageCode", "")).startswith("hi")), tracks[0])
    cap_url = str(chosen.get("baseUrl", "")).replace("\\u0026", "&")
    if not cap_url:
        return ""

    sep = "&" if "?" in cap_url else "?"
    # Try JSON3 first
    try:
        json3 = json.loads(http_get(f"{cap_url}{sep}fmt=json3", timeout=20))
        words: list[str] = []
        for ev in json3.get("events", []):
            if ev.get("tStartMs", 0) < min_start_ms:
                continue
            for seg in ev.get("segs", []):
                w = str(seg.get("utf8", "")).replace("\n", " ").strip()
                if w and w not in ("[संगीत]", "[Music]"):
                    words.append(w)
        out = " ".join(words).strip()
        if len(out) >= 100:
            return out[:55000]
    except Exception:
        pass

    # Fallback XML timedtext
    try:
        xml_raw = http_get(cap_url, timeout=20)
        root = ET.fromstring(xml_raw)
        words = []
        for el in root.findall(".//text"):
            start_ms = int(float(el.attrib.get("start", "0") or 0) * 1000)
            if start_ms < min_start_ms:
                continue
            t = htmllib.unescape("".join(el.itertext())).replace("\n", " ").strip()
            if t and t not in ("[संगीत]", "[Music]"):
                words.append(t)
        return " ".join(words).strip()[:55000]
    except Exception as exc:
        print(f"Caption download skipped for {vid}: {exc}", file=sys.stderr)
        return ""


def load_firebase_ai_config() -> dict[str, str] | None:
    if not GOOGLE_SERVICES_FILE.exists():
        return None
    try:
        gs = json.loads(GOOGLE_SERVICES_FILE.read_text(encoding="utf-8"))
        proj = gs["project_info"]["project_id"]
        client = gs["client"][0]
        return {
            "project_id": proj,
            "api_key": client["api_key"][0]["current_key"],
            "app_id": client["client_info"]["mobilesdk_app_id"],
            "package_name": client["client_info"]["android_client_info"]["package_name"],
        }
    except Exception:
        return None


def call_gemini_parts(
    parts: list[dict[str, Any]],
    fb_cfg: dict[str, str] | None,
    gemini_key: str,
    use_json_schema: bool = True,
    use_google_search: bool = False,
    timeout: int = 90,
) -> str:
    schema = {
        "type": "OBJECT",
        "properties": {
            "items": {
                "type": "ARRAY",
                "items": {
                    "type": "OBJECT",
                    "properties": {
                        "title": {"type": "STRING"},
                        "question": {"type": "STRING"},
                        "answer": {"type": "STRING"},
                        "keyPoints": {"type": "ARRAY", "items": {"type": "STRING"}},
                    },
                    "required": ["title", "question", "answer", "keyPoints"],
                },
            }
        },
        "required": ["items"],
    }
    gen_cfg: dict[str, Any] = {
        "temperature": 0.0,
        "maxOutputTokens": 12288,
    }
    if use_json_schema and not use_google_search:
        gen_cfg["responseMimeType"] = "application/json"
        gen_cfg["responseSchema"] = schema

    sys_inst = {"parts": [{"text": ANDROID_SYSTEM_PROMPT}]}
    base_payload: dict[str, Any] = {
        "systemInstruction": sys_inst,
        "contents": [{"role": "user", "parts": parts}],
        "generationConfig": gen_cfg,
    }
    if use_google_search:
        base_payload["tools"] = [{"google_search": {}}]

    targets: list[tuple[str, dict[str, str], dict[str, Any], str]] = []
    if fb_cfg:
        for model, t_level in [("gemini-4-hydrogen", "LOW"), ("gemini-3.5-flash-lite", "MINIMAL")]:
            url = f"https://firebasevertexai.googleapis.com/v1beta/projects/{fb_cfg['project_id']}/models/{model}:generateContent"
            p_copy = json.loads(json.dumps(base_payload))
            p_copy["generationConfig"]["thinkingConfig"] = {"thinkingLevel": t_level}
            headers = {
                "x-goog-api-key": fb_cfg["api_key"],
                "X-Android-Package": fb_cfg["package_name"],
                "X-Firebase-AppId": fb_cfg["app_id"],
            }
            targets.append((url, headers, p_copy, f"Firebase:{model}"))

    recommended_models: list[str] = []
    if gemini_key:
        for model in [
            "gemini-3.8-flash",
            "gemini-4-hydrogen",
            "gemini-3.5-flash-lite",
            "gemini-3-flash-preview",
            "gemini-3.1-flash-lite-preview",
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
        ]:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={urllib.parse.quote(gemini_key)}"
            p_copy = json.loads(json.dumps(base_payload))
            targets.append((url, {}, p_copy, f"GeminiAPI:{model}"))

    idx = 0
    seen_targets: set[str] = {t[0] for t in targets}
    discovered_extra = False
    while idx < len(targets):
        url, hdrs, body, label = targets[idx]
        idx += 1
        retry_variants = [body]
        if use_json_schema and not use_google_search:
            no_schema = json.loads(json.dumps(body))
            no_schema.get("generationConfig", {}).pop("responseMimeType", None)
            no_schema.get("generationConfig", {}).pop("responseSchema", None)
            retry_variants.append(no_schema)
        for v_idx, variant_body in enumerate(retry_variants):
            try:
                resp = http_post_json(url, variant_body, headers=hdrs, timeout=timeout)
                raw_text = "\n".join(
                    p.get("text", "")
                    for p in resp.get("candidates", [{}])[0].get("content", {}).get("parts", [])
                ).strip()
                if raw_text:
                    return raw_text
                break
            except urllib.error.HTTPError as exc:
                err_body = exc.read().decode("utf-8", errors="replace")[:300]
                print(f"Gemini {label} (attempt {idx}) HTTP {exc.code}: {err_body}", file=sys.stderr)
                if exc.code == 400 and v_idx == 0 and len(retry_variants) > 1:
                    continue
                if exc.code in (404, 429) and gemini_key:
                    m_rec = re.search(r"use\s+models/([A-Za-z0-9._-]+)", err_body, re.I)
                    if m_rec:
                        rec_id = m_rec.group(1)
                        rec_url = f"https://generativelanguage.googleapis.com/v1beta/models/{rec_id}:generateContent?key={urllib.parse.quote(gemini_key)}"
                        if rec_url not in seen_targets:
                            seen_targets.add(rec_url)
                            targets.insert(idx, (rec_url, {}, json.loads(json.dumps(base_payload)), f"GeminiAPI:{rec_id}"))
                    if idx >= len(targets) and not discovered_extra:
                        discovered_extra = True
                        try:
                            list_raw = http_get(
                                f"https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key={urllib.parse.quote(gemini_key)}",
                                timeout=20,
                            )
                            for mod in json.loads(list_raw).get("models", []):
                                if "generateContent" not in (mod.get("supportedGenerationMethods") or []):
                                    continue
                                mid = str(mod.get("name", "")).replace("models/", "").strip()
                                low = mid.lower()
                                if "gemini" in low and ("flash" in low or "hydrogen" in low) and not any(
                                    bad in low for bad in ("embedding", "imagen", "image", "banana", "veo", "tts", "audio", "robotics", "aqa", "gemma", "dialog", "native", "customtools", "live")
                                ):
                                    m_url = f"https://generativelanguage.googleapis.com/v1beta/models/{mid}:generateContent?key={urllib.parse.quote(gemini_key)}"
                                    if m_url not in seen_targets:
                                        seen_targets.add(m_url)
                                        recommended_models.append(mid)
                            for mid in recommended_models[:4]:
                                m_url = f"https://generativelanguage.googleapis.com/v1beta/models/{mid}:generateContent?key={urllib.parse.quote(gemini_key)}"
                                targets.append((m_url, {}, json.loads(json.dumps(base_payload)), f"GeminiAPI:{mid}"))
                        except Exception:
                            pass
                if exc.code == 429 and "limit: 0" not in err_body.lower():
                    time.sleep(3)
                break
            except Exception as exc:
                print(f"Gemini {label} (attempt {idx}) skipped: {exc}", file=sys.stderr)
                break
    return ""


def parse_structured_qa_response(
    raw_text: str,
    target_date: str,
    category: str,
) -> list[dict[str, Any]]:
    if not raw_text:
        return []
    cleaned = raw_text.strip()
    if cleaned.startswith("```json"):
        cleaned = cleaned[7:]
    elif cleaned.startswith("```"):
        cleaned = cleaned[3:]
    if cleaned.endswith("```"):
        cleaned = cleaned[:-3]
    cleaned = cleaned.strip()

    items: list[dict[str, Any]] = []
    m = re.search(r"\{[\s\S]*\}", cleaned)
    if m:
        try:
            parsed = json.loads(m.group(0))
            for it in parsed.get("items", []):
                raw_t = re.sub(r"^\d{1,2}[.)]\s*", "", str(it.get("title", "")).replace("**", "").strip())
                q = str(it.get("question", "")).strip()
                a = str(it.get("answer", "")).replace("**", "").strip()
                if len(q) < 8 or not a:
                    continue
                kps = []
                for p in (it.get("keyPoints") or []):
                    cleaned_p = re.sub(r"^[•▪▸\-]+\s*|^\*(?!\*)\s*", "", str(p).strip()).strip()
                    if not cleaned_p:
                        continue
                    if cleaned_p.count("**") % 2 == 1 and "**" in cleaned_p:
                        cleaned_p = "**" + cleaned_p if not cleaned_p.startswith("**") else cleaned_p.replace("**", "", 1)
                    kps.append(f"• {cleaned_p}")
                detail_str = "\n".join(kps) if kps else (
                    str(it.get("detail", "")).strip() or f"• सही उत्तर: **{a}**"
                )
                num = len(items) + 1
                cand_item = {
                    "id": f"ai_{target_date}_{category}_{num}",
                    "title": f"{num}. {raw_t or q.replace('?', '')[:70]}",
                    "question": q[:1000],
                    "answer": a[:500],
                    "detail": detail_str[:3500],
                }
                if not is_corrupted_item(cand_item):
                    items.append(cand_item)
        except Exception as exc:
            print(f"JSON parse fallback for {target_date}_{category}: {exc}", file=sys.stderr)

    if not items and "प्रश्न" in raw_text and "उत्तर" in raw_text:
        fallback_recs = parse_share_turns_to_records([f"तारीख: {target_date}\n{raw_text}"], int(target_date[:4]))
        if fallback_recs:
            items = fallback_recs[0].get("items", [])
    return items


def split_transcript_chunks(text: str, max_chars: int = 18000) -> list[str]:
    if len(text) <= max_chars:
        return [text]
    chunks: list[str] = []
    start = 0
    while start < len(text):
        raw_end = min(start + max_chars, len(text))
        if raw_end < len(text):
            nl = text.rfind("\n", start + max_chars // 2, raw_end)
            sp = text.rfind(" ", start + max_chars // 2, raw_end)
            end = nl if nl > 0 else (sp if sp > 0 else raw_end)
        else:
            end = raw_end
        piece = text[start:end].strip()
        if piece:
            chunks.append(piece)
        start = raw_end if end <= start else end
    return chunks or [text]


def verify_qa_items_with_gemini(
    items: list[dict[str, Any]],
    video_url: str,
    target_date: str,
    category: str,
    fb_cfg: dict[str, str] | None,
    gemini_key: str,
) -> list[dict[str, Any]]:
    if not items:
        return items
    cat_label = CHANNELS[category]["labelHi"]
    draft_lines = []
    for idx, item in enumerate(items, start=1):
        draft_lines.append(f"{idx}. शीर्षक: {item['title']}")
        draft_lines.append(f"प्रश्न: {item['question']}")
        draft_lines.append(f"उत्तर: {item['answer']}")
        if item.get("detail"):
            draft_lines.append(f"मुख्य बिंदु: {item['detail']}")
        draft_lines.append("")

    verify_prompt = (
        f"तारीख: {target_date} | श्रेणी: {cat_label}\n"
        "महत्वपूर्ण निर्देश: प्रत्येक प्रश्न में दिए गए गाँव, तहसील, जिला, व्यक्ति का नाम, पुरस्कार और तारीख को Google Search से अवश्य सत्यापित करें। यदि कोई गाँव गलत जिले से जुड़ा हो (जैसे लाम्पोलाई को जैसलमेर की जगह सही जिला नागौर), तो उसे सही करके ही लिखें।\n"
        + (f"YouTube क्लास लिंक: {video_url}\n" if video_url else "")
        + "नीचे दिए गए करंट अफेयर प्रश्न-उत्तरों के सभी तथ्यों (व्यक्ति का नाम, गाँव, जिला, स्थान, पुरस्कार, तारीख और आंकड़े) को Google Search से क्रॉस-चेक करें।\n"
        + "यदि कोई गाँव/जिला/नाम YouTube ऑटो-कैप्शन त्रुटि के कारण गलत हो, तो उसे सही करें; अन्यथा ज्यों का त्यों रखें।\n"
        + 'आउटपुट केवल मान्य JSON में दें: {"items":[{"title":"...","question":"...","answer":"...","keyPoints":["..."]}]}\n\n'
        + "\n".join(draft_lines)
    )
    raw = call_gemini_parts(
        parts=[{"text": verify_prompt}],
        fb_cfg=fb_cfg,
        gemini_key=gemini_key,
        use_json_schema=False,
        use_google_search=True,
        timeout=55,
    )
    verified = parse_structured_qa_response(raw, target_date, category)
    return verified if len(verified) >= max(2, len(items) // 2) else items


def generate_via_gemini_ai(
    target_date: str,
    category: str,
    class_info: dict[str, str],
    fb_cfg: dict[str, str] | None,
    gemini_key: str,
) -> dict[str, Any] | None:
    if not fb_cfg and not gemini_key:
        return None
    video_title = (class_info.get("title") or "").strip()
    video_url = normalize_youtube_url(class_info.get("videoUrl") or "")
    author = (class_info.get("author") or CHANNELS[category]["handle"]).strip()
    desc = re.sub(r"\s+", " ", re.sub(r"https?://\S+", "", class_info.get("description") or "")).strip()[:1500]
    transcript = (class_info.get("transcriptSnippet") or "").strip()
    is_revision = is_revision_or_maha_revision_class(video_title)

    category_scope = {
        (True, "rajasthan"): "राजस्थान करंट अफेयर (रिवीजन / महारिवीजन क्लास — शुरुआत से अंत तक सभी प्रश्न शामिल करें)",
        (True, "national_international"): "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (रिवीजन / महारिवीजन क्लास — शुरुआत से अंत तक सभी पढ़ाए गए प्रश्न शामिल करें)",
        (False, "rajasthan"): "राजस्थान करंट अफेयर (क्लास में पढ़ाए गए राजस्थान के सभी प्रमुख करंट अफेयर प्रश्न)",
        (False, "national_international"): "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर (वीडियो में ठीक 20 मिनट के बाद चर्चा किए गए प्रमुख प्रश्न)",
    }[(is_revision, category)]

    items: list[dict[str, Any]] = []

    # Path A: Chunked YouTube Hindi Transcript (exact Android logic)
    if len(transcript) >= 250:
        limit = 52000 if is_revision else 28000
        chunks = split_transcript_chunks(transcript[:limit], max_chars=18000)
        seen_qs: set[str] = set()
        for idx, chunk in enumerate(chunks):
            if idx > 0:
                time.sleep(8)
            user_prompt = (
                f"तारीख: {target_date}\n"
                f"श्रेणी: {category_scope}\n"
                f"क्लास शीर्षक: {video_title}\n"
                f"चैनल: {author}\n"
                + (f"भाग: {idx + 1} / {len(chunks)}\n" if len(chunks) > 1 else "")
                + f"\nमुख्य कार्य:\n{prompt_instruction_for_category(category, is_revision)}\n\n"
                + f"--- क्लास हिंदी ट्रांसक्रिप्ट (केवल इसी से तथ्य लें) ---\n{chunk}\n\n"
                + (
                    "महत्वपूर्ण: चूंकि यह रिवीजन/महारिवीजन क्लास है, इसलिए ट्रांसक्रिप्ट में पढ़ाए गए प्रत्येक प्रश्न को शामिल करें। कोई अनुमानित या काल्पनिक तथ्य न जोड़ें।"
                    if is_revision
                    else "महत्वपूर्ण: केवल ऊपर दिए गए ट्रांसक्रिप्ट में पढ़ाए गए वास्तविक करंट अफेयर प्रश्न-उत्तर और बोल्ड मुख्य बिंदु ही बनाएं। कोई अनुमानित या काल्पनिक तथ्य न जोड़ें।"
                )
            )
            raw = call_gemini_parts([{"text": user_prompt}], fb_cfg, gemini_key, use_json_schema=True, timeout=75)
            for it in parse_structured_qa_response(raw, target_date, category):
                qk = it["question"].strip().lower()
                if qk not in seen_qs:
                    seen_qs.add(qk)
                    items.append(it)

    # Path B: Direct YouTube Video Understanding via fileData (`video/mp4`) — identical to Android!
    if not items and video_url:
        print(f"Running Path B (Direct YouTube fileData) for {target_date}_{category}: {video_url}")
        if is_revision:
            tail_rule = "महत्वपूर्ण: यह रिवीजन / महारिवीजन क्लास है। वीडियो में 00:00 से अंत तक पढ़ाए गए सभी करंट अफेयर्स प्रश्नों को बिना एक भी प्रश्न छोड़े शामिल करें। केवल वीडियो में वास्तव में पढ़ाए गए तथ्य ही लिखें।"
        elif category == "national_international":
            tail_rule = "महत्वपूर्ण: वीडियो के शुरुआती 20 मिनट (00:00 से 20:00) का परिचय व पुराना रिवीजन छोड़कर, ठीक 20:00 के बाद पढ़ाए गए आज के सभी प्रमुख करंट अफेयर्स प्रश्नों को पूरी डिटेल के साथ बना कर दो। केवल वीडियो में पढ़ाए गए वास्तविक तथ्य ही लिखें।"
        else:
            tail_rule = "महत्वपूर्ण: इस राजस्थान करंट अफेयर क्लास वीडियो में शुरुआत से अंत तक पढ़ाए गए सभी प्रमुख प्रश्नों की सूची थोड़ी डिटेल में बना कर दो। केवल वीडियो में पढ़ाए गए वास्तविक तथ्य ही लिखें।"

        direct_video_prompt = (
            f"तारीख: {target_date}\n"
            f"श्रेणी: {category_scope}\n"
            + (f"क्लास शीर्षक: {video_title}\n" if video_title else "")
            + (f"चैनल: {author}\n" if author else "")
            + f"\nमुख्य कार्य:\n{prompt_instruction_for_category(category, is_revision)}\n\n"
            + tail_rule
        )
        parts = [
            {"fileData": {"fileUri": video_url}},
            {"text": direct_video_prompt},
        ]
        raw = call_gemini_parts(parts, fb_cfg, gemini_key, use_json_schema=True, timeout=110)
        if not raw:
            parts_with_mime = [
                {"fileData": {"mimeType": "video/mp4", "fileUri": video_url}},
                {"text": direct_video_prompt},
            ]
            raw = call_gemini_parts(parts_with_mime, fb_cfg, gemini_key, use_json_schema=True, timeout=110)
        items = parse_structured_qa_response(raw, target_date, category)

    # Path C: Grounded Google Search ONLY scoped to this Utkarsh class (if Path A & B failed)
    if not items and (video_url or video_title):
        print(f"Running Path C (Class-scoped Google Search) for {target_date}_{category}")
        cat_label = CHANNELS[category]["labelHi"]
        search_prompt = (
            f"तारीख: {target_date}\n"
            f"श्रेणी: {cat_label}\n"
            + (f"यूट्यूब क्लास शीर्षक: {video_title}\n" if video_title else "")
            + (f"चैनल: {author}\n" if author else "")
            + (f"क्लास लिंक: {video_url}\n" if video_url else "")
            + (f"क्लास विवरण: {desc}\n" if desc else "")
            + f"\nमुख्य कार्य:\n{prompt_instruction_for_category(category, is_revision)}\n\n"
            + f"Google Search का उपयोग करके उपरोक्त तारीख ({target_date}) और इस Utkarsh क्लास ({video_title}) के सत्यापित, वास्तविक करंट अफेयर्स प्रश्न-उत्तर ही लिखें। कोई भी काल्पनिक या असत्यापित तथ्य न लिखें।\n"
            + "आउटपुट केवल नीचे दिए गए 4-लाइन हिंदी फ़ॉर्मेट में दें (बिना किसी अतिरिक्त भूमिका या लिंक के):\n"
            + "1. संक्षिप्त हिंदी शीर्षक\n"
            + "प्रश्न: स्पष्ट प्रतियोगी परीक्षा प्रश्न?\n"
            + "उत्तर: सटीक संक्षिप्त उत्तर\n"
            + "विवरण: • **प्रमुख तथ्य 1** • **प्रमुख तथ्य 2**"
        )
        raw = call_gemini_parts(
            [{"text": search_prompt}],
            fb_cfg,
            gemini_key,
            use_json_schema=False,
            use_google_search=True,
            timeout=70,
        )
        items = parse_structured_qa_response(raw, target_date, category)

    if not items:
        return None

    # Re-number cleanly
    for idx, it in enumerate(items, start=1):
        clean_t = re.sub(r"^\d{1,2}[.)]\s*", "", it["title"]).strip()
        it["id"] = f"ai_{target_date}_{category}_{idx}"
        it["title"] = f"{idx}. {clean_t or it['question'][:70]}"

    # Pass 2: Google Search fact verification
    items = verify_qa_items_with_gemini(items, video_url, target_date, category, fb_cfg, gemini_key)
    for idx, it in enumerate(items, start=1):
        clean_t = re.sub(r"^\d{1,2}[.)]\s*", "", it["title"]).strip()
        it["id"] = f"ai_{target_date}_{category}_{idx}"
        it["title"] = f"{idx}. {clean_t or it['question'][:70]}"

    return {
        "id": f"{target_date}_{category}",
        "date": target_date,
        "category": category,
        "videoUrl": video_url,
        "createdAt": int(now_ist().timestamp() * 1000),
        "updatedAt": int(now_ist().timestamp() * 1000),
        "engineVersion": ENGINE_VERSION,
        "source": "youtube_video_ai",
        "items": items[: (35 if is_revision else 15)],
    }


def main() -> int:
    current = now_ist()
    cutoff_date = (current.date() - dt.timedelta(days=5)).strftime("%Y-%m-%d")
    recent_dates = {
        (current.date() - dt.timedelta(days=offset)).strftime("%Y-%m-%d")
        for offset in range(7)
    }

    existing_data: dict[str, Any] = {"updatedAtIst": format_ist_label(current), "records": [], "classes": {}}
    if DATA_FILE.exists():
        try:
            existing_data = json.loads(DATA_FILE.read_text(encoding="utf-8"))
        except Exception:
            pass

    by_id: dict[str, dict[str, Any]] = {}
    for rec in existing_data.get("records", []):
        if isinstance(rec, dict) and rec.get("id") and rec.get("items"):
            # Preserve curated gemini_share / dec 10-14 records or engineVersion >= 2 AI records;
            # drop/replace old v1 generic web-scraped AI records so real YouTube video Q&As replace them.
            first_id = str(rec["items"][0].get("id", "")) if rec["items"] else ""
            is_old_ai_v1 = first_id.startswith("ai_") and int(rec.get("engineVersion", 1)) < ENGINE_VERSION
            if not is_old_ai_v1:
                by_id[rec["id"]] = rec

    classes_catalog: dict[str, dict[str, str]] = dict(existing_data.get("classes", {}) or {})

    # 1. Pull curated Gemini Share snapshot batches if still active
    share_texts = fetch_gemini_share_texts(DEFAULT_SHARE_URL, recent_dates)
    for rec in parse_share_turns_to_records(share_texts, current.year):
        prev = by_id.get(rec["id"])
        if prev is None or len(rec["items"]) >= len(prev.get("items", [])):
            by_id[rec["id"]] = rec

    # 2. Target recent 3 days (today, yesterday, day before) obeying 8:00 AM / 7:00 PM IST schedule
    ist_minutes = current.hour * 60 + current.minute
    check_targets: list[tuple[str, str]] = []
    for day_offset in range(0, 3):
        d_obj = current.date() - dt.timedelta(days=day_offset)
        d_str = d_obj.strftime("%Y-%m-%d")
        if day_offset == 0:
            if ist_minutes >= 8 * 60:
                check_targets.append((d_str, "national_international"))
            if d_obj.weekday() != 6 and ist_minutes >= 19 * 60:
                check_targets.append((d_str, "rajasthan"))
        else:
            check_targets.append((d_str, "national_international"))
            if d_obj.weekday() != 6:
                check_targets.append((d_str, "rajasthan"))

    for t_date, cat in check_targets:
        key = f"{t_date}_{cat}"
        existing_cls = classes_catalog.get(key)
        needs_discovery = (
            not existing_cls
            or not existing_cls.get("videoUrl")
        )
        if needs_discovery:
            cand = discover_utkarsh_class(cat, t_date)
            if cand:
                v_title, v_url, v_desc, v_author, tracks = cand
                min_ms = resolve_transcript_start_offset_ms(cat, v_title)
                transcript = fetch_caption_text(v_url, min_ms, prefetched_tracks=tracks)
                classes_catalog[key] = {
                    "date": t_date,
                    "category": cat,
                    "title": v_title,
                    "videoUrl": v_url,
                    "author": v_author,
                    "description": v_desc[:1500],
                    "transcriptSnippet": transcript[:55000],
                }
        elif not existing_cls.get("transcriptSnippet") and existing_cls.get("videoUrl"):
            v_title = existing_cls.get("title", "")
            v_url = existing_cls["videoUrl"]
            min_ms = resolve_transcript_start_offset_ms(cat, v_title)
            transcript = fetch_caption_text(v_url, min_ms)
            if transcript:
                existing_cls["transcriptSnippet"] = transcript[:55000]

    # 3. Synthesize missing/outdated recent dates via Firebase AI Logic + YouTube fileData / GEMINI_API_KEY
    fb_cfg = load_firebase_ai_config()
    gemini_key = os.environ.get("GEMINI_API_KEY", "").strip()
    generated_count = 0
    for t_date, cat in check_targets:
        key = f"{t_date}_{cat}"
        existing_rec = by_id.get(key)
        needs_gen = existing_rec is None or int(existing_rec.get("engineVersion", 1)) < ENGINE_VERSION
        if needs_gen and key in classes_catalog:
            if generated_count > 0:
                time.sleep(3)
            cls_info = classes_catalog[key]
            gen = generate_via_gemini_ai(t_date, cat, cls_info, fb_cfg, gemini_key)
            if gen:
                by_id[gen["id"]] = gen
                generated_count += 1
                print(f"Generated {len(gen['items'])} Q&As for {key} (source={gen.get('source')})")

    # Retain 5-day window + starter reference (2026-12-10)
    kept_records = [
        rec
        for rec in by_id.values()
        if rec.get("isStarter") or rec.get("date") == "2026-12-10" or str(rec.get("date", "")) >= cutoff_date
    ]
    kept_records.sort(key=lambda r: (str(r.get("date", "")), str(r.get("category", ""))), reverse=True)

    kept_classes = {
        k: {ck: cv for ck, cv in v.items() if ck != "description"}
        for k, v in classes_catalog.items()
        if str(v.get("date", "")) >= cutoff_date
    }

    output = {
        "updatedAtIst": format_ist_label(current),
        "engineVersion": ENGINE_VERSION,
        "records": kept_records,
        "classes": kept_classes,
    }
    DATA_FILE.parent.mkdir(parents=True, exist_ok=True)
    DATA_FILE.write_text(json.dumps(output, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Synced {len(kept_records)} records and {len(kept_classes)} classes into {DATA_FILE}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
