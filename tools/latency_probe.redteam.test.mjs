#!/usr/bin/env node
/**
 * Red-team sözleşme testleri: latency_probe.mjs'in hatalı girdi, askıda kalan
 * bağımlılık ve sorgu parametreli realtime URL davranışları.
 * Gerçek Token Plan uç noktasına istek atılmaz; yalnızca 127.0.0.1 üzerindeki
 * sahte sunucular kullanılır.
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

/** Chat SSE + realtime WS sahte sunucusu; WS isteğinin URL'sini kaydeder. */
async function startProbeStub() {
  const state = { wsUrl: null, sockets: new Set() };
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
    socket.on("close", () => state.sockets.delete(socket));
    socket.on("error", () => {});
    state.wsUrl = req.url;
    const accept = createHash("sha1").update(req.headers["sec-websocket-key"] + WS_GUID).digest("base64");
    socket.write(
      "HTTP/1.1 101 Switching Protocols\r\n" +
      "Upgrade: websocket\r\n" +
      "Connection: Upgrade\r\n" +
      `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
    );
    sendFrame(socket, 0x1, JSON.stringify({ type: "session.updated" }));
    let buffer = Buffer.alloc(0);
    socket.on("data", (chunk) => {
      buffer = Buffer.concat([buffer, chunk]);
      for (;;) {
        const frame = parseClientFrame(buffer);
        if (!frame) break;
        buffer = frame.rest;
        if (frame.opcode === 0x1) {
          let message;
          try { message = JSON.parse(frame.payload.toString("utf8")); } catch { continue; }
          if (message.type === "input_audio_buffer.commit") {
            sendFrame(socket, 0x1, JSON.stringify({
              type: "conversation.item.input_audio_transcription.completed",
              transcript: "youtube aç"
            }));
          }
        } else if (frame.opcode === 0x8) {
          socket.end();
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

test("TAPAGENT_SAMPLES sayısal değilse NaN ölçümleriyle 0 kodu döndürmez", async () => {
  const result = await runProbe({ TAPAGENT_API_KEY: "test-key", TAPAGENT_SAMPLES: "abc" });
  assert.doesNotMatch(
    result.stdout,
    /NaN|Infinity/,
    `geçersiz TAPAGENT_SAMPLES ile sonlu olmayan ölçüm yazdırıldı:\n${result.stdout}`
  );
  assert.notEqual(
    result.status,
    0,
    `geçersiz TAPAGENT_SAMPLES sessizce kabul edildi (status=${result.status}):\n${result.stdout}${result.stderr}`
  );
  assert.match(result.stdout, /ERROR/);
});

test("chat sunucusu yanıt vermeden askıda kalırsa prob 20 sn içinde hata ile çıkmalı", async () => {
  const sockets = new Set();
  const server = createServer((req, res) => {
    // İsteği kabul et ama yanıt verme: askıda kalan bağımlılık.
    req.resume();
    sockets.add(res.socket);
    res.socket.on("close", () => sockets.delete(res.socket));
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = server.address().port;
  try {
    const result = await runProbe({
      TAPAGENT_API_KEY: "test-key",
      TAPAGENT_SAMPLES: "1",
      TAPAGENT_CHAT_URL: `http://127.0.0.1:${port}/v1/chat/completions`,
      TAPAGENT_REALTIME_URL: `ws://127.0.0.1:${port}/realtime`
    }, 23_000);
    assert.equal(
      result.status,
      1,
      `askıda kalan chat sunucusu karşısında prob 23 sn içinde ERROR ile çıkmadı ` +
      `(status=${result.status}, signal=${result.signal}):\n${result.stdout}${result.stderr}`
    );
    assert.match(result.stdout, /ERROR/);
  } finally {
    for (const socket of sockets) socket.destroy();
    await new Promise((resolve) => server.close(resolve));
  }
});

test("mevcut sorgu parametresi olan realtime URL'sine model parametresi doğru eklenir", async () => {
  const stub = await startProbeStub();
  try {
    const result = await runProbe({
      TAPAGENT_API_KEY: "test-key",
      TAPAGENT_SAMPLES: "1",
      TAPAGENT_CHAT_URL: `http://127.0.0.1:${stub.port}/v1/chat/completions`,
      TAPAGENT_REALTIME_URL: `ws://127.0.0.1:${stub.port}/realtime?api-version=1`
    });
    assert.equal(result.status, 0, `prob başarısız:\n${result.stdout}${result.stderr}`);
    assert.ok(stub.state.wsUrl, "sahte realtime sunucusuna WebSocket isteği ulaşmadı");
    const query = new URL(stub.state.wsUrl, "http://placeholder").searchParams;
    assert.equal(query.get("api-version"), "1", `wsUrl=${stub.state.wsUrl}`);
    assert.equal(
      query.get("model"),
      "qwen-audio-3.0-realtime-plus",
      `model parametresi kayboldu; sunucuya giden yol: ${stub.state.wsUrl}`
    );
  } finally {
    await stub.close();
  }
});
