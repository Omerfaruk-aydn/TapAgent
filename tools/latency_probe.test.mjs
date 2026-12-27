#!/usr/bin/env node
/**
 * latency_probe.mjs sözleşme testleri: anahtarsız hata yolu, sahte yerel chat (SSE) +
 * realtime (WebSocket) sunucularına karşı anahtarlı uçtan uca ölçüm ve hata yolları.
 * Gerçek Token Plan uç noktasına istek atılmaz; TAPAGENT_API_KEY gerekmez.
 */
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { createServer } from "node:http";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const PROBE = path.join(path.dirname(fileURLToPath(import.meta.url)), "latency_probe.mjs");
const WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
const REPORT_DIR = fs.mkdtempSync(path.join(os.tmpdir(), "tapagent-probe-test-"));
process.on("exit", () => {
  try { fs.rmSync(REPORT_DIR, { recursive: true, force: true }); } catch { /* geçici dizin temizliği başarısız olsa da test sonucu değişmez */ }
});
let runSeq = 0;

function runProbe(env) {
  return new Promise((resolve, reject) => {
    const clean = { ...process.env };
    for (const key of Object.keys(clean)) {
      if (key.startsWith("TAPAGENT_")) delete clean[key];
    }
    const reportPath = path.join(REPORT_DIR, `report-${++runSeq}.json`);
    const child = spawn(process.execPath, [PROBE], { env: { ...clean, TAPAGENT_REPORT: reportPath, ...env } });
    let stdout = "";
    let stderr = "";
    const timer = setTimeout(() => child.kill(), 20000);
    child.stdout.setEncoding("utf8").on("data", (chunk) => { stdout += chunk; });
    child.stderr.setEncoding("utf8").on("data", (chunk) => { stderr += chunk; });
    child.on("error", (error) => {
      clearTimeout(timer);
      reject(error);
    });
    child.on("close", (code, signal) => {
      clearTimeout(timer);
      resolve({ status: code, signal, stdout, stderr, reportPath: env.TAPAGENT_REPORT || reportPath });
    });
  });
}

function sendFrame(socket, opcode, payload) {
  const body = Buffer.isBuffer(payload) ? payload : Buffer.from(String(payload), "utf8");
  let header;
  if (body.length < 126) {
    header = Buffer.from([0x80 | opcode, body.length]);
  } else if (body.length < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x80 | opcode;
    header[1] = 126;
    header.writeUInt16BE(body.length, 2);
  } else {
    header = Buffer.alloc(10);
    header[0] = 0x80 | opcode;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(body.length), 2);
  }
  socket.write(Buffer.concat([header, body]));
}

function parseClientFrame(buffer) {
  if (buffer.length < 2) return null;
  const opcode = buffer[0] & 0x0f;
  const masked = (buffer[1] & 0x80) !== 0;
  let length = buffer[1] & 0x7f;
  let offset = 2;
  if (length === 126) {
    if (buffer.length < offset + 2) return null;
    length = buffer.readUInt16BE(offset);
    offset += 2;
  } else if (length === 127) {
    if (buffer.length < offset + 8) return null;
    const big = buffer.readBigUInt64BE(offset);
    if (big > 4_000_000n) throw new Error("istemci çerçevesi çok büyük");
    length = Number(big);
    offset += 8;
  }
  const maskStart = offset;
  if (masked) {
    if (buffer.length < offset + 4) return null;
    offset += 4;
  }
  if (buffer.length < offset + length) return null;
  const payload = Buffer.from(buffer.subarray(offset, offset + length));
  if (masked) {
    for (let i = 0; i < payload.length; i++) payload[i] ^= buffer[maskStart + (i % 4)];
  }
  return { opcode, payload, rest: buffer.subarray(offset + length) };
}

async function startStub(options = {}) {
  const state = {
    chatRequests: [],
    wsHeaders: null,
    wsUrl: null,
    appends: 0,
    sessionUpdates: 0,
    commits: 0,
    sockets: new Set()
  };
  const server = createServer((req, res) => {
    let body = "";
    req.setEncoding("utf8");
    req.on("data", (chunk) => { body += chunk; });
    req.on("end", () => {
      let parsed = null;
      try { parsed = JSON.parse(body); } catch { parsed = null; }
      state.chatRequests.push({
        method: req.method,
        url: req.url,
        authorization: req.headers.authorization,
        body: parsed
      });
      if (options.chatStatus && options.chatStatus !== 200) {
        res.writeHead(options.chatStatus, { "Content-Type": "application/json", Connection: "close" });
        res.end(JSON.stringify({ error: { message: "stub reddetti" } }));
        return;
      }
      const deltaDelay = (options.chatDelayMsByModel && parsed && options.chatDelayMsByModel[parsed.model]) ?? 25;
      res.writeHead(200, { "Content-Type": "text/event-stream", "Cache-Control": "no-cache", Connection: "close" });
      setTimeout(() => {
        const delta = {
          choices: [{
            delta: {
              tool_calls: [{
                index: 0,
                id: "call_1",
                type: "function",
                function: { name: "open_app", arguments: "{\"label\":\"YouTube\"}" }
              }]
            }
          }]
        };
        res.write("data: " + JSON.stringify(delta) + "\n\n");
      }, deltaDelay);
      setTimeout(() => {
        res.write("data: [DONE]\n\n");
        res.end();
      }, deltaDelay + 30);
    });
  });
  server.on("upgrade", (req, socket) => {
    state.sockets.add(socket);
    socket.on("close", () => state.sockets.delete(socket));
    socket.on("error", () => {});
    state.wsHeaders = req.headers;
    state.wsUrl = req.url;
    const accept = createHash("sha1").update(req.headers["sec-websocket-key"] + WS_GUID).digest("base64");
    socket.write(
      "HTTP/1.1 101 Switching Protocols\r\n" +
      "Upgrade: websocket\r\n" +
      "Connection: Upgrade\r\n" +
      `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
    );
    if (options.wsError) {
      sendFrame(socket, 0x1, JSON.stringify({ type: "error", error: { code: options.wsError } }));
      return;
    }
    sendFrame(socket, 0x1, JSON.stringify({ type: "session.created" }));
    let buffer = Buffer.alloc(0);
    socket.on("data", (chunk) => {
      buffer = Buffer.concat([buffer, chunk]);
      let frame;
      try {
        while ((frame = parseClientFrame(buffer)) !== null) {
          buffer = frame.rest;
          if (frame.opcode === 0x8) { socket.end(); return; }
          if (frame.opcode !== 0x1) continue;
          let message;
          try { message = JSON.parse(frame.payload.toString("utf8")); } catch { continue; }
          if (message.type === "session.update") {
            state.sessionUpdates++;
            sendFrame(socket, 0x1, JSON.stringify({ type: "session.updated" }));
          }
          if (message.type === "input_audio_buffer.append") state.appends++;
          if (message.type === "input_audio_buffer.commit") {
            state.commits++;
            setTimeout(() => {
              sendFrame(socket, 0x1, JSON.stringify({
                type: "conversation.item.input_audio_transcription.completed",
                transcript: "youtube aç"
              }));
            }, 15);
          }
        }
      } catch {
        socket.destroy();
      }
    });
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  return {
    state,
    chatUrl: `http://127.0.0.1:${port}/chat`,
    realtimeUrl: `ws://127.0.0.1:${port}/realtime`,
    async close() {
      for (const socket of state.sockets) socket.destroy();
      if (typeof server.closeAllConnections === "function") server.closeAllConnections();
      await new Promise((resolve) => server.close(resolve));
    }
  };
}

test("anahtar yokken ERROR satırı yazıp 1 ile çıkar", async () => {
  const result = await runProbe({});
  assert.equal(result.status, 1, `beklenen çıkış 1, gelen ${result.status}; stdout=${result.stdout}`);
  assert.match(result.stdout, /^ERROR: .*TAPAGENT_API_KEY/m);
  assert.doesNotMatch(result.stdout, /chat\[1\]/);
});

test("anahtarlı çalıştırma sahte sunuculara karşı chat ve realtime sayılarını ölçer", async (t) => {
  const stub = await startStub();
  t.after(() => stub.close());
  const result = await runProbe({
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_CHAT_URL: stub.chatUrl,
    TAPAGENT_REALTIME_URL: stub.realtimeUrl,
    TAPAGENT_SAMPLES: "1"
  });
  assert.equal(result.status, 0, `prob başarısız: ${result.stdout}\n${result.stderr}`);
  assert.match(result.stdout, /TapAgent gecikme probu \| chat=deepseek-v4\.1-flash \| realtime=qwen-audio-3\.0-realtime-plus \| örnek=1/);

  const chat = result.stdout.match(/chat\[1\] ttft=(\d+)ms total=(\d+)ms araç=open_app/);
  assert.ok(chat, `chat ölçüm satırı yok: ${result.stdout}`);
  assert.ok(Number(chat[1]) >= 10, `TTFT ölçülmemiş: ${chat[1]}ms`);
  assert.ok(Number(chat[2]) >= Number(chat[1]), `toplam süre TTFT'den küçük: ${chat[1]}/${chat[2]}`);

  const realtime = result.stdout.match(/realtime\[1\] connect=(\d+)ms ready=(\d+)ms commit→completed=(\d+)ms metin="youtube aç"/);
  assert.ok(realtime, `realtime ölçüm satırı yok: ${result.stdout}`);
  assert.ok(Number(realtime[2]) >= Number(realtime[1]), `ready connect'ten küçük: ${realtime[1]}/${realtime[2]}`);

  for (const summary of ["chat TTFT", "chat toplam", "realtime bağlantı", "realtime oturum hazır", "realtime commit→olay"]) {
    const pattern = new RegExp(`^${summary}: median=\\d+ms min=\\d+ms max=\\d+ms n=1$`, "m");
    assert.match(result.stdout, pattern, `${summary} özeti yok`);
  }

  assert.equal(stub.state.chatRequests.length, 1);
  const chatRequest = stub.state.chatRequests[0];
  assert.equal(chatRequest.method, "POST");
  assert.equal(chatRequest.authorization, "Bearer test-key");
  assert.equal(chatRequest.body.model, "deepseek-v4.1-flash");
  assert.equal(chatRequest.body.stream, true);
  assert.equal(chatRequest.body.enable_thinking, false);
  assert.equal(chatRequest.body.tools[0].function.name, "open_app");
  assert.equal(stub.state.wsHeaders.authorization, "Bearer test-key");
  assert.equal(stub.state.wsUrl, "/realtime?model=qwen-audio-3.0-realtime-plus");
  assert.ok(stub.state.appends > 0, "ses parçası gitmedi");
  assert.equal(stub.state.sessionUpdates, 1, "probe session.update göndermedi");
  assert.equal(stub.state.commits, 1);

  assert.match(result.stdout, /^rapor: .*/m);
  assert.match(result.stdout, /^karşılaştırma: realtime commit→olay medyanı=\d+ms \+ chat TTFT medyanı=\d+ms \(deepseek-v4\.1-flash\) = \d+ms \(uyanış sonrası alt sınır\) \| hedef 1000-1400ms \| /m);
  const reportRaw = fs.readFileSync(result.reportPath, "utf8");
  assert.doesNotMatch(reportRaw, /test-key/, "API anahtarı rapora sızmamalı");
  const report = JSON.parse(reportRaw);
  assert.equal(report.tool, "tapagent-latency-probe");
  assert.equal(report.samples, 1);
  assert.deepEqual(report.targetMs, { min: 1000, max: 1400 });
  assert.equal(report.chat.fastestTtftModel, "deepseek-v4.1-flash");
  assert.equal(report.chat.models["deepseek-v4.1-flash"].ttftMs.n, 1);
  assert.equal(report.chat.models["deepseek-v4.1-flash"].runs.length, 1);
  assert.equal(report.realtime.model, "qwen-audio-3.0-realtime-plus");
  assert.equal(report.realtime.transcriptMs.n, 1);
  assert.equal(report.realtime.runs[0].text, "youtube aç");
  assert.equal(report.comparison.chatTtftModel, "deepseek-v4.1-flash");
  assert.equal(report.comparison.estimatedPostWakeMinMs, report.comparison.realtimeTranscriptMedianMs + report.comparison.chatTtftMedianMs);
  assert.equal(report.comparison.meetsTargetMax, report.comparison.estimatedPostWakeMinMs <= 1400);
  assert.equal(report.endpoints.chat, `http://127.0.0.1:${new URL(stub.chatUrl).port}/chat`);
  assert.equal(report.endpoints.realtime, `ws://127.0.0.1:${new URL(stub.realtimeUrl).port}/realtime`);
});

test("chat HTTP hatasında ERROR verip 1 ile çıkar", async (t) => {
  const stub = await startStub({ chatStatus: 401 });
  t.after(() => stub.close());
  const result = await runProbe({
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_CHAT_URL: stub.chatUrl,
    TAPAGENT_REALTIME_URL: stub.realtimeUrl,
    TAPAGENT_SAMPLES: "1"
  });
  assert.equal(result.status, 1, `stdout=${result.stdout}`);
  assert.match(result.stdout, /^ERROR: chat HTTP 401/m);
});

test("okunamayan TAPAGENT_PCM dosyasında açıklayıcı ERROR verip 1 ile çıkar", async () => {
  const result = await runProbe({
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_SAMPLES: "1",
    TAPAGENT_PCM: path.join(path.dirname(PROBE), "no-such-file.pcm")
  });
  assert.equal(result.status, 1, `stdout=${result.stdout}`);
  assert.match(result.stdout, /^ERROR: TAPAGENT_PCM dosyası okunamadı/m);
  assert.equal(result.stderr.trim(), "", `beklenmeyen stderr: ${result.stderr}`);
});

test("geçersiz TAPAGENT_SAMPLES değerinde açıklayıcı ERROR verip 1 ile çıkar", async () => {
  const result = await runProbe({ TAPAGENT_API_KEY: "test-key", TAPAGENT_SAMPLES: "abc" });
  assert.equal(result.status, 1, `stdout=${result.stdout}`);
  assert.match(result.stdout, /^ERROR: TAPAGENT_SAMPLES tam sayı olmalı/m);
  assert.equal(result.stderr.trim(), "", `beklenmeyen stderr: ${result.stderr}`);
});

test("realtime hata olayında ERROR verip 1 ile çıkar", async (t) => {
  const stub = await startStub({ wsError: "invalid_api_key" });
  t.after(() => stub.close());
  const result = await runProbe({
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_CHAT_URL: stub.chatUrl,
    TAPAGENT_REALTIME_URL: stub.realtimeUrl,
    TAPAGENT_SAMPLES: "1"
  });
  assert.equal(result.status, 1, `stdout=${result.stdout}`);
  assert.match(result.stdout, /^ERROR: realtime hata: invalid_api_key/m);
});

test("TAPAGENT_CHAT_MODELS ile birden çok karar modeli ölçülüp karşılaştırılır ve rapora yazılır", async (t) => {
  const stub = await startStub({ chatDelayMsByModel: { "deepseek-v4.1-flash": 90, "qwen3.8-flash": 5 } });
  t.after(() => stub.close());
  const result = await runProbe({
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_CHAT_MODELS: "deepseek-v4.1-flash, qwen3.8-flash",
    TAPAGENT_CHAT_URL: stub.chatUrl,
    TAPAGENT_REALTIME_URL: stub.realtimeUrl,
    TAPAGENT_SAMPLES: "1"
  });
  assert.equal(result.status, 0, `prob başarısız: ${result.stdout}\n${result.stderr}`);
  assert.match(result.stdout, /TapAgent gecikme probu \| chat=deepseek-v4\.1-flash,qwen3\.8-flash \| realtime=qwen-audio-3\.0-realtime-plus \| örnek=1/);
  assert.match(result.stdout, /^chat\[deepseek-v4\.1-flash#1\] ttft=\d+ms total=\d+ms araç=open_app$/m);
  assert.match(result.stdout, /^chat\[qwen3\.8-flash#1\] ttft=\d+ms total=\d+ms araç=open_app$/m);
  assert.match(result.stdout, /^chat TTFT \[deepseek-v4\.1-flash\]: median=\d+ms min=\d+ms max=\d+ms n=1$/m);
  assert.match(result.stdout, /^chat TTFT \[qwen3\.8-flash\]: median=\d+ms min=\d+ms max=\d+ms n=1$/m);
  assert.match(result.stdout, /^chat model karşılaştırması: qwen3\.8-flash ttft=\d+ms toplam=\d+ms < deepseek-v4\.1-flash ttft=\d+ms toplam=\d+ms$/m);
  assert.equal(stub.state.chatRequests.length, 2);
  assert.deepEqual(stub.state.chatRequests.map((request) => request.body.model), ["deepseek-v4.1-flash", "qwen3.8-flash"]);

  const report = JSON.parse(fs.readFileSync(result.reportPath, "utf8"));
  assert.equal(report.chat.modelComparison.length, 2);
  assert.equal(report.chat.fastestTtftModel, "qwen3.8-flash");
  const qwen = report.chat.models["qwen3.8-flash"].ttftMs.median;
  const deepseek = report.chat.models["deepseek-v4.1-flash"].ttftMs.median;
  assert.ok(qwen < deepseek, `qwen (${qwen}ms) deepseek'ten (${deepseek}ms) hızlı olmalı`);
  assert.equal(report.comparison.chatTtftModel, "qwen3.8-flash");
  assert.equal(report.comparison.chatTtftMedianMs, qwen);
});

test("TAPAGENT_CHAT_MODELS dörtten fazla model içerirse açıklayıcı ERROR verip 1 ile çıkar", async () => {
  const result = await runProbe({ TAPAGENT_API_KEY: "test-key", TAPAGENT_CHAT_MODELS: "m1,m2,m3,m4,m5" });
  assert.equal(result.status, 1, `stdout=${result.stdout}`);
  assert.match(result.stdout, /^ERROR: TAPAGENT_CHAT_MODELS en fazla 4 model içerebilir/m);
  assert.equal(result.stderr.trim(), "", `beklenmeyen stderr: ${result.stderr}`);
});
