/**
 * Cloud Auto-Sync script for GitHub Actions (runs at 8:05 AM & 7:05 PM IST).
 * Discovers today's Utkarsh YouTube class, generates ultra-short Q&A + 4-option MCQ notes via Gemini API,
 * saves them to Firebase Firestore, and exports normalized JSON to data/daily/{YYYY-MM-DD}.json
 * so Meri-Teyari- can consume them without duplicates.
 */

import fs from 'node:fs';
import path from 'node:path';

const GEMINI_API_KEY = process.env.GEMINI_API_KEY;
const FIREBASE_PROJECT_ID = process.env.FIREBASE_PROJECT_ID;
const FIREBASE_API_KEY = process.env.FIREBASE_API_KEY;
const SYNC_CATEGORY = process.env.SYNC_CATEGORY || 'ALL';
const VIDEO_URL = (process.env.VIDEO_URL || '').trim();

if (!GEMINI_API_KEY) {
  console.error('Missing GEMINI_API_KEY secret.');
  process.exit(1);
}

function getTodayIst() {
  const now = new Date();
  const istOffsetMs = 5.5 * 60 * 60 * 1000;
  const ist = new Date(now.getTime() + istOffsetMs);
  return ist.toISOString().slice(0, 10);
}

function getIstHour() {
  const now = new Date();
  const istOffsetMs = 5.5 * 60 * 60 * 1000;
  const ist = new Date(now.getTime() + istOffsetMs);
  return ist.getUTCHours();
}

const CATEGORIES = {
  NATIONAL_INTERNATIONAL: {
    wireValue: 'national_international',
    scope: 'national',
    labelHi: 'राष्ट्रीय एवं अंतर्राष्ट्रीय',
    channelId: 'UCLuBF4Xr1-BIpcpFFm7zp7w', // @UTKARSHCLASSES13
    keywords: ['current affairs', 'current affair', 'करंट अफेयर', 'करेंट अफेयर', 'daily current']
  },
  RAJASTHAN: {
    wireValue: 'rajasthan',
    scope: 'rajasthan',
    labelHi: 'राजस्थान करंट अफेयर',
    channelId: 'UCqx0z6w6fN1b1c9N0f5W8qg', // @UtkarshRajasthanExams
    keywords: ['current affairs', 'current affair', 'करंट अफेयर', 'करेंट अफेयर', 'राजस्थान करंट', 'rajasthan current']
  }
};

async function findLatestClassVideo(catConfig) {
  const rssUrl = `https://www.youtube.com/feeds/videos.xml?channel_id=${catConfig.channelId}`;
  const res = await fetch(rssUrl);
  if (!res.ok) return null;
  const xml = await res.text();
  const entries = [...xml.matchAll(/<entry>([\s\S]*?)<\/entry>/g)].map(m => m[1]);
  for (const entry of entries) {
    const titleMatch = entry.match(/<title>([\s\S]*?)<\/title>/);
    const idMatch = entry.match(/<yt:videoId>([\s\S]*?)<\/yt:videoId>/);
    if (!titleMatch || !idMatch) continue;
    const title = titleMatch[1].trim();
    const videoId = idMatch[1].trim();
    const lower = title.toLowerCase();
    if (catConfig.keywords.some(kw => lower.includes(kw))) {
      return { title, videoId, url: `https://www.youtube.com/watch?v=${videoId}` };
    }
  }
  return null;
}

async function generateQaWithGemini(video, date, catConfig) {
  const prompt = `
तारीख: ${date}
श्रेणी: ${catConfig.labelHi}
वीडियो शीर्षक: ${video.title}
वीडियो लिंक: ${video.url}

नियम:
1. प्रत्येक प्रश्न का उत्तर अति-संक्षिप्त (केवल 1 से 5 शब्द — नाम, स्थान, तिथि या संख्या) रखें।
2. प्रत्येक प्रश्न के लिए 4 MCQ विकल्प ("options": array of 4 strings) और सही विकल्प का इंडेक्स ("answerIndex": 0 से 3) दें।
3. "explanation" में सादा टेक्स्ट विवरण (बिना किसी HTML टैग के) लिखें।
4. केवल शुद्ध JSON array लौटाएं: [{"title":"...","question":"...","answer":"...","options":["...","...","...","..."],"answerIndex":0,"explanation":"..."}]
`.trim();

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${GEMINI_API_KEY}`;
  const res = await fetch(endpoint, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      contents: [{ parts: [{ text: prompt }] }],
      generationConfig: { responseMimeType: 'application/json', temperature: 0.1 }
    })
  });
  if (!res.ok) {
    throw new Error(`Gemini API error ${res.status}: ${await res.text()}`);
  }
  const data = await res.json();
  const text = data?.candidates?.[0]?.content?.parts?.[0]?.text || '[]';
  return JSON.parse(text);
}

function stripHtml(text) {
  return String(text || '').replace(/<[^>]*>/g, '').replace(/\s+/g, ' ').trim();
}

function exportNormalizedDailyJson(date, catConfig, items) {
  const dir = path.join(process.cwd(), 'data', 'daily');
  fs.mkdirSync(dir, { recursive: true });
  const filePath = path.join(dir, `${date}.json`);

  let existing = [];
  if (fs.existsSync(filePath)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(filePath, 'utf8'));
      if (Array.isArray(parsed)) existing = parsed;
    } catch {
      existing = [];
    }
  }

  const byId = new Map(existing.map(item => [item.id, item]));
  const nowIso = new Date().toISOString();

  items.forEach((raw, index) => {
    const id = `${date}_${index}_${catConfig.scope}`;
    const options = Array.isArray(raw.options) && raw.options.length === 4
      ? raw.options.map(o => stripHtml(o))
      : [stripHtml(raw.answer || ''), 'विकल्प B', 'विकल्प C', 'विकल्प D'];
    const answerIndex = typeof raw.answerIndex === 'number' && raw.answerIndex >= 0 && raw.answerIndex <= 3
      ? raw.answerIndex
      : 0;

    byId.set(id, {
      id,
      date,
      scope: catConfig.scope,
      question: stripHtml(raw.question),
      options,
      answerIndex,
      explanation: stripHtml(raw.explanation || raw.detail || ''),
      sourceApp: 'Current-affair',
      updatedAt: nowIso
    });
  });

  const merged = Array.from(byId.values());
  fs.writeFileSync(filePath, JSON.stringify(merged, null, 2) + '\n', 'utf8');
  console.log(`Exported ${merged.length} normalized items to ${filePath}`);
}

async function saveToFirestore(date, catConfig, video, items) {
  if (!FIREBASE_PROJECT_ID || !FIREBASE_API_KEY) {
    console.log('Firestore env vars not set; skipping Firestore write.');
    return;
  }
  const docId = `${date}_${catConfig.wireValue}`;
  const url = `https://firestore.googleapis.com/v1/projects/${FIREBASE_PROJECT_ID}/databases/(default)/documents/daily_records/${docId}?key=${FIREBASE_API_KEY}`;
  const body = {
    fields: {
      id: { stringValue: docId },
      date: { stringValue: date },
      category: { stringValue: catConfig.wireValue },
      videoId: { stringValue: video.videoId },
      videoUrl: { stringValue: video.url },
      itemsJson: { stringValue: JSON.stringify(items) },
      updatedAt: { integerValue: String(Date.now()) }
    }
  };
  const res = await fetch(url, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  });
  if (!res.ok) {
    throw new Error(`Firestore write error ${res.status}: ${await res.text()}`);
  }
  console.log(`Saved ${items.length} items to Firestore: ${docId}`);
}

async function main() {
  const date = getTodayIst();
  const istHour = getIstHour();
  const targets =
    SYNC_CATEGORY === 'ALL'
      ? istHour < 14
        ? ['NATIONAL_INTERNATIONAL']
        : ['RAJASTHAN']
      : [SYNC_CATEGORY];

  for (const key of targets) {
    const catConfig = CATEGORIES[key];
    if (!catConfig) continue;
    console.log(`Syncing ${key} for ${date}...`);
    let video = null;
    if (VIDEO_URL) {
      const m = VIDEO_URL.match(/(?:v=|youtu\.be\/|live\/)([A-Za-z0-9_-]{11})/);
      const videoId = m ? m[1] : 'manual';
      video = { title: `${catConfig.labelHi} (${date})`, videoId, url: VIDEO_URL };
    } else {
      video = await findLatestClassVideo(catConfig);
    }
    if (!video) {
      console.log(`No matching Current Affairs video found for ${key}.`);
      continue;
    }
    console.log(`Found video: ${video.title} (${video.url})`);
    const items = await generateQaWithGemini(video, date, catConfig);
    console.log(`Generated ${items.length} Q&A items.`);
    exportNormalizedDailyJson(date, catConfig, items);
    await saveToFirestore(date, catConfig, video, items);
  }
}

main().catch(err => {
  console.error(err);
  process.exit(1);
});
