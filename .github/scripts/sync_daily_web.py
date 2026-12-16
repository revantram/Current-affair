#!/usr/bin/env python3
"""Synchronizes docs/data/latest.json for the GitHub Pages web app.

Sources:
1. Shared Gemini chat snapshot (https://share.gemini.google/gqng4O7Qce8k)
   via redirected WIZ tokens + batchexecute ujx1Bf RPC ([null, share_id])
   and HTML script string extraction.
2. Official Utkarsh YouTube RSS + /streams + youtubei/v1/search discovery
   plus Innertube Hindi captions when accessible.
3. Grounded web news context (Utkarsh Classes Current Affairs portal,
   Prabhat Khabar daily Hindi Current Affairs, and date-filtered Google News
   Hindi/Rajasthan RSS).
4. Firebase AI Logic (gemini-4-hydrogen -> gemini-3.5-flash-lite using
   app/google-services.json) or GEMINI_API_KEY env fallback to synthesize
   structured 4-line Hindi Current Affairs Q&As cleanly matching the Android app.
"""

from __future__ import annotations

import datetime as dt
import email.utils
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

IST_OFFSET = dt.timedelta(hours=5, minutes=30)
IST_TZ = dt.timezone(IST_OFFSET)

CHANNELS = {
    "national_international": {
        "id": "UC_yuiK5r5fo4i2orrgvub5A",
        "handle": "@UTKARSHCLASSES13",
    },
    "rajasthan": {
        "id": "UCxqCowPF4OO0AN17m12Nr0g",
        "handle": "@utkarshrajasthanexams",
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

SHORT_MONTH_NAMES = [
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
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
    url: str, payload: dict[str, Any], headers: dict[str, str] | None = None, timeout: int = 45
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
                    current_item["detail"] = f"• मुख्य बिंदु एवं नोट्स\n• {tail}"
            elif current_item is not None and current_item["answer"]:
                pt = cleaned.strip()
                if pt and not pt.startswith("(अन्य") and not yt and not ln.startswith("---"):
                    if not current_item["detail"]:
                        current_item["detail"] = f"• मुख्य बिंदु एवं नोट्स\n• {pt}"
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
                    "items": items,
                }
    return list(records_by_key.values())


def is_eligible_utkarsh_title(title: str, category: str) -> bool:
    low = title.lower()
    if any(b in low for b in ("#shorts", "shorts", "promo", "trailer", "teaser", "course launch", "offer alert")):
        return False
    if category == "rajasthan":
        return any(k in low for k in ("current affair", "करंट", "करेंट", "rajasthan current"))
    return any(k in low for k in ("current affair", "करंट", "करेंट", "फूल पत्ती", "kumar gaurav"))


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
        chunks = re.split(r'"(?:videoRenderer|gridVideoRenderer|videoWithContextRenderer|lockupViewModel)":\{', html)[1:40]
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
    out: list[str | tuple[str, str, str, str]] = []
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
    return out  # type: ignore[return-value]


def discover_utkarsh_class(category: str, target_date: str) -> tuple[str, str, str] | None:
    cfg = CHANNELS[category]
    pool = (
        fetch_rss_entries(cfg["id"])
        + fetch_stream_entries(cfg["handle"])
        + fetch_innertube_search_entries(category, target_date)
    )
    year = int(target_date[:4])
    seen: set[str] = set()
    best_fallback: tuple[str, str, str] | None = None
    for vid, title, pub_date, desc_txt in pool:
        if not vid or vid in seen or not is_eligible_utkarsh_title(title, category):
            continue
        seen.add(vid)
        title_dates = extract_all_dates_from_text(title, year)
        watch_url = f"https://www.youtube.com/watch?v={vid}"
        if target_date in title_dates:
            return title, watch_url, desc_txt
        if not title_dates and pub_date == target_date and best_fallback is None:
            best_fallback = (title, watch_url, desc_txt)
    return best_fallback


def fetch_caption_text(video_url: str, min_start_ms: int) -> str:
    vid_m = re.search(r"v=([A-Za-z0-9_-]{6,})", video_url)
    if not vid_m:
        return ""
    vid = vid_m.group(1)
    tracks: list[dict[str, Any]] = []
    try:
        watch_html = http_get(f"https://www.youtube.com/watch?v={vid}", timeout=20)
        m = re.search(r"var\s+ytInitialPlayerResponse\s*=\s*(\{.*?\});\s*(?:</script>|var\s+)", watch_html, re.S)
        if m:
            pr = json.loads(m.group(1))
            tracks = (
                pr.get("captions", {})
                .get("playerCaptionsTracklistRenderer", {})
                .get("captionTracks", [])
            )
    except Exception:
        pass

    if not tracks:
        try:
            player = http_post_json(
                "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                {
                    "videoId": vid,
                    "context": {
                        "client": {
                            "clientName": "IOS",
                            "clientVersion": "19.45.4",
                            "deviceMake": "Apple",
                            "deviceModel": "iPhone16,2",
                            "hl": "hi",
                            "gl": "IN",
                        }
                    },
                    "contentCheckOk": True,
                    "racyCheckOk": True,
                },
                headers={"User-Agent": "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X)"},
                timeout=20,
            )
            tracks = (
                player.get("captions", {})
                .get("playerCaptionsTracklistRenderer", {})
                .get("captionTracks", [])
            )
        except Exception as exc:
            print(f"Caption fetch skipped for {vid}: {exc}", file=sys.stderr)

    if not tracks:
        return ""
    try:
        chosen = next((t for t in tracks if str(t.get("languageCode", "")).startswith("hi")), tracks[0])
        cap_url = str(chosen.get("baseUrl", "")).replace("\\u0026", "&")
        if not cap_url:
            return ""
        sep = "&" if "?" in cap_url else "?"
        json3 = json.loads(http_get(f"{cap_url}{sep}fmt=json3", timeout=20))
        words: list[str] = []
        for ev in json3.get("events", []):
            if ev.get("tStartMs", 0) < min_start_ms:
                continue
            for seg in ev.get("segs", []):
                w = str(seg.get("utf8", "")).replace("\n", " ").strip()
                if w and w not in ("[संगीत]", "[Music]"):
                    words.append(w)
        return " ".join(words)[:40000]
    except Exception as exc:
        print(f"Caption download skipped for {vid}: {exc}", file=sys.stderr)
        return ""


def _strip_tags(s: str) -> str:
    txt = re.sub(r"<[^>]+>", " ", s or "")
    return re.sub(r"\s+", " ", htmllib.unescape(txt)).strip()


def fetch_utkarsh_portal_headlines(target_date: str, category: str) -> list[str]:
    """Extracts official dated headlines directly from https://www.utkarsh.com/current-affairs."""
    y, m, d = [int(x) for x in target_date.split("-")]
    date_tokens = [
        f"{d:02d} {SHORT_MONTH_NAMES[m - 1]} {y}",
        f"{d} {SHORT_MONTH_NAMES[m - 1]} {y}",
    ]
    urls = (
        ["https://www.utkarsh.com/current-affairs/state"]
        if category == "rajasthan"
        else [
            "https://www.utkarsh.com/current-affairs/national",
            "https://www.utkarsh.com/current-affairs/international",
        ]
    )
    found: list[str] = []
    for url in urls:
        try:
            raw = http_get(url, timeout=18)
            texts = [_strip_tags(x) for x in re.findall(r">([^<]{3,220})<", raw)]
            for idx, txt in enumerate(texts):
                if not any(tok in txt for tok in date_tokens):
                    continue
                window = " | ".join(
                    t for t in texts[max(0, idx - 1) : min(len(texts), idx + 4)]
                    if t and not t.startswith(".css-")
                )
                if category == "rajasthan" and "rajasthan" not in window.lower() and "राजस्थान" not in window:
                    continue
                if window and window not in found:
                    found.append(window)
        except Exception as exc:
            print(f"Utkarsh portal fetch skipped for {url}: {exc}", file=sys.stderr)
    return found[:12]


def fetch_prabhat_khabar_daily_hindi(target_date: str) -> str:
    """Fetches Prabhat Khabar's structured Hindi 'Today Current Affairs' article for target_date."""
    y, m, d = [int(x) for x in target_date.split("-")]
    month_en = ENGLISH_MONTH_NAMES[m - 1].lower()
    slug_variants = [f"{d}-{month_en}", f"{d:02d}-{month_en}"]
    try:
        index_html = http_get("https://www.prabhatkhabar.com/education/current-affairs", timeout=18)
        hrefs = re.findall(
            r'href="(https://www\.prabhatkhabar\.com/education/(?:current-affairs/)?[^"]*current-affairs[^"]*)"',
            index_html,
            re.I,
        )
        matched_url = next(
            (h for h in hrefs if any(sv in h.lower() for sv in slug_variants)),
            "",
        )
        if not matched_url:
            return ""
        article_html = http_get(matched_url, timeout=18)
        chunks = re.findall(r">([^<]{30,900})<", article_html)
        hindi_lines: list[str] = []
        for raw_c in chunks:
            txt = _strip_tags(raw_c)
            if len(re.findall(r"[\u0900-\u097F]", txt)) < 12:
                continue
            if any(
                skip in txt
                for skip in (
                    "Google पर पसंदीदा",
                    "ताजा खबरें अपने मोबाइल",
                    "व्हाट्सएप चैनल",
                    "फेसबुक पेज",
                    "देश-दुनिया में हर दिन कई महत्वपूर्ण",
                )
            ):
                continue
            if txt not in hindi_lines:
                hindi_lines.append(txt)
        return "\n".join(hindi_lines[:45])[:12000]
    except Exception as exc:
        print(f"Prabhat Khabar daily fetch skipped for {target_date}: {exc}", file=sys.stderr)
        return ""


def fetch_google_news_hindi_context(target_date: str, category: str) -> list[str]:
    """Fetches date-matched Hindi headlines from Google News RSS for verified grounding."""
    y, m, d = [int(x) for x in target_date.split("-")]
    target_dt = dt.date(y, m, d)
    queries = (
        [
            f'("राजस्थान" OR "भजनलाल शर्मा" OR "जयपुर" OR "RPSC" OR "जोधपुर" OR "उदयपुर")',
            'site:drishtiias.com राजस्थान',
        ]
        if category == "rajasthan"
        else [
            f'("करेंट अफेयर्स" OR "Current Affairs") ("{d} {ENGLISH_MONTH_NAMES[m-1]}" OR "{d} दिसंबर")',
            '("GK Today" OR "Drishti IAS") (भारत OR रक्षा OR विज्ञान OR पुरस्कार OR सम्मेलन OR नियुक्ति)',
        ]
    )
    lines: list[str] = []
    seen_titles: set[str] = set()
    for q in queries:
        url = "https://news.google.com/rss/search?q=" + urllib.parse.quote(q) + "&hl=hi&gl=IN&ceid=IN:hi"
        try:
            raw = http_get(url, timeout=18)
            root = ET.fromstring(raw)
            for it in root.findall(".//item"):
                title = _strip_tags(it.findtext("title") or "")
                pub_raw = (it.findtext("pubDate") or "").strip()
                if not title or title in seen_titles:
                    continue
                if pub_raw:
                    try:
                        pub_dt = email.utils.parsedate_to_datetime(pub_raw).astimezone(IST_TZ).date()
                        if abs((target_dt - pub_dt).days) > 2:
                            continue
                    except Exception:
                        pass
                # Skip horoscopes, weather & school holiday clickbait
                if any(b in title.lower() for b in ("rashifal", "राशिफल", "कोहरे", "मौसम", "school holiday", "लव राशिफल")):
                    continue
                seen_titles.add(title)
                lines.append(f"- {title}")
                if len(lines) >= 22:
                    return lines
        except Exception as exc:
            print(f"GNews RSS skipped: {exc}", file=sys.stderr)
    return lines


def gather_grounded_context(
    target_date: str, category: str, class_info: dict[str, str]
) -> str:
    parts: list[str] = []
    transcript = (class_info.get("transcriptSnippet") or "").strip()
    if transcript:
        parts.append(f"=== YouTube क्लास ट्रांसक्रिप्ट ===\n{transcript[:14000]}")
    desc = (class_info.get("description") or "").strip()
    if desc:
        clean_desc = re.sub(r"https?://\S+", "", desc)
        clean_desc = re.sub(r"\s+", " ", clean_desc).strip()
        if clean_desc:
            parts.append(f"=== YouTube क्लास विवरण ===\n{clean_desc[:1500]}")

    utk = fetch_utkarsh_portal_headlines(target_date, category)
    if utk:
        parts.append("=== Utkarsh Classes पोर्टल मुख्य बिंदु ===\n" + "\n".join(f"- {x}" for x in utk))

    if category == "national_international":
        pk = fetch_prabhat_khabar_daily_hindi(target_date)
        if pk:
            parts.append(f"=== दैनिक करेंट अफेयर्स हिंदी बुलेटिन ({target_date}) ===\n{pk}")

    gnews = fetch_google_news_hindi_context(target_date, category)
    if gnews:
        parts.append("=== सत्यापित ताज़ा समाचार हेडलाइंस ===\n" + "\n".join(gnews))

    return "\n\n".join(parts)[:24000]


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


def call_gemini_generate(
    prompt: str,
    fb_cfg: dict[str, str] | None,
    gemini_key: str,
    use_json_schema: bool = True,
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
        "maxOutputTokens": 8192,
    }
    if use_json_schema:
        gen_cfg["responseMimeType"] = "application/json"
        gen_cfg["responseSchema"] = schema

    targets: list[tuple[str, dict[str, str], dict[str, Any]]] = []
    if fb_cfg:
        for model, t_level in [("gemini-4-hydrogen", "LOW"), ("gemini-3.5-flash-lite", "MINIMAL")]:
            url = f"https://firebasevertexai.googleapis.com/v1beta/projects/{fb_cfg['project_id']}/models/{model}:generateContent"
            cfg_copy = {**gen_cfg, "thinkingConfig": {"thinkingLevel": t_level}}
            headers = {
                "x-goog-api-key": fb_cfg["api_key"],
                "X-Android-Package": fb_cfg["package_name"],
                "X-Firebase-AppId": fb_cfg["app_id"],
            }
            targets.append((url, headers, {"contents": [{"role": "user", "parts": [{"text": prompt}]}], "generationConfig": cfg_copy}))

    if gemini_key:
        for model in ["gemini-3.5-flash-lite", "gemini-2.5-flash"]:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={urllib.parse.quote(gemini_key)}"
            targets.append((url, {}, {"contents": [{"parts": [{"text": prompt}]}], "generationConfig": gen_cfg}))

    for idx, (url, hdrs, body) in enumerate(targets):
        try:
            resp = http_post_json(url, body, headers=hdrs, timeout=65)
            raw_text = "\n".join(
                p.get("text", "")
                for p in resp.get("candidates", [{}])[0].get("content", {}).get("parts", [])
            ).strip()
            if raw_text:
                return raw_text
        except urllib.error.HTTPError as exc:
            err_body = exc.read().decode("utf-8", errors="replace")[:200]
            print(f"Gemini attempt {idx + 1} HTTP {exc.code}: {err_body}", file=sys.stderr)
            if exc.code == 429:
                time.sleep(4)
        except Exception as exc:
            print(f"Gemini attempt {idx + 1} skipped: {exc}", file=sys.stderr)
    return ""


def generate_via_gemini_ai(
    target_date: str,
    category: str,
    class_info: dict[str, str],
    fb_cfg: dict[str, str] | None,
    gemini_key: str,
) -> dict[str, Any] | None:
    if not fb_cfg and not gemini_key:
        return None
    video_title = class_info.get("title", "")
    video_url = class_info.get("videoUrl", "")
    grounded = gather_grounded_context(target_date, category, class_info)
    if not grounded or len(grounded) < 120:
        print(f"Insufficient grounded source text for {target_date}_{category}", file=sys.stderr)
        return None

    cat_hi = (
        "राजस्थान करंट अफेयर्स (RPSC/RAS/REET/Patwar — केवल राजस्थान राज्य से जुड़ी योजनाएं, नियुक्तियां, परियोजनाएं, पुरस्कार व समाचार)"
        if category == "rajasthan"
        else "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स (SSC/UPSC/Railway — Utkarsh Kumar Gaurav Sir स्तर के प्रमुख प्रश्न)"
    )
    prompt = (
        f"आप प्रतियोगी परीक्षाओं के विशेषज्ञ हिंदी करंट अफेयर शिक्षक हैं।\n"
        f"तारीख: {target_date}\n"
        f"श्रेणी: {cat_hi}\n"
        + (f"क्लास शीर्षक: {video_title}\n" if video_title else "")
        + "\nनियम:\n"
        "1. नीचे दिए गए सत्यापित संदर्भ स्रोतों से ही परीक्षा-उपयोगी 8 से 10 प्रमुख करंट अफेयर प्रश्न-उत्तर बनाएं। कोई काल्पनिक या असत्यापित तथ्य न जोड़ें।\n"
        "2. प्रत्येक प्रश्न का उत्तर अति-संक्षिप्त (1 से 5 शब्द — नाम, स्थान, तिथि या आंकड़ा) रखें ताकि आसानी से याद व MCQ बन सके।\n"
        "3. keyPoints में 2 से 3 संक्षिप्त मुख्य बिंदु दें और प्रमुख नाम/स्थान/आंकड़े को **bold** में लिखें।\n"
        "4. केवल शुद्ध देवनागरी हिंदी का प्रयोग करें (कोई राशिफल, मौसम या विज्ञापन शामिल न करें)।\n\n"
        f"{grounded}"
    )

    raw_text = call_gemini_generate(prompt, fb_cfg, gemini_key, use_json_schema=True)
    if not raw_text:
        return None

    items: list[dict[str, Any]] = []
    m = re.search(r"\{[\s\S]*\}", raw_text)
    if m:
        try:
            parsed = json.loads(m.group(0))
            for idx, it in enumerate(parsed.get("items", []), start=1):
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
                detail_str = ("• मुख्य बिंदु एवं नोट्स\n" + "\n".join(kps)) if kps else (
                    "• मुख्य बिंदु एवं नोट्स\n• " + str(it.get("detail", "")).strip()
                    if str(it.get("detail", "")).strip()
                    else f"• मुख्य बिंदु एवं नोट्स\n• सही उत्तर: **{a}**"
                )
                cand_item = {
                    "id": f"ai_{target_date}_{category}_{idx}",
                    "title": f"{idx}. {raw_t or q[:65]}",
                    "question": q,
                    "answer": a,
                    "detail": detail_str,
                }
                if not is_corrupted_item(cand_item):
                    items.append(cand_item)
        except Exception as exc:
            print(f"JSON parse fallback for {target_date}_{category}: {exc}", file=sys.stderr)

    if not items and "प्रश्न" in raw_text and "उत्तर" in raw_text:
        fallback_recs = parse_share_turns_to_records([f"तारीख: {target_date}\n{raw_text}"], int(target_date[:4]))
        if fallback_recs:
            items = fallback_recs[0].get("items", [])

    if not items:
        return None
    return {
        "id": f"{target_date}_{category}",
        "date": target_date,
        "category": category,
        "videoUrl": video_url,
        "createdAt": int(now_ist().timestamp() * 1000),
        "items": items[:12],
    }


def main() -> int:
    current = now_ist()
    today_str = current.strftime("%Y-%m-%d")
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
            by_id[rec["id"]] = rec

    classes_catalog: dict[str, dict[str, str]] = dict(existing_data.get("classes", {}) or {})

    # 1. Pull curated Gemini Share snapshot batches (Dec 10–14 etc.)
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
        if key not in classes_catalog:
            cand = discover_utkarsh_class(cat, t_date)
            if cand:
                v_title, v_url, v_desc = cand
                min_ms = 0 if (cat == "rajasthan" or "रिवीजन" in v_title.lower() or "revision" in v_title.lower()) else 20 * 60 * 1000
                transcript = fetch_caption_text(v_url, min_ms)
                classes_catalog[key] = {
                    "date": t_date,
                    "category": cat,
                    "title": v_title,
                    "videoUrl": v_url,
                    "description": v_desc[:1500],
                    "transcriptSnippet": transcript[:14000],
                }

    # 3. Synthesize missing recent dates via Firebase AI Logic (or GEMINI_API_KEY)
    fb_cfg = load_firebase_ai_config()
    gemini_key = os.environ.get("GEMINI_API_KEY", "").strip()
    generated_count = 0
    for t_date, cat in check_targets:
        key = f"{t_date}_{cat}"
        if key not in by_id:
            if generated_count > 0:
                time.sleep(3)
            cls_info = classes_catalog.get(key, {})
            gen = generate_via_gemini_ai(t_date, cat, cls_info, fb_cfg, gemini_key)
            if gen:
                by_id[gen["id"]] = gen
                generated_count += 1
                print(f"Generated {len(gen['items'])} Q&As for {key}")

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
        "records": kept_records,
        "classes": kept_classes,
    }
    DATA_FILE.parent.mkdir(parents=True, exist_ok=True)
    DATA_FILE.write_text(json.dumps(output, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Synced {len(kept_records)} records and {len(kept_classes)} classes into {DATA_FILE}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
