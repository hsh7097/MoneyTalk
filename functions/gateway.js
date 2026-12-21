"use strict";

const { createHash, createPublicKey, verify } = require("node:crypto");
const { classify, isValidPayload } = require("./classifier");
const { embed, normalizeNames } = require("./embeddings");
const { failure } = require("./openai");

function verifiedDevice(req, now) {
  const time = req.get("X-MT-Time") || "";
  const key = req.get("X-MT-Key") || "";
  const signature = req.get("X-MT-Signature") || "";
  if (!/^\d{13}$/.test(time) || Math.abs(now - Number(time)) > 90_000 ||
      key.length > 160 || signature.length > 112) return null;
  try {
    const der = Buffer.from(key, "base64");
    const publicKey = createPublicKey({ key: der, type: "spki", format: "der" });
    if (publicKey.asymmetricKeyDetails?.namedCurve !== "prime256v1" ||
        !publicKey.export({ type: "spki", format: "der" }).equals(der) ||
        !verify("sha256", Buffer.concat([Buffer.from(time + "\n"), req.rawBody]), publicKey,
          Buffer.from(signature, "base64"))) return null;
    return createHash("sha256").update(der).digest("hex");
  } catch {
    return null;
  }
}

// Standard text input $0.10, cached $0.01, total output $0.50 / 1M tokens.
// 추론 토큰은 output_tokens에 포함된다. 별도 캐시 쓰기, 인프라 비용과 세금은 포함하지 않는다.
function estimateNanoUsd(usage) {
  return (usage.input_tokens - usage.cached_tokens) * 100 +
    usage.cached_tokens * 10 + usage.output_tokens * 500;
}

// 재서명된 동일 요청만 잠시 합친다. 원문 대신 순서가 포함된 해시와 벡터만 보관한다.
function createEmbeddingLookup(run) {
  const cache = new Map();
  return async (names, apiKey, device) => {
    const id = createHash("sha256").update(device).update(JSON.stringify(names)).digest("hex");
    const now = Date.now();
    for (const [key, entry] of cache) if (entry.until <= now) cache.delete(key);
    if (cache.has(id)) return cache.get(id).result;
    if (cache.size >= 8) {
      const finished = [...cache.keys()].find(key => cache.get(key).until !== Infinity);
      if (!finished) throw failure("rate");
      cache.delete(finished);
    }
    const entry = { result: run({ names }, apiKey), until: Infinity };
    cache.set(id, entry);
    try {
      const result = await entry.result;
      const { model, vectors, usage } = result;
      console.info(JSON.stringify({
        feature: "store_embedding", model, rows: vectors.length, input_tokens: usage.input_tokens,
        estimated_nano_usd: usage.input_tokens * 130 // $0.13 / 1M input tokens
      }));
      entry.result = result;
      entry.until = Date.now() + 45_000;
      return result;
    } catch (error) {
      cache.delete(id);
      throw error;
    }
  };
}

function createHandler(run = classify, runEmbed = embed, acceptPlayToken = null) {
  const recentClassifications = new Map();
  const recentEmbeddings = new Map();
  const lookup = createEmbeddingLookup(runEmbed);
  return async function handle(req, res) {
    res.set("Cache-Control", "no-store");
    const fail = status => res.status(status).end();
    if (req.method !== "POST" && req.method !== "GET") return fail(405);
    const isEmbed = req.path === "/embed";
    if ((!isEmbed && req.path !== "/") || Object.keys(req.query).length) return fail(400);
    if (req.method === "GET") {
      if (req.rawBody?.length) return fail(400);
      req.rawBody = Buffer.alloc(0);
    }
    if (!Buffer.isBuffer(req.rawBody) || req.rawBody.length > 32768) return fail(413);
    const device = verifiedDevice(req, Date.now());
    if (!device) return fail(403);
    if (acceptPlayToken) {
      if (!await acceptPlayToken(req.get("X-Firebase-AppCheck"))) return fail(403);
    } else if (device !== process.env.MT_DEVICE_SHA256) return fail(403);
    const apiKey = process.env.MONEYTALK_LUNA_API_KEY;
    if (!apiKey?.trim()) return fail(503);
    if (req.method === "GET") return fail(204);
    if (!req.is("application/json")) return fail(400);
    const names = isEmbed ? normalizeNames(req.body) : null;
    if (isEmbed ? !names : !isValidPayload(req.body)) return fail(400);

    // 기기별 재전송과 분당 한도를 구분하고 키가 여러 개여도 전체 상한을 적용한다.
    const now = Date.now();
    const recent = isEmbed ? recentEmbeddings : recentClassifications;
    for (const [id, entry] of recent) if (now - entry.at > 180_000) recent.delete(id);
    const id = createHash("sha256").update(device).update(req.get("X-MT-Time")).update(req.rawBody).digest("hex");
    if (recent.has(id)) return fail(409);
    const limit = isEmbed ? 30 : 15;
    const minute = [...recent.values()].filter(entry => now - entry.at < 60_000);
    if (minute.length >= 4 * limit || minute.filter(entry => entry.device === device).length >= limit) {
      return fail(429);
    }
    recent.set(id, { at: now, device });
    try {
      if (isEmbed) {
        const { model, dimensions, vectors } = await lookup(names, apiKey, device);
        return res.status(200).json({ model, dimensions, vectors });
      }
      const { items, usage } = await run(req.body, apiKey);
      console.info(JSON.stringify({
        feature: req.body.kind, model: "gpt-6-luna", effort: "high", rows: items.length,
        ...usage, estimated_nano_usd: estimateNanoUsd(usage)
      }));
      return res.status(200).json({ items });
    } catch (error) {
      const status = { quota: 402, rate: 429, unavailable: 503, invalid: 400 }[error.code] || 502;
      console.warn(JSON.stringify({ feature: isEmbed ? "store_embedding" : req.body.kind, status }));
      return fail(status);
    }
  };
}

module.exports = { createHandler, estimateNanoUsd };

