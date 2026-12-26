#!/usr/bin/env node
/**
 * Red-team tur 3 (F11): latency_probe.mjs saldırıları.
 * - Düz metin `error` olayı hata mesajını kaybediyor mu?
 * - Geçerli JSON ama nesne olmayan çerçeve (null) probu çökertiyor mu?
 * - `#fragment` içeren realtime URL'si anlaşılmaz bir hata mı veriyor?
 * - Başarılı turda sunucu close el sıkışmasına cevap vermezse prob asılı kalıyor mu?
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
const REPORT_DIR = fs.mkdtempSync(path.join(os.tmpdir(), "tapagent-probe-rt-"));
process.on("exit", () => {
  try { fs.rmSync(REPORT_DIR, { recursive: true, force: true }); } catch { /* geçici dizin temizliği başarısız olsa da test sonucu değişmez */ }
});
let runSeq = 0;

function runProbe(env, timeoutMs = 8000) {
  return new Promise((resolve, reject) => {
    const clean = { ...process.env };
    for (const key of Object.keys(clean)) {
      if (key.startsWith("TAPAGENT_")) delete clean[key];
    }
    const reportPath = path.join(REPORT_DIR, `report-${++runSeq}.json`);
    const child = spawn(process.execPath, [PROBE], { env: { ...clean, TAPAGENT_REPORT: reportPath, ...env } });
    let stdout = "";
    let stderr = "";
    const timer = setTimeout(() => child.kill(), timeoutMs);
    child.stdout.setEncoding("utf8").on("data", (chunk) => { stdout += chunk; });
    child.stderr.setEncoding("utf8").on("data", (chunk) => { stderr += chunk; });
    child.on("error", (error) => {
      clearTimeout(timer);
      reject(error);
    });
    child.on("close", (code, signal) => {
      clearTimeout(timer);
      resolve({ status: code, signal, stdout, stderr });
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

/**
 * Genel stub: chat SSE her zaman başarılı; realtime davranışı `onUpgrade` ve
 * `onClientMessage` kancalarıyla test tarafından belirlenir.
 */
async function startStub({ onUpgrade, onClientMessage, replyClose = true } = {}) {
  const state = { paths: [], sockets: new Set() };
  const server = createServer((req, res) => {
    req.resume();
    req.on("end", () => {
      res.writeHead(200, { "Content-Type": "text/event-stream", "Cache-Control": "no-cache", Connection: "close" });
      res.write("data: " + JSON.stringify({ choices: [{ delta: { content: "tamam" } }] }) + "\n\n");
      res.write("data: [DONE]\n\n");
      res.end();
    });
  });
  server.on("upgrade", (req, socket) => {
    state.sockets.add(socket);
    state.paths.push(req.url);
    socket.on("close", () => state.sockets.delete(socket));
    socket.on("error", () => {});
    const accept = createHash("sha1").update(req.headers["sec-websocket-key"] + WS_GUID).digest("base64");
    socket.write(
      "HTTP/1.1 101 Switching Protocols\r\n" +
      "Upgrade: websocket\r\n" +
      "Connection: Upgrade\r\n" +
      `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
    );
    const send = (text) => sendFrame(socket, 0x1, text);
    if (onUpgrade) onUpgrade(socket, send);
    let buffer = Buffer.alloc(0);
    socket.on("data", (chunk) => {
      buffer = Buffer.concat([buffer, chunk]);
      for (;;) {
        let frame;
        try {
          frame = parseClientFrame(buffer);
        } catch {
          break;
        }
        if (!frame) break;
        buffer = frame.rest;
        if (frame.opcode === 0x1) {
          let message;
          try { message = JSON.parse(frame.payload.toString("utf8")); } catch { continue; }
          if (onClientMessage) onClientMessage(socket, message, send);
        } else if (frame.opcode === 0x8) {
          if (replyClose) {
            const echo = Buffer.alloc(2);
            echo.writeUInt16BE(1000, 0);
            sendFrame(socket, 0x8, echo);
            socket.end();
          }
        }
      }
    });
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  return {
    state,
    port: server.address().port,
    async close() {
      for (const socket of state.sockets) socket.destroy();
      await new Promise((resolve) => server.close(resolve));
    }
  };
}

function envFor(stub, extra = {}) {
  return {
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_CHAT_URL: `http://127.0.0.1:${stub.port}/v1/chat/completions`,
    TAPAGENT_REALTIME_URL: `ws://127.0.0.1:${stub.port}/realtime`,
    TAPAGENT_SAMPLES: "1",
    ...extra
  };
}

function normalFlow() {
  return {
    onUpgrade(_socket, send) {
      send(JSON.stringify({ type: "session.updated" }));
    },
    onClientMessage(_socket, message, send) {
      if (message.type === "input_audio_buffer.commit") {
        send(JSON.stringify({ type: "conversation.item.input_audio_transcription.completed", transcript: "merhaba" }));
      }
    }
  };
}

test("RT3-F11-5 transcription.failed olayındaki düz metin hata nedeni çıktıda görünmeli", async (t) => {
  const stub = await startStub({
    onUpgrade(_socket, send) {
      send(JSON.stringify({ type: "session.updated" }));
    },
    onClientMessage(_socket, message, send) {
      if (message.type === "input_audio_buffer.commit") {
        send(JSON.stringify({
          type: "conversation.item.input_audio_transcription.failed",
          error: "no speech detected"
        }));
      }
    }
  });
  t.after(() => stub.close());
  const result = await runProbe(envFor(stub), 8000);
  assert.equal(result.status, 0, `failed olayı sonrası prob çıkış kodu 0 değil:\n${result.stdout}${result.stderr}`);
  assert.match(
    result.stdout,
    /realtime\[1\].*failed=.*metin="no speech detected"/,
    `transcription.failed olayındaki düz metin hata nedeni çıktı satırında yok:\n${result.stdout}`
  );
});

test("RT3-F11-1 realtime düz metin error olayı sunucunun hata metnini kaybetmemeli", async (t) => {
  const stub = await startStub({
    onUpgrade(_socket, send) {
      send(JSON.stringify({ type: "error", error: "invalid_api_key: key expired" }));
    }
  });
  t.after(() => stub.close());
  const result = await runProbe(envFor(stub), 8000);
  assert.equal(result.status, 1, `hata olayından sonra prob çıkış kodu 1 değil:\n${result.stdout}${result.stderr}`);
  assert.match(
    result.stdout,
    /^ERROR: .*invalid_api_key/m,
    `düz metin error olayındaki sunucu mesajı ERROR satırında görünmüyor (çıktı: ${JSON.stringify(result.stdout.trim())})`
  );
});

test("RT3-F11-2 nesne olmayan geçerli JSON çerçevesi (null) probu çökertmemeli, yok sayılmalı", async (t) => {
  const flow = normalFlow();
  const stub = await startStub({
    onUpgrade(socket, send) {
      send("null");
      flow.onUpgrade(socket, send);
    },
    onClientMessage: flow.onClientMessage
  });
  t.after(() => stub.close());
  const result = await runProbe(envFor(stub), 8000);
  assert.equal(
    result.status,
    0,
    `null çerçevesi sonrası prob ölçümü tamamlayamadı (status=${result.status}, signal=${result.signal}):\n` +
      `stdout=${JSON.stringify(result.stdout)}\nstderr=${JSON.stringify(result.stderr)}`
  );
  assert.match(result.stdout, /realtime\[1\].*metin="merhaba"/);
  assert.equal(result.stderr.includes("TypeError"), false, `prob ham TypeError yığını bastı:\n${result.stderr}`);
});

test("RT3-F11-3 fragment içeren realtime URL'si ölçüm yapabilmeli ya da anlaşılır hata vermeli", async (t) => {
  const stub = await startStub(normalFlow());
  t.after(() => stub.close());
  const result = await runProbe(
    envFor(stub, { TAPAGENT_REALTIME_URL: `ws://127.0.0.1:${stub.port}/realtime?api-version=1#parca` }),
    8000
  );
  assert.equal(
    result.status,
    0,
    `#fragment içeren realtime URL'siyle prob çalışmadı (status=${result.status}):\n` +
      `stdout=${JSON.stringify(result.stdout)}\nstderr=${JSON.stringify(result.stderr)}`
  );
  assert.match(result.stdout, /realtime\[1\].*metin="merhaba"/);
  assert.equal(stub.state.paths.length, 1, "realtime soketi açılmadı");
  assert.match(stub.state.paths[0], /[?&]model=/, "model parametresi gönderilmedi");
  assert.doesNotMatch(stub.state.paths[0], /#/, "fragment istek satırına sızdı");
});

test("RT3-F11-4 başarılı turdan sonra sunucu close el sıkışmasına cevap vermese bile prob takılmamalı", async (t) => {
  const flow = normalFlow();
  const stub = await startStub({
    ...flow,
    replyClose: false
  });
  t.after(() => stub.close());
  const started = Date.now();
  const result = await runProbe(envFor(stub), 8000);
  const elapsed = Date.now() - started;
  assert.equal(
    result.status,
    0,
    `başarılı ölçümden sonra prob ${elapsed}ms'de temiz çıkmadı (status=${result.status}, signal=${result.signal}):\n` +
      `stdout=${JSON.stringify(result.stdout)}\nstderr=${JSON.stringify(result.stderr)}`
  );
  assert.match(result.stdout, /realtime commit→olay: median=/);
});
