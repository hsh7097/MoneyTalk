"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { generateKeyPairSync, createHash, sign } = require("node:crypto");
const { createHandler, estimateNanoUsd } = require("./gateway");

const pair = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
const der = pair.publicKey.export({ type: "spki", format: "der" });
const payload = { kind: "expense", items: ["가상-약국"], categories: ["의료/건강"] };
const usage = { input_tokens: 1500, cached_tokens: 500, output_tokens: 1204, reasoning_tokens: 1024 };

function request(body = payload, now = Date.now()) {
  const time = String(now);
  const rawBody = Buffer.from(body ? JSON.stringify(body) : "");
  const headers = {
    "X-MT-Time": time,
    "X-MT-Key": der.toString("base64"),
    "X-MT-Signature": sign("sha256", Buffer.concat([Buffer.from(time + "\n"), rawBody]),
      pair.privateKey).toString("base64")
  };
  return {
    method: body ? "POST" : "GET", path: "/", query: {}, body, rawBody,
    is: type => type === "application/json", get: name => headers[name]
  };
}

function response() {
  return {
    set() {},
    status(status) { this.code = status; return this; },
    json(value) { this.body = value; return this.code; },
    end() { return this.code; }
  };
}

test.beforeEach(() => {
  process.env.MT_DEVICE_SHA256 = createHash("sha256").update(der).digest("hex");
  delete process.env.MONEYTALK_LUNA_API_KEY;
});

test("only the registered signing key can check readiness, disabled until provisioned", async () => {
  const handler = createHandler();
  assert.equal(await handler(request(null), response()), 503);
  assert.equal(await handler(request(), response()), 503);
  process.env.MT_DEVICE_SHA256 = "0".repeat(64);
  assert.equal(await handler(request(null), response()), 403);
});

test("timestamp, body, payload and replay checks run before classification", async () => {
  process.env.MONEYTALK_LUNA_API_KEY = "offline";
  let calls = 0;
  const handler = createHandler(async () => {
    calls++;
    return { items: [{ id: 1, category: "의료/건강" }], usage };
  });
  const tampered = request();
  tampered.rawBody[0] ^= 1;
  assert.equal(await handler(tampered, response()), 403);
  assert.equal(await handler(request(payload, Date.now() - 100000), response()), 403);
  assert.equal(await handler(request({ ...payload, sms: "private" }), response()), 400);
  assert.equal(await handler(request(null), response()), 204);
  assert.equal(calls, 0);
  const original = request();
  const res = response();
  assert.equal(await handler(original, res), 200);
  assert.deepEqual(res.body, { items: [{ id: 1, category: "의료/건강" }] });
  assert.equal(await handler(original, response()), 409);
  assert.equal(calls, 1);
});

test("billing failure is separate from temporary rate limits", async () => {
  process.env.MONEYTALK_LUNA_API_KEY = "offline";
  for (const [code, status] of [["quota", 402], ["rate", 429], ["upstream", 502]]) {
    const handler = createHandler(async () => { throw Object.assign(new Error(), { code }); });
    assert.equal(await handler(request(), response()), status);
  }
});

test("cached input is discounted and reasoning is counted only once", () => {
  assert.equal(estimateNanoUsd(usage), 707000);
  assert.equal(estimateNanoUsd({ ...usage, reasoning_tokens: 0 }), 707000);
});

const merchant = { names: [" 가상 약국 "] };
const embedding = {
  model: "text-embedding-3-large", dimensions: 768,
  vectors: [Array.from({ length: 768 }, (_, i) => i === 1 ? 1 : 0)],
  usage: { input_tokens: 12 }
};
const embeddingRequest = (body = merchant, time = Date.now()) => ({
  ...request(body, time), path: "/embed"
});

test("embed requires a registered device, configured key and signed names-only request", async () => {
  let calls = 0;
  const handler = createHandler(async () => assert.fail(), async () => { calls++; return embedding; });
  assert.equal(await handler(embeddingRequest(null), response()), 503);
  assert.equal(await handler(embeddingRequest(), response()), 503);
  process.env.MONEYTALK_LUNA_API_KEY = "offline";
  assert.equal(await handler(embeddingRequest(null), response()), 204);
  assert.equal(await handler({ ...embeddingRequest(), method: "GET" }, response()), 400);
  assert.equal(await handler({ ...embeddingRequest(), query: { key: "x" } }, response()), 400);
  assert.equal(await handler(embeddingRequest(payload), response()), 400);
  assert.equal(await handler(request(merchant), response()), 400);
  assert.equal(await handler(embeddingRequest({ names: ["카페100원"] }), response()), 400);
  const tampered = embeddingRequest();
  tampered.rawBody[0] ^= 1;
  assert.equal(await handler(tampered, response()), 403);
  process.env.MT_DEVICE_SHA256 = "0".repeat(64);
  assert.equal(await handler(embeddingRequest(null), response()), 403);
  assert.equal(await handler(embeddingRequest(), response()), 403);
  assert.equal(calls, 0);
});

test("replays blocked, freshly signed matching calls coalesced, metered once and expired", async t => {
  process.env.MONEYTALK_LUNA_API_KEY = "offline";
  let now = Date.now();
  t.mock.method(Date, "now", () => now);
  const info = t.mock.method(console, "info", () => {});
  let calls = 0;
  const handler = createHandler(async () => assert.fail(), async input => {
    assert.deepEqual(input, { names: ["가상약국"] });
    calls++;
    return embedding;
  });
  const initial = embeddingRequest();
  const res = response();
  assert.deepEqual(await Promise.all([
    handler(initial, res),
    handler(embeddingRequest({ names: ["가상약국"] }, now + 1), response())
  ]), [200, 200]);
  assert.deepEqual(res.body, {
    model: embedding.model, dimensions: embedding.dimensions, vectors: embedding.vectors
  });
  assert.equal(await handler(initial, response()), 409);
  assert.equal(await handler(embeddingRequest(merchant, now + 2), response()), 200);
  assert.equal(calls, 1);
  assert.equal(info.mock.callCount(), 1);
  assert.deepEqual(JSON.parse(info.mock.calls[0].arguments[0]), {
    model: embedding.model, rows: 1, feature: "store_embedding", input_tokens: 12,
    estimated_nano_usd: 1560
  });
  now += 45_001;
  assert.equal(await handler(embeddingRequest(), response()), 200);
  assert.equal(calls, 2);
});

test("embedding errors do not populate the cache", async () => {
  process.env.MONEYTALK_LUNA_API_KEY = "offline";
  const failures = ["quota", "rate", "upstream"];
  const handler = createHandler(async () => assert.fail(), async () => {
    if (failures.length) throw Object.assign(new Error(), { code: failures.shift() });
    return embedding;
  });
  const now = Date.now();
  for (const [offset, status] of [402, 429, 502, 200].entries()) {
    assert.equal(await handler(embeddingRequest(merchant, now + offset), response()), status);
  }
});

test("embedding cache is bounded and both request paths have independent minute limits", async t => {
  process.env.MONEYTALK_LUNA_API_KEY = "offline";
  t.mock.method(console, "info", () => {});
  const now = Date.now();
  let calls = 0;
  const handler = createHandler(async () => ({ items: [], usage }), async () => {
    calls++;
    return embedding;
  });
  for (let i = 0; i < 30; i++) {
    const body = { names: ["가상가게" + (i % 9)] };
    assert.equal(await handler(embeddingRequest(body, now + i), response()), 200);
  }
  assert.equal(calls, 30);
  assert.equal(await handler(embeddingRequest(), response()), 429);
  for (let i = 0; i < 15; i++) {
    assert.equal(await handler(request(payload, now + i), response()), 200);
  }
  assert.equal(await handler(request(payload, now + 15), response()), 429);
});

