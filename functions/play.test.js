"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { createHash, generateKeyPairSync, sign } = require("node:crypto");
const { createPlayHandler } = require("./play");
const { createHandler } = require("./gateway");

const appId = "1:697533481824:android:2eea5bcc093860e5721405";
const key = () => generateKeyPairSync("ec", { namedCurve: "prime256v1" });
const device = key();
const expense = { kind: "expense", items: ["가상마켓"], categories: ["식비"] };
const names = { names: ["가상마켓"] };
const usage = { input_tokens: 11, output_tokens: 4, reasoning_tokens: 0, cached_tokens: 0 };

function request(body = expense, pair = device, time = Date.now(), token = "valid") {
  const rawBody = Buffer.from(body ? JSON.stringify(body) : "");
  const headers = {
    "X-MT-Time": String(time),
    "X-MT-Key": pair.publicKey.export({ type: "spki", format: "der" }).toString("base64"),
    "X-MT-Signature": sign("sha256", Buffer.concat([Buffer.from(time + "\n"), rawBody]),
      pair.privateKey).toString("base64"),
    "X-Firebase-AppCheck": token
  };
  return {
    method: body ? "POST" : "GET", path: body?.names ? "/embed" : "/", query: {}, body, rawBody,
    is: type => type === "application/json", get: name => headers[name]
  };
}

function response() {
  return {
    set() {},
    status(value) { this.code = value; return this; },
    json(body) { this.body = body; return this.code; },
    end() { return this.code; }
  };
}

function fixture(t, counters = new Map()) {
  const run = t.mock.fn(async () => ({ items: [{ id: 1, category: "식비" }], usage }));
  const embed = t.mock.fn(async () => ({ vectors: [[1]], dimensions: 1, model: "example", usage }));
  const verify = t.mock.fn(async token => {
    if (token === "expired") throw Error("private token");
    return { appId: token === "valid" ? appId : "another-app" };
  });
  const ref = t.mock.fn(path => ({
    async transaction(update) {
      const next = update(counters.has(path) ? counters.get(path) : null);
      if (next === undefined) return { committed: false };
      counters.set(path, next);
      return { committed: true };
    }
  }));
  return { handle: createPlayHandler(verify, ref, run, embed), ref, verify, counters, run, embed };
}

test.beforeEach(t => {
  process.env.MONEYTALK_LUNA_API_KEY = "synthetic-key";
  process.env.MT_DEVICE_SHA256 = createHash("sha256")
    .update(device.publicKey.export({ type: "spki", format: "der" })).digest("hex");
  t.mock.method(console, "info", () => {});
  t.mock.method(console, "warn", () => {});
});

test("both Play routes require App Check even for the personal device and readiness checks", async t => {
  const { handle, ref } = fixture(t);
  for (const path of ["/", "/embed"]) {
    const payload = path === "/" ? expense : names;
    for (const token of [null, "", "expired", "wrong-app", "a".repeat(8193)]) {
      assert.equal(await handle({ ...request(null, device, Date.now(), token), path }, response()), 403);
      assert.equal(await handle(request(payload, device, Date.now(), token), response()), 403);
    }
    assert.equal(await handle({ ...request(null, key()), path }, response()), 204);
    delete process.env.MONEYTALK_LUNA_API_KEY;
    assert.equal(await handle({ ...request(null), path }, response()), 503);
    process.env.MONEYTALK_LUNA_API_KEY = "synthetic-key";
  }
  assert.equal(ref.mock.callCount(), 0);
  const personal = createHandler();
  assert.equal(await personal(request(null, key()), response()), 403);
  assert.equal(await personal(request(null, device, Date.now(), null), response()), 204);
});

test("invalid signatures, stale timestamps and bad payloads cannot trigger a paid call", async t => {
  const { handle, ref, verify } = fixture(t);
  const modified = request();
  modified.rawBody[1] ^= 1;
  assert.equal(await handle(modified, response()), 403);
  assert.equal(await handle(request(names, device, Date.now() - 91_000), response()), 403);
  const otherCurve = generateKeyPairSync("ec", { namedCurve: "secp256k1" });
  assert.equal(await handle(request(expense, otherCurve), response()), 403);
  assert.equal(verify.mock.callCount(), 0);
  assert.equal(await handle(request({ ...expense, sms: "hidden" }), response()), 400);
  assert.equal(await handle(request({ names: ["구매 1,000원"] }), response()), 400);
  assert.equal(ref.mock.callCount(), 0);
});

test("signed replays are blocked per device and identical embedding batches share one reservation only on that device", async t => {
  const { handle, ref, run, embed } = fixture(t);
  const now = Date.now();
  const other = key();
  for (const payload of [expense, names]) {
    const original = request(payload, device, now);
    assert.equal(await handle(original, response()), 200);
    assert.equal(await handle(original, response()), 409);
    assert.equal(await handle(request(payload, other, now), response()), 200);
  }
  assert.equal(await handle(request(names, device, now + 1), response()), 200);
  const batch = { names: ["다른마켓"] };
  assert.deepEqual(await Promise.all([2, 3].map(n => handle(request(batch, device, now + n), response()))),
    [200, 200]);
  assert.equal(run.mock.callCount(), 2);
  assert.equal(embed.mock.callCount(), 3);
  assert.equal(ref.mock.callCount(), 5);
});

test("daily counters span instances, reject malformed state, and reset on the Korean date boundary", async t => {
  let now = Date.parse("2026-12-16T14:59:59Z");
  t.mock.method(Date, "now", () => now);
  const root = "_server/moneytalkPlayQuota/2026-12-16/";
  const counters = new Map([[root + "classification", 999], [root + "embedding", 2499]]);
  const first = fixture(t, counters);
  const second = fixture(t, counters);
  for (const payload of [expense, names]) {
    assert.deepEqual(await Promise.all([
      first.handle(request(payload), response()), second.handle(request(payload, key()), response())
    ]), [200, 503]);
  }
  assert.deepEqual([...counters.values()], [1000, 2500]);
  counters.set(root + "classification", "invalid");
  assert.equal(await second.handle(request(expense, key()), response()), 503);
  assert.equal(second.run.mock.callCount(), 0);
  assert.equal(second.embed.mock.callCount(), 0);
  now += 1000;
  assert.equal(await second.handle(request(), response()), 200);
  assert.equal(counters.get("_server/moneytalkPlayQuota/2026-12-17/classification"), 1);
});

test("quota failures are closed, upstream errors still count, and logs contain no request values", async t => {
  const { ref, verify, counters } = fixture(t);
  const privateFailure = () => { throw Error("private detail"); };
  for (const broken of [privateFailure, () => ({ transaction: async () => privateFailure() })]) {
    const handle = createPlayHandler(verify, broken, assert.fail, assert.fail);
    const res = response();
    assert.equal(await handle(request(), res), 503);
    assert.equal(res.body, undefined);
    assert.equal(await handle(request(names), response()), 503);
  }
  const failUpstream = createPlayHandler(verify, ref, privateFailure, privateFailure);
  assert.equal(await failUpstream(request(names), response()), 502);
  assert.equal(await failUpstream(request(), response()), 502);
  assert.deepEqual([...counters.values()], [1, 1]);
  for (const output of [console.info, console.warn]) {
    for (const call of output.mock.calls) {
      assert.doesNotMatch(JSON.stringify(call.arguments), /valid|가상마켓|synthetic-key|private detail|식비/);
    }
  }
});

test("Play enforces per-device and global rolling limits independently per feature", async t => {
  let now = Date.now();
  t.mock.method(Date, "now", () => now);
  const { handle, ref } = fixture(t);
  for (const [payload, limit] of [[expense, 15], [names, 30]]) {
    for (let user = 0; user < 4; user++) {
      const pair = key();
      for (let i = 0; i < limit; i++) {
        assert.equal(await handle(request(payload, pair, now + i), response()), 200);
      }
      assert.equal(await handle(request(payload, pair, now + limit), response()), 429);
    }
    assert.equal(await handle(request(payload, key()), response()), 429);
  }
  assert.equal(ref.mock.callCount(), 60 + 4);
  now += 60_001;
  assert.equal(await handle(request(), response()), 200);
  assert.equal(await handle(request(names), response()), 200);
});
