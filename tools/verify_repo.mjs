#!/usr/bin/env node
/**
 * Depo ve sürüm etiketi kontrolleri: git çalışma ağacı, adım commit'leri,
 * HEAD == origin/main, v0.1.3 etiketi ve belgeler.
 */
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const TAG = "v0.1.3";
const MIN_COMMITS = 15;

function fail(message) {
  throw new Error(message);
}

function git(...args) {
  const result = spawnSync("git", ["-C", ROOT, ...args], { encoding: "utf8" });
  if (result.error) fail(`git çalıştırılamadı: ${result.error.message}`);
  if (result.status !== 0) fail(`git ${args.join(" ")}: ${(result.stderr || result.stdout || "").trim()}`);
  return result.stdout.trim();
}

try {
  if (git("rev-parse", "--is-inside-work-tree") !== "true") fail(`${ROOT} bir git çalışma ağacı değil`);
  const status = git("status", "--porcelain");
  if (status !== "") fail(`çalışma ağacı temiz değil:\n${status.split("\n").slice(0, 10).join("\n")}`);
  const commits = Number(git("rev-list", "--count", "HEAD"));
  if (!Number.isInteger(commits) || commits < MIN_COMMITS) {
    fail(`adım commit'i sayısı beklenenden az: ${commits} < ${MIN_COMMITS}`);
  }
  const head = git("rev-parse", "HEAD");
  const originMain = git("rev-parse", "origin/main");
  if (head !== originMain) {
    fail(`HEAD (${head.slice(0, 7)}) origin/main (${originMain.slice(0, 7)}) ile aynı değil; push edilmemiş commit var`);
  }
  if (!git("tag", "--list", TAG)) fail(`${TAG} etiketi yok`);
  const tagCommit = git("rev-list", "-n", "1", TAG);
  const docs = ["README.md", "docs/WAKE-WORD.md", "LICENSE"];
  for (const doc of docs) {
    const full = path.join(ROOT, doc);
    if (!fs.existsSync(full) || fs.statSync(full).size === 0) fail(`belge eksik ya da boş: ${doc}`);
  }
  const readme = fs.readFileSync(path.join(ROOT, "README.md"), "utf8");
  for (const needle of ["Gecikme ölçümü", "tools/latency_probe.mjs", "tools/latency_probe.test.mjs", "tools/latency_probe.redteam3.test.mjs", "tools/verify_repo.mjs", "tools/verify_release.mjs"]) {
    if (!readme.includes(needle)) fail(`README.md içinde beklenen bölüm yok: ${needle}`);
  }
  const branch = git("rev-parse", "--abbrev-ref", "HEAD");
  console.log(`tapagent repo | branch=${branch} commits=${commits} head=${head.slice(0, 7)} origin/main=${originMain.slice(0, 7)} clean=true tag=${TAG}@${tagCommit.slice(0, 7)}`);
  console.log(`docs=${docs.join(",")}`);
  console.log("OK");
} catch (error) {
  console.log(`ERROR: ${error && error.message ? error.message : String(error)}`);
  process.exitCode = 1;
}
