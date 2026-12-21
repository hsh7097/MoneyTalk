"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { embed, normalizeNames } = require("./embeddings");

const model = "text-embedding-3-large";
const payload = { names: [" 가상 약국 ", "ＣaFe West"] };

function example() {
  return {
    model,
    usage: { prompt_tokens: 12, total_tokens: 12 },
    data: [1, 0].map(index => ({
      index,
      embedding: Array.from({ length: 768 }, (_, i) => i === index ? 1 : 0)
    }))
  };
}

const reply = (body, status = 200) => async () => ({
  ok: status === 200, status, json: async () => body
});

test("only bounded distinct Korean and English merchant names are accepted", () => {
  assert.deepEqual(normalizeNames(payload), ["가상약국", "cafewest"]);
  assert.deepEqual(normalizeNames({ names: ["GS25", "11번가", "㈜가게"] }),
    ["gs25", "11번가", "(주)가게"]);
  const names = Array.from({ length: 48 }, (_, i) => "가".repeat(118) + i);
  assert.deepEqual(normalizeNames({ names }), names);
  for (const input of [
    null, [], {}, { ...payload, sms: "not allowed" }, { ...payload, dimensions: 1024 },
    { ...payload, model: "another" }, { names: [] }, { names: [...names, "한도초과"] },
    { names: ["가".repeat(121)] }, { names: ["cafe", "Ca Fe"] }, { names: ["㈜가게", "(주)가게"] }
  ]) assert.equal(normalizeNames(input), null);
});

test("sensitive or malformed input fails the entire batch before transmission", async () => {
  let calls = 0;
  const offline = async () => { calls++; };
  for (const bad of [
    1, null, {}, ["카페"], "123", " ", "카\n페", "카\u200B페", "카\u2028페",
    "카페1234567", "가게 123-456-78", "가게１２３４５６７", "가게123/45.678",
    "가게 1,000원", "가게 5만원", "1달러 결제", "₩100 카페", "KRW 250 가게",
    "email@example.com", "HTTPS://example.com", "www.shop.kr", "shop.kr/path"
  ]) {
    await assert.rejects(embed({ names: ["식당", bad] }, "offline", offline), { code: "invalid" });
  }
  await assert.rejects(embed(payload, "", offline), { code: "unavailable" });
  assert.equal(calls, 0);
});

test("fixed shortened float model, normalized names only and ordered vectors", async () => {
  let captured;
  const data = example();
  const result = await embed(payload, "offline", async (url, options) => {
    captured = { url, options };
    return reply(data)();
  });
  const { url, options } = captured;
  assert.equal(url, "https://api.openai.com/v1/embeddings");
  assert.equal(options.headers.Authorization, "Bearer offline");
  assert.equal(options.method, "POST");
  assert.equal(options.redirect, "error");
  assert.ok(options.signal instanceof AbortSignal);
  assert.deepEqual(JSON.parse(options.body), {
    input: ["가상약국", "cafewest"], model, encoding_format: "float", dimensions: 768
  });
  assert.deepEqual(result, {
    model, dimensions: 768, vectors: [data.data[1].embedding, data.data[0].embedding],
    usage: { input_tokens: 12 }
  });
});

test("mismatched model, partial rows, malformed usage and unusable vectors fail closed", async () => {
  for (const mutate of [
    body => { body.model = "another"; },
    body => { body.data.pop(); },
    body => { body.data[0].index = 0; },
    body => { body.data[0].index = "1"; },
    body => { body.data[0].index = 2; },
    body => { body.data[0].embedding.pop(); },
    body => { body.data[0].embedding[0] = NaN; },
    body => { body.data[0].embedding[0] = "1"; },
    body => { body.data[0].embedding.fill(0); },
    body => { delete body.usage; },
    body => { body.usage.prompt_tokens = -1; }
  ]) {
    const body = example();
    mutate(body);
    await assert.rejects(embed(payload, "offline", reply(body)), { code: "upstream" });
  }
});

test("embedding requests preserve sanitized payment, rate and network failures", async () => {
  for (const [code, status, provider] of [
    ["quota", 429, "insufficient_quota"], ["quota", 402, ""],
    ["rate", 429, "rate_limit_exceeded"], ["upstream", 503, ""]
  ]) {
    const failure = reply({ error: { code: provider, message: "private" } }, status);
    await assert.rejects(embed(payload, "offline", failure), { code, message: "Classification failed" });
  }
});
