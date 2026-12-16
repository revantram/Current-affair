#!/usr/bin/env python3
"""Synchronizes docs/data/latest.json for the GitHub Pages web app.

Sources:
1. Shared Gemini chat snapshot (https://share.gemini.google/gqng4O7Qce8k)
   via HTML AF_initDataCallback and batchexecute ujx1Bf RPC.
2. Official Utkarsh YouTube RSS feeds + Innertube Hindi captions + Gemini API
   when GEMINI_API_KEY is configured in GitHub Actions secrets.
"""

from __future__ import annotations

import datetime as dt
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
DATA_FILE = REPO_ROOT / "docs" / "data" / "latest.json"
DEFAULT_SHARE_URL = os.environ.get(
    "GEMINI_SHARE_URL", "https://share.gemini.google/gqng4O7Qce8k"
)

IST_OFFSET = dt.timedelta(hours=5, minutes=30)
IST_TZ = dt.timezone(IST_OFFSET)

CHANNELS = {
    "national_international": "UC_yuiK5r5fo4i2orrgvub5A",
    "rajasthan": "UCxqCowPF4OO0AN17m12Nr0g",
}

UA_DESKTOP = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
)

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

NOISE_MARKERS = (
    "python script",
    "youtube-transcript-api",
    "एक तय समय चुनें",
    "scheduled actions",
    "github actions",
    "ऑटोमेटिक (अपने आप) करने के लिए",
    "आपको उत्तर भारत घूमने",
)


def now_ist() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc).astimezone(IST_TZ)


def format_ist_label(d: dt.datetime) -> str:
    return d.strftime("%Y-%m-%d %I:%M %p IST")


def http_get(url: str, headers: dict[str, str] | None = None, timeout: int = 20) -> str:
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": UA_DESKTOP,
            "Accept-Language": "hi-IN,hi;q=0.9,en;q=0.8",
            **(headers or {}),
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read().decode("utf-8", errors="replace")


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


def extract_date_from_text(text: str, fallback_year: int) -> str | None:
    lower = text.lower()
    m = re.search(r"\b(20\d{2})[-/](0?[1-9]|1[0-2])[-/](0?[1-9]|[12]\d|3[01])\b", lower)
    if m:
        return f"{int(m.group(1)):04d}-{int(m.group(2)):02d}-{int(m.group(3)):02d}"
    m = re.search(r"\b(0?[1-9]|[12]\d|3[01])[-/.](0?[1-9]|1[0-2])[-/.](20\d{2})\b", lower)
    if m:
        return f"{int(m.group(3)):04d}-{int(m.group(2)):02d}-{int(m.group(1)):02d}"

    month_pat = "|".join(sorted((re.escape(k) for k in MONTH_MAP), key=len, reverse=True))
    candidates: list[str] = []
    for m in re.finditer(
        rf"(?:^|[^\d])(0?[1-9]|[12]\d|3[01])(?:st|nd|rd|th)?\s*[-,./]?\s*({month_pat})(?:\s*[-,./]?\s*(20\d{{2}}))?",
        lower,
    ):
        day = int(m.group(1))
        mo = MONTH_MAP.get(m.group(2), 0)
        yr = int(m.group(3)) if m.group(3) else fallback_year
        if 1 <= mo <= 12 and 1 <= day <= 31:
            candidates.append(f"{yr:04d}-{mo:02d}-{day:02d}")
    return max(candidates) if candidates else None


def is_meaningful_ca_text(text: str) -> bool:
    if not text or len(text) < 80:
        return False
    low = text.lower()
    if any(marker in low for marker in NOISE_MARKERS):
        return False
    return ("प्रश्न" in text and "उत्तर" in text) or ("करंट" in text or "करेंट" in text)


def collect_strings(obj: Any, out: list[str]) -> None:
    if isinstance(obj, str):
        if len(obj) > 40 and ("प्रश्न" in obj or "उत्तर" in obj or "करंट" in obj or "करेंट" in obj):
            out.append(obj)
    elif isinstance(obj, list):
        for item in obj:
            collect_strings(item, out)
    elif isinstance(obj, dict):
        for v in obj.values():
            collect_strings(v, out)


def fetch_gemini_share_texts(share_url: str) -> list[str]:
    texts: list[str] = []
    try:
        html = http_get(share_url, timeout=25)
    except Exception as exc:
        print(f"Share URL fetch skipped: {exc}", file=sys.stderr)
        return texts

    # 1. Try AF_initDataCallback blocks in HTML
    for m in re.finditer(r"AF_initDataCallback\(\{.*?data:(.*?)\}\);\s*</script>", html, re.S):
        raw_data = m.group(1).strip()
        try:
            parsed = json.loads(raw_data)
            collect_strings(parsed, texts)
        except Exception:
            pass

    # 2. Try batchexecute ujx1Bf RPC if WIZ tokens are present
    share_id_m = re.search(r"share\.gemini\.google/([A-Za-z0-9_-]+)", share_url)
    fsid_m = re.search(r'"FdrFJe":"([^"]+)"', html)
    bl_m = re.search(r'"cfb2h":"([^"]+)"', html)
    if share_id_m:
        share_id = share_id_m.group(1)
        qs = {
            "rpcids": "ujx1Bf",
            "source-path": f"/share/{share_id}",
            "hl": "hi",
            "_reqid": "123456",
            "rt": "c",
        }
        if fsid_m:
            qs["f.sid"] = fsid_m.group(1)
        if bl_m:
            qs["bl"] = bl_m.group(1)
        rpc_url = "https://gemini.google.com/_/BardChatUi/data/batchexecute?" + urllib.parse.urlencode(qs)
        f_req = json.dumps([[["ujx1Bf", json.dumps([share_id, 2]), None, "generic"]]])
        body = urllib.parse.urlencode({"f.req": f_req}).encode("utf-8")
        req = urllib.request.Request(
            rpc_url,
            data=body,
            headers={
                "User-Agent": UA_DESKTOP,
                "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                "Origin": "https://gemini.google.com",
                "Referer": "https://gemini.google.com/",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=25) as resp:
                rpc_raw = resp.read().decode("utf-8", errors="replace")
            for line in rpc_raw.splitlines():
                line = line.strip()
                if not line.startswith("["):
                    continue
                try:
                    outer = json.loads(line)
                    for entry in outer:
                        if isinstance(entry, list) and len(entry) >= 3 and entry[0] == "wrb.fr" and isinstance(entry[2], str):
                            inner = json.loads(entry[2])
                            collect_strings(inner, texts)
                except Exception:
                    pass
        except Exception as exc:
            print(f"batchexecute skipped: {exc}", file=sys.stderr)

    return [t for t in dict.fromkeys(texts) if is_meaningful_ca_text(t)]


def normalize_youtube_url(url: str) -> str:
    m = re.search(r"(?:youtu\.be/|youtube\.com/(?:watch\?.*v=|live/|embed/))([A-Za-z0-9_-]{6,})", url)
    if m:
        return f"https://www.youtube.com/watch?v={m.group(1)}"
    return ""


def clean_md(text: str) -> str:
    text = text.replace("**", "").strip()
    return re.sub(r"(?<!\*)\*([^*]+)\*(?!\*)", r"\1", text).strip()


def parse_share_turns_to_records(texts: list[str], default_year: int) -> list[dict[str, Any]]:
    records_by_key: dict[str, dict[str, Any]] = {}
    for raw in texts:
        lines = [ln.strip() for ln in raw.replace("\r\n", "\n").splitlines() if ln.strip()]
        current_date = extract_date_from_text(raw[:400], default_year)
        current_cat = "national_international"
        video_by_cat: dict[str, str] = {}

        # Pre-scan video links paired near category mentions
        for ln in lines[:25]:
            yt = normalize_youtube_url(ln)
            if yt:
                low_ln = ln.lower()
                if "राजस्थान" in low_ln or "rajasthan" in low_ln or "narendra" in low_ln:
                    video_by_cat["rajasthan"] = yt
                elif "राष्ट्रीय" in low_ln or "अंतर्राष्ट्रीय" in low_ln or "kumar gaurav" in low_ln or "episode" in low_ln:
                    video_by_cat["national_international"] = yt
                elif current_cat not in video_by_cat:
                    video_by_cat[current_cat] = yt

        current_item: dict[str, Any] | None = None
        items_by_key: dict[str, list[dict[str, Any]]] = {}

        def flush_item() -> None:
            nonlocal current_item
            if not current_item or not current_date:
                current_item = None
                return
            if current_item["question"] and current_item["answer"]:
                key = f"{current_date}_{current_cat}"
                items_by_key.setdefault(key, []).append(current_item)
            current_item = None

        for ln in lines:
            low = ln.lower()
            if "राजस्थान करंट" in low or "राजस्थान करेंट" in low or "rajasthan current" in low:
                flush_item()
                current_cat = "rajasthan"
                d = extract_date_from_text(ln, default_year)
                if d:
                    current_date = d
                continue
            if "राष्ट्रीय एवं अंतर्राष्ट्रीय" in low or "राष्ट्रीय करंट" in low or "national" in low:
                flush_item()
                current_cat = "national_international"
                d = extract_date_from_text(ln, default_year)
                if d:
                    current_date = d
                continue

            yt = normalize_youtube_url(ln)
            if yt:
                video_by_cat[current_cat] = yt

            maybe_date = extract_date_from_text(ln, default_year)
            if maybe_date and ("करंट" in low or "करेंट" in low or "रिवीजन" in low) and len(ln) < 140:
                flush_item()
                current_date = maybe_date
                continue

            q_start = re.match(r"^(?:###\s*)?(?:\*\*)?(\d{1,2})[.)]\s+(.+)$", ln)
            if q_start and not re.match(r"^\d{1,2}[.)]\s*\*?(?:राष्ट्रीय|राजस्थान)", ln):
                flush_item()
                title = clean_md(f"{q_start.group(1)}. {q_start.group(2)}")
                current_item = {
                    "id": f"{current_cat[:3]}_{current_date or 'x'}_{len(items_by_key.get(f'{current_date}_{current_cat}', [])) + 1}",
                    "title": title,
                    "question": "",
                    "answer": "",
                    "detail": "",
                }
                continue

            cleaned = re.sub(r"^[*•-]\s*", "", ln)
            if re.match(r"^\*?प्रश्न\s*[:：]", cleaned):
                if current_item is None:
                    current_item = {"id": "qa_1", "title": "1. करंट अफेयर प्रश्न", "question": "", "answer": "", "detail": ""}
                current_item["question"] = clean_md(re.sub(r"^\*?प्रश्न\s*[:：]\*?\s*", "", cleaned))
            elif re.match(r"^\*?उत्तर\s*[:：]", cleaned) and current_item is not None:
                current_item["answer"] = clean_md(re.sub(r"^\*?उत्तर\s*[:：]\*?\s*", "", cleaned))
            elif re.match(r"^\*?(?:विवरण|मुख्य बिंदु|व्याख्या)\s*[:：]", cleaned) and current_item is not None:
                tail = clean_md(re.sub(r"^\*?(?:विवरण|मुख्य बिंदु|व्याख्या)\s*[:：]\*?\s*", "", cleaned))
                if tail and not tail.startswith("*("):
                    current_item["detail"] = f"• मुख्य बिंदु एवं नोट्स\n• {tail}"
            elif current_item is not None and current_item["answer"]:
                pt = clean_md(cleaned)
                if pt and not pt.startswith("*(") and not yt:
                    if not current_item["detail"]:
                        current_item["detail"] = f"• मुख्य बिंदु एवं नोट्स\n• {pt}"
                    else:
                        current_item["detail"] += f"\n• {pt}"

        flush_item()
        now_ms = int(now_ist().timestamp() * 1000)
        for key, items in items_by_key.items():
            date_str, cat = key.rsplit("_", 1) if key.endswith("_rajasthan") else (key[:10], "national_international")
            if key.endswith("_rajasthan"):
                cat = "rajasthan"
                date_str = key[:-len("_rajasthan")]
            else:
                cat = "national_international"
                date_str = key[:-len("_national_international")]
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


def fetch_utkarsh_rss_candidate(category: str, target_date: str) -> tuple[str, str] | None:
    channel_id = CHANNELS[category]
    rss_url = f"https://www.youtube.com/feeds/videos.xml?channel_id={channel_id}"
    try:
        xml_text = http_get(rss_url, timeout=20)
        root = ET.fromstring(xml_text)
    except Exception as exc:
        print(f"RSS fetch skipped for {category}: {exc}", file=sys.stderr)
        return None

    ns = {
        "atom": "http://www.w3.org/2005/Atom",
        "yt": "http://www.youtube.com/xml/schemas/2015",
    }
    year = int(target_date[:4])
    for entry in root.findall("atom:entry", ns):
        vid_el = entry.find("yt:videoId", ns)
        title_el = entry.find("atom:title", ns)
        pub_el = entry.find("atom:published", ns)
        if vid_el is None or title_el is None:
            continue
        title = (title_el.text or "").strip()
        low = title.lower()
        if "#shorts" in low or "shorts" in low or "promo" in low:
            continue
        if "current" not in low and "करंट" not in low and "करेंट" not in low and "फूल पत्ती" not in low:
            continue
        title_date = extract_date_from_text(title, year)
        pub_date = ""
        if pub_el is not None and pub_el.text:
            try:
                pub_dt = dt.datetime.fromisoformat(pub_el.text.replace("Z", "+00:00")).astimezone(IST_TZ)
                pub_date = pub_dt.strftime("%Y-%m-%d")
            except Exception:
                pass
        if title_date == target_date or (title_date is None and pub_date == target_date):
            vid = (vid_el.text or "").strip()
            return title, f"https://www.youtube.com/watch?v={vid}"
    return None


def fetch_caption_text(video_url: str, min_start_ms: int) -> str:
    vid_m = re.search(r"v=([A-Za-z0-9_-]{6,})", video_url)
    if not vid_m:
        return ""
    vid = vid_m.group(1)
    try:
        player = http_post_json(
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            {
                "videoId": vid,
                "context": {
                    "client": {
                        "clientName": "ANDROID",
                        "clientVersion": "19.44.38",
                        "androidSdkVersion": 34,
                        "hl": "hi",
                        "gl": "IN",
                    }
                },
                "contentCheckOk": True,
                "racyCheckOk": True,
            },
            headers={"User-Agent": "com.google.android.youtube/19.44.38 (Linux; U; Android 14; hi_IN) gzip"},
            timeout=20,
        )
        tracks = (
            player.get("captions", {})
            .get("playerCaptionsTracklistRenderer", {})
            .get("captionTracks", [])
        )
        if not tracks:
            return ""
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
        return " ".join(words)[:45000]
    except Exception as exc:
        print(f"Caption fetch skipped for {vid}: {exc}", file=sys.stderr)
        return ""


def generate_via_gemini_api(api_key: str, target_date: str, category: str) -> dict[str, Any] | None:
    candidate = fetch_utkarsh_rss_candidate(category, target_date)
    video_title = candidate[0] if candidate else ""
    video_url = candidate[1] if candidate else ""
    min_ms = 0 if (category == "rajasthan" or "रिवीजन" in video_title.lower() or "revision" in video_title.lower()) else 20 * 60 * 1000
    transcript = fetch_caption_text(video_url, min_ms) if video_url else ""

    cat_hi = "राजस्थान करंट अफेयर्स (Utkarsh)" if category == "rajasthan" else "राष्ट्रीय एवं अंतर्राष्ट्रीय करंट अफेयर्स (Kumar Gaurav Sir / Utkarsh)"
    prompt = (
        f"तारीख: {target_date} | विषय: {cat_hi}\n"
        f"वीडियो शीर्षक: {video_title}\n"
        + (f"ट्रांसक्रिप्ट:\n{transcript}\n\n" if transcript else "\nGoogle Search से इस क्लास के सभी मुख्य करंट अफेयर्स प्रश्न-उत्तर निकालें।\n")
        + 'केवल मान्य JSON लौटाएं:\n{"items":[{"title":"1. संक्षिप्त शीर्षक","question":"स्पष्ट प्रश्न?","answer":"सटीक उत्तर","detail":"• मुख्य बिंदु एवं नोट्स\\n• मुख्य तथ्य"}]}'
    )
    body: dict[str, Any] = {
        "contents": [{"parts": [{"text": prompt}]}],
        "generationConfig": {"responseMimeType": "application/json"},
    }
    if not transcript:
        body["tools"] = [{"google_search": {}}]
    try:
        resp = http_post_json(
            f"https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key={urllib.parse.quote(api_key)}",
            body,
            timeout=60,
        )
        raw_text = "\n".join(
            p.get("text", "")
            for p in resp.get("candidates", [{}])[0].get("content", {}).get("parts", [])
        )
        m = re.search(r"\{[\s\S]*\}", raw_text)
        if not m:
            return None
        parsed = json.loads(m.group(0))
        items = []
        for idx, it in enumerate(parsed.get("items", []), start=1):
            q = str(it.get("question", "")).strip()
            a = str(it.get("answer", "")).strip()
            if not q or not a:
                continue
            items.append({
                "id": f"{category[:3]}_{target_date.replace('-', '_')}_{idx}",
                "title": str(it.get("title") or f"{idx}. करंट अफेयर प्रश्न").strip(),
                "question": q,
                "answer": a,
                "detail": str(it.get("detail", "")).strip(),
            })
        if not items:
            return None
        return {
            "id": f"{target_date}_{category}",
            "date": target_date,
            "category": category,
            "videoUrl": video_url,
            "createdAt": int(now_ist().timestamp() * 1000),
            "items": items,
        }
    except Exception as exc:
        print(f"Gemini API sync skipped for {category}: {exc}", file=sys.stderr)
        return None


def main() -> int:
    current = now_ist()
    today_str = current.strftime("%Y-%m-%d")
    cutoff_date = (current.date() - dt.timedelta(days=5)).strftime("%Y-%m-%d")

    existing_data: dict[str, Any] = {"updatedAtIst": format_ist_label(current), "records": []}
    if DATA_FILE.exists():
        try:
            existing_data = json.loads(DATA_FILE.read_text(encoding="utf-8"))
        except Exception:
            pass

    by_id: dict[str, dict[str, Any]] = {}
    for rec in existing_data.get("records", []):
        if isinstance(rec, dict) and rec.get("id") and rec.get("items"):
            by_id[rec["id"]] = rec

    # 1. Pull from public shared Gemini link
    share_texts = fetch_gemini_share_texts(DEFAULT_SHARE_URL)
    for rec in parse_share_turns_to_records(share_texts, current.year):
        prev = by_id.get(rec["id"])
        if prev is None or len(rec["items"]) >= len(prev.get("items", [])):
            by_id[rec["id"]] = rec

    # 2. Optional Gemini API fallback for today's missing eligible categories
    gemini_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if gemini_key:
        ist_minutes = current.hour * 60 + current.minute
        is_sunday = current.weekday() == 6
        if ist_minutes >= 8 * 60 and f"{today_str}_national_international" not in by_id:
            gen_nat = generate_via_gemini_api(gemini_key, today_str, "national_international")
            if gen_nat:
                by_id[gen_nat["id"]] = gen_nat
        if not is_sunday and ist_minutes >= 19 * 60 and f"{today_str}_rajasthan" not in by_id:
            gen_raj = generate_via_gemini_api(gemini_key, today_str, "rajasthan")
            if gen_raj:
                by_id[gen_raj["id"]] = gen_raj

    # Retain last 5 days plus the 2026-12-10 starter reference record
    kept_records = [
        rec
        for rec in by_id.values()
        if rec.get("isStarter") or rec.get("date") == "2026-12-10" or str(rec.get("date", "")) >= cutoff_date
    ]
    kept_records.sort(key=lambda r: (str(r.get("date", "")), str(r.get("category", ""))), reverse=True)

    output = {
        "updatedAtIst": format_ist_label(current),
        "records": kept_records,
    }
    DATA_FILE.parent.mkdir(parents=True, exist_ok=True)
    DATA_FILE.write_text(json.dumps(output, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Synced {len(kept_records)} records into {DATA_FILE}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
