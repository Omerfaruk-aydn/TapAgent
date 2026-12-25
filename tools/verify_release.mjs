#!/usr/bin/env node
/**
 * v0.1.3 GitHub Release doğrulaması: asset listesini kontrol eder, tapagent.apk +
 * tapagent.apk.sha256 indirir, SHA-256 eşleşmesini ve apksigner v2 imzasını doğrular.
 * Ağa bağlıdır: gh CLI (GH_PATH ile ezilebilir), JDK 17 (JAVA_HOME ya da D:/Android/jdk17),
 * Android SDK build-tools (ANDROID_HOME / ANDROID_SDK_ROOT ya da D:/Android/Sdk).
 */
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const REPO = "Omerfaruk-aydn/TapAgent";
const TAG = "v0.1.3";
const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const REQUIRED_ASSETS = ["tapagent.apk", "tapagent.apk.sha256"];

function fail(message) {
  throw new Error(message);
}

function run(command, args) {
  const result = spawnSync(command, args, { encoding: "utf8" });
  if (result.error) fail(`${command} çalıştırılamadı: ${result.error.message}`);
  return result;
}

function ghExecutable() {
  const candidates = [process.env.GH_PATH, "gh", "C:/Program Files/GitHub CLI/gh.exe"].filter(Boolean);
  for (const candidate of candidates) {
    const result = spawnSync(candidate, ["--version"], { encoding: "utf8" });
    if (!result.error && result.status === 0) return candidate;
  }
  fail("gh CLI bulunamadı (PATH ya da GH_PATH)");
}

function javaExecutable() {
  const exe = process.platform === "win32" ? "java.exe" : "java";
  const candidates = [];
  if (process.env.JAVA_HOME) candidates.push(path.join(process.env.JAVA_HOME, "bin", exe));
  candidates.push("D:/Android/jdk17/bin/java.exe", exe);
  for (const candidate of candidates) {
    if (candidate !== exe && !fs.existsSync(candidate)) continue;
    const result = spawnSync(candidate, ["-version"], { encoding: "utf8" });
    if (!result.error && result.status === 0) return candidate;
  }
  fail("java bulunamadı (JAVA_HOME ya da D:/Android/jdk17 gerekli)");
}

function apksignerJar() {
  if (process.env.APKSIGNER_JAR && fs.existsSync(process.env.APKSIGNER_JAR)) return process.env.APKSIGNER_JAR;
  const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT || "D:/Android/Sdk";
  const buildTools = path.join(sdk, "build-tools");
  if (!fs.existsSync(buildTools)) fail(`build-tools bulunamadı: ${buildTools}`);
  const jars = fs.readdirSync(buildTools)
    .map((name) => ({ name, jar: path.join(buildTools, name, "lib", "apksigner.jar") }))
    .filter((entry) => fs.existsSync(entry.jar))
    .sort((a, b) => b.name.localeCompare(a.name, "en", { numeric: true }));
  if (jars.length === 0) fail(`apksigner.jar bulunamadı: ${buildTools}`);
  return jars[0].jar;
}

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "tapagent-release-"));
try {
  console.log(`TapAgent release doğrulaması | repo=${REPO} | tag=${TAG}`);
  const gh = ghExecutable();
  const view = run(gh, ["release", "view", TAG, "-R", REPO, "--json", "tagName,isDraft,isPrerelease,url,assets"]);
  if (view.status !== 0) fail(`gh release view: ${(view.stderr || view.stdout || "").trim()}`);
  const release = JSON.parse(view.stdout);
  if (release.isDraft) fail("release taslak (draft) olarak duruyor");
  if (release.isPrerelease) fail("release ön sürüm (prerelease) olarak işaretli");
  const assetNames = release.assets.map((asset) => asset.name).sort();
  for (const required of REQUIRED_ASSETS) {
    if (!assetNames.includes(required)) fail(`release asset eksik: ${required}`);
  }
  console.log(`release=${release.tagName} url=${release.url} assets=${assetNames.join(",")}`);

  const download = run(gh, ["release", "download", TAG, "-R", REPO, "--pattern", "tapagent.apk", "--pattern", "tapagent.apk.sha256", "--dir", tmp, "--clobber"]);
  if (download.status !== 0) fail(`gh release download: ${(download.stderr || download.stdout || "").trim()}`);

  const apkPath = path.join(tmp, "tapagent.apk");
  const shaPath = path.join(tmp, "tapagent.apk.sha256");
  const apk = fs.readFileSync(apkPath);
  const sha256 = createHash("sha256").update(apk).digest("hex");
  const published = (fs.readFileSync(shaPath, "utf8").trim().split(/\s+/)[0] || "").toLowerCase();
  if (published !== sha256) fail(`SHA-256 uyuşmuyor: indirilen=${sha256} yayınlanan=${published}`);
  console.log(`apk bytes=${apk.length} sha256=${sha256} published-sha256-file=ok`);

  const localApk = path.join(ROOT, "app", "build", "outputs", "apk", "release", "app-release.apk");
  if (fs.existsSync(localApk)) {
    const localHash = createHash("sha256").update(fs.readFileSync(localApk)).digest("hex");
    if (localHash !== sha256) fail(`yerel release APK yayınlananla aynı değil: yerel=${localHash}`);
    console.log("local-release-apk=ok (sha256 aynı)");
  } else {
    console.log("local-release-apk=absent (yalnızca release asset doğrulandı)");
  }

  const java = javaExecutable();
  const jar = apksignerJar();
  const verify = run(java, ["-jar", jar, "verify", "--verbose", "--print-certs", apkPath]);
  if (verify.status !== 0) fail(`apksigner: ${(verify.stderr || verify.stdout || "").trim()}`);
  const output = verify.stdout;
  if (!/^Verified using v2 scheme \(APK Signature Scheme v2\): true$/m.test(output)) {
    fail("apksigner v2 şeması doğrulanmadı");
  }
  const certDn = ((output.match(/^Signer #1 certificate DN: (.+)$/m) || [])[1] || "(bilinmiyor)").trim();
  const certSha = ((output.match(/^Signer #1 certificate SHA-256 digest: ([0-9a-f]+)$/mi) || [])[1] || "(bilinmiyor)").trim();
  console.log(`apksigner v2=true cert="${certDn}" cert-sha256=${certSha}`);
  console.log("OK");
} catch (error) {
  console.log(`ERROR: ${error && error.message ? error.message : String(error)}`);
  process.exitCode = 1;
} finally {
  fs.rmSync(tmp, { recursive: true, force: true });
}
