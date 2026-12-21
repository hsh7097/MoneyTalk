"use strict";

const { postOpenAi, failure } = require("./openai");

const MODEL = "text-embedding-3-large";
const DIMENSIONS = 768;
const blocked = /\p{Nd}(?:[.,/()\-]*\p{Nd}){6}|@|:\/\/|www\.|\.[a-z]{2,}(?:[./?#:]|$)|\p{Sc}|\p{Nd}(?:[천만]?원|krw|usd|엔|달러|유로)|(?:krw|usd)\p{Nd}/u;

function normalizeNames(payload) {
  if (!payload || typeof payload !== "object" || Array.isArray(payload) ||
      Object.keys(payload).length !== 1 || !Object.hasOwn(payload, "names") ||
      !Array.isArray(payload.names) || !payload.names.length || payload.names.length > 48) return null;
  const names = new Set();
  for (const raw of payload.names) {
    if (typeof raw !== "string" || raw.length > 120 || /[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(raw)) {
      return null;
    }
    const name = raw.normalize("NFKC").toLowerCase().replace(/\s/g, "");
    if (name.length > 120 || !/[가-힣ㄱ-ㅎㅏ-ㅣᄀ-ᇿa-z]/.test(name) ||
        blocked.test(name) || names.has(name)) return null;
    names.add(name);
  }
  return [...names];
}

async function embed(payload, apiKey, fetchImpl = fetch) {
  const names = normalizeNames(payload);
  if (!names) throw failure("invalid");
  const body = await postOpenAi("embeddings", {
    model: MODEL, input: names, encoding_format: "float", dimensions: DIMENSIONS
  }, apiKey, fetchImpl);
  const tokens = body?.usage?.prompt_tokens;
  if (body?.model !== MODEL || !Array.isArray(body.data) || body.data.length !== names.length ||
      !Number.isSafeInteger(tokens) || tokens < 1) throw failure();

  const vectors = new Array(names.length);
  for (const row of body.data) {
    const index = row?.index;
    const vector = row?.embedding;
    if (!Number.isInteger(index) || index < 0 || index >= names.length || vectors[index] ||
        !Array.isArray(vector) || vector.length !== DIMENSIONS ||
        !vector.every(value => Number.isFinite(value) && Math.abs(value) <= 1) ||
        !vector.some(value => value !== 0)) throw failure();
    vectors[index] = vector;
  }
  return { model: MODEL, dimensions: DIMENSIONS, vectors, usage: { input_tokens: tokens } };
}

module.exports = { embed, normalizeNames };
