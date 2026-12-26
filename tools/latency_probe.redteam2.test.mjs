#!/usr/bin/env node
/**
 * Red-team tur 2: realtime sunucusu commit'ten sonra bağlantıyı düzgün bir
 * WebSocket close çerçevesiyle kapatırsa prob 20 sn zaman aşımını beklememeli.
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

/** Chat SSE normal; realtime WS commit'i alır almaz close çerçevesi (1001) gönderir. */
async function startCloseAfterCommitStub() {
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
            // Sunucu turu kapatır: normal kapanış çerçevesi (1001 = going away).
            const close = Buffer.alloc(2);
            close.writeUInt16BE(1001, 0);
            sendFrame(socket, 0x8, close);
            socket.end();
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

test("realtime sunucusu commit sonrası close çerçevesiyle kapanırsa prob 20 sn zaman aşımını beklemeden hata vermeli", async (t) => {
  const stub = await startCloseAfterCommitStub();
  t.after(() => stub.close());
  const started = Date.now();
  const result = await runProbe({
    TAPAGENT_API_KEY: "test-key",
    TAPAGENT_CHAT_URL: `http://127.0.0.1:${stub.port}/v1/chat/completions`,
    TAPAGENT_REALTIME_URL: `ws://127.0.0.1:${stub.port}/realtime`,
    TAPAGENT_SAMPLES: "1"
  }, 8000);
  const elapsed = Date.now() - started;
  assert.equal(
    result.status,
    1,
    `sunucu commit sonrası kapanmasına rağmen prob 8 sn içinde hata koduyla bitmedi ` +
      `(status=${result.status}, signal=${result.signal}, ${elapsed}ms):\n${result.stdout}${result.stderr}`
  );
  assert.match(result.stdout, /^ERROR: .*realtime/m);
  assert.doesNotMatch(result.stdout, /20 s içinde tamamlanmadı/);
});
