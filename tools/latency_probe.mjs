#!/usr/bin/env node
/**
 * TapAgent Token Plan gecikme probu: chat TTFT + toplam süre ve realtime oturum açılış +
 * commit -> transkript süresini ölçer. Kullanım ve ortam değişkenleri README'deki
 * "Gecikme ölçümü" bölümündedir.
 */

const API_KEY = process.env.TAPAGENT_API_KEY || "";
const CHAT_MODEL = process.env.TAPAGENT_CHAT_MODEL || "deepseek-v4.1-flash";
const REALTIME_MODEL = process.env.TAPAGENT_REALTIME_MODEL || "qwen-audio-3.0-realtime-plus";
const CHAT_URL = process.env.TAPAGENT_CHAT_URL || "https://token-plan.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1/chat/completions";
const REALTIME_URL = process.env.TAPAGENT_REALTIME_URL || "wss://token-plan.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime";
const CHAT_TIMEOUT_MS = 10_000;

function fail(message) {
  console.log(`ERROR: ${message}`);
  process.exit(1);
}

function exitAfterFlush() {
  // Ölçüm bitti; sunucu close el sıkışmasına cevap vermese bile süreç takılı kalmasın.
  let done = false;
  const finish = () => {
    if (done) return;
    done = true;
    process.exit(0);
  };
  process.stdout.write("", finish);
  setTimeout(finish, 250).unref();
}

function parseSamples(raw) {
  const value = Number(raw);
  if (!Number.isFinite(value) || !Number.isInteger(value)) {
    fail(`TAPAGENT_SAMPLES tam sayı olmalı (1-10 arası): '${raw}'`);
  }
  return Math.max(1, Math.min(10, value));
}

const SAMPLES = parseSamples(process.env.TAPAGENT_SAMPLES || "3");

if (!API_KEY) {
  console.log("ERROR: TAPAGENT_API_KEY ortam değişkeni tanımlı değil; prob çalıştırılmadı.");
  process.exit(1);
}

function median(values) {
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 ? sorted[mid] : Math.round((sorted[mid - 1] + sorted[mid]) / 2);
}

function summary(name, values) {
  const min = Math.min(...values);
  const max = Math.max(...values);
  console.log(`${name}: median=${median(values)}ms min=${min}ms max=${max}ms n=${values.length}`);
}

const TOOLS = [{
  type: "function",
  function: {
    name: "open_app",
    description: "Telefonda yüklü bir uygulamayı görünen adına göre açar.",
    parameters: {
      type: "object",
      properties: { label: { type: "string", description: "Uygulamanın görünen adı; ör. YouTube" } },
      required: ["label"]
    }
  }
}];

async function chatProbe() {
  const body = {
    model: CHAT_MODEL,
    messages: [
      { role: "system", content: "Sen telefonda çalışan bir ajansın. Tek araç çağrısıyla yanıtla." },
      { role: "user", content: "YouTube uygulamasını aç." }
    ],
    tools: TOOLS,
    tool_choice: "auto",
    stream: true,
    enable_thinking: false
  };
  const started = performance.now();
  try {
    const response = await fetch(CHAT_URL, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "Authorization": `Bearer ${API_KEY}`
      },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(CHAT_TIMEOUT_MS)
    });
    if (!response.ok || !response.body) {
      const text = await response.text().catch(() => "");
      throw new Error(`chat HTTP ${response.status}: ${text.slice(0, 200)}`);
    }
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    let firstTokenAt = null;
    let toolName = "";
    let sawDone = false;
    while (!sawDone) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      let index;
      while ((index = buffer.indexOf("\n")) >= 0) {
        const line = buffer.slice(0, index).trim();
        buffer = buffer.slice(index + 1);
        if (!line.startsWith("data:")) continue;
        const payload = line.slice(5).trim();
        if (payload === "[DONE]") { sawDone = true; break; }
        let json;
        try { json = JSON.parse(payload); } catch { continue; }
        if (json.error) throw new Error(`chat akış hatası: ${json.error.message || JSON.stringify(json.error)}`);
        const choice = json.choices && json.choices[0];
        const delta = choice && choice.delta;
        if (delta && ((delta.content && delta.content.length) || (delta.tool_calls && delta.tool_calls.length))) {
          if (firstTokenAt === null) firstTokenAt = performance.now();
          if (delta.tool_calls) {
            for (const call of delta.tool_calls) {
              if (call.function && call.function.name) toolName += call.function.name;
            }
          }
        }
      }
    }
    const ended = performance.now();
    if (firstTokenAt === null) throw new Error("chat akışında içerik/araç parçası gelmedi");
    return { ttft: Math.round(firstTokenAt - started), total: Math.round(ended - started), toolName: toolName || "(yok)" };
  } catch (error) {
    if (error && (error.name === "TimeoutError" || error.name === "AbortError")) {
      throw new Error(`chat ${CHAT_TIMEOUT_MS} ms içinde yanıt vermedi: ${CHAT_URL}`);
    }
    throw error;
  }
}

function tonePcm(ms) {
  // 16 kHz mono s16le, yumuşak 440 Hz ton; ASR transkript üretmese bile tur tamamlanır.
  const samples = Math.floor(16000 * ms / 1000);
  const out = Buffer.alloc(samples * 2);
  for (let i = 0; i < samples; i++) {
    const fade = Math.min(1, i / 800, (samples - i) / 800);
    out.writeInt16LE(Math.round(Math.sin(2 * Math.PI * 440 * i / 16000) * 6000 * fade), i * 2);
  }
  return out;
}

let pcmSource;
if (process.env.TAPAGENT_PCM) {
  try {
    const fs = await import("node:fs");
    pcmSource = fs.readFileSync(process.env.TAPAGENT_PCM);
  } catch (error) {
    fail(`TAPAGENT_PCM dosyası okunamadı (${process.env.TAPAGENT_PCM}): ${error.message}`);
  }
} else {
  pcmSource = tonePcm(700);
}

function errorText(error) {
  if (typeof error === "string") return error.trim();
  if (error && typeof error === "object") {
    const code = typeof error.code === "string" ? error.code.trim() : "";
    const message = typeof error.message === "string" ? error.message.trim() : "";
    return code || message;
  }
  return "";
}

function realtimeUrl() {
  const parsed = new URL(REALTIME_URL);
  // WebSocket URL'leri fragment kabul etmez (WHATWG); sunucuya da gitmez, at.
  parsed.hash = "";
  parsed.searchParams.set("model", REALTIME_MODEL);
  return parsed.toString();
}

function realtimeProbe() {
  const url = realtimeUrl();
  return new Promise((resolve, reject) => {
    const started = performance.now();
    let openedAt = null;
    let commitAt = null;
    let sessionReady = false;
    const ws = new WebSocket(url, { headers: { Authorization: `Bearer ${API_KEY}` } });
    const closeSocket = (reason) => {
      try {
        ws.close();
      } catch (error) {
        console.log(`uyarı: realtime soketi kapatılamadı (${reason}): ${error.message}`);
      }
    };
    let settled = false;
    const timer = setTimeout(() => {
      if (settled) return;
      settled = true;
      closeSocket("zaman aşımı");
      reject(new Error("realtime 20 s içinde tamamlanmadı"));
    }, 20000);
    const finish = (value, error) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      closeSocket(error ? "hata" : "tamamlandı");
      if (error) reject(error); else resolve(value);
    };
    ws.addEventListener("open", () => { openedAt = performance.now(); });
    ws.addEventListener("error", () => finish(null, new Error("realtime WebSocket bağlanamadı")));
    ws.addEventListener("message", (event) => {
      let json;
      try { json = JSON.parse(String(event.data)); } catch { return; }
      if (!json || typeof json !== "object" || Array.isArray(json)) return;
      if (json.type === "error") {
        const reason = errorText(json.error) || (typeof json.message === "string" ? json.message.trim() : "") || "bilinmiyor";
        finish(null, new Error(`realtime hata: ${reason}`));
        return;
      }
      if (json.type === "session.updated" && !sessionReady) {
        sessionReady = true;
        try {
          const chunks = 16 * 1024;
          for (let offset = 0; offset < pcmSource.length; offset += chunks) {
            ws.send(JSON.stringify({ type: "input_audio_buffer.append", audio: pcmSource.subarray(offset, offset + chunks).toString("base64") }));
          }
          commitAt = performance.now();
          ws.send(JSON.stringify({ type: "input_audio_buffer.commit" }));
        } catch (error) {
          finish(null, new Error(`realtime ses gönderilemedi: ${error.message}`));
        }
        return;
      }
      if (json.type === "conversation.item.input_audio_transcription.completed" || json.type === "conversation.item.input_audio_transcription.failed") {
        if (commitAt === null) return;
        finish({
          connect: Math.round(openedAt - started),
          ready: Math.round(commitAt - started),
          transcript: Math.round(performance.now() - commitAt),
          event: json.type.split(".").pop(),
          text: String(json.transcript || errorText(json.error) || "")
        });
      }
    });
    ws.addEventListener("close", (event) => {
      const code = event && typeof event.code === "number" ? ` (kod ${event.code})` : "";
      if (commitAt === null) finish(null, new Error(`realtime bağlantısı oturum açılmadan kapandı${code}`));
      else finish(null, new Error(`realtime bağlantısı transkript gelmeden kapandı${code}`));
    });
  });
}

try {
  console.log(`TapAgent gecikme probu | chat=${CHAT_MODEL} | realtime=${REALTIME_MODEL} | örnek=${SAMPLES}`);
  const chatTtft = [];
  const chatTotal = [];
  for (let i = 0; i < SAMPLES; i++) {
    const result = await chatProbe();
    chatTtft.push(result.ttft);
    chatTotal.push(result.total);
    console.log(`chat[${i + 1}] ttft=${result.ttft}ms total=${result.total}ms araç=${result.toolName}`);
  }
  summary("chat TTFT", chatTtft);
  summary("chat toplam", chatTotal);

  const connectTimes = [];
  const readyTimes = [];
  const transcriptTimes = [];
  for (let i = 0; i < Math.min(SAMPLES, 2); i++) {
    const result = await realtimeProbe();
    connectTimes.push(result.connect);
    readyTimes.push(result.ready);
    transcriptTimes.push(result.transcript);
    console.log(`realtime[${i + 1}] connect=${result.connect}ms ready=${result.ready}ms commit→${result.event}=${result.transcript}ms metin="${result.text.slice(0, 60)}"`);
  }
  summary("realtime bağlantı", connectTimes);
  summary("realtime oturum hazır", readyTimes);
  summary("realtime commit→olay", transcriptTimes);
  exitAfterFlush();
} catch (error) {
  fail(error && error.message ? error.message : String(error));
}
