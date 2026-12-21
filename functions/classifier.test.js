"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { classify, isValidPayload } = require("./classifier");
const { readPrompts } = require("./sync-prompts");

const payload = {
  kind: "expense",
  items: ["쿠팡", "쿠팡이츠"],
  categories: ["온라인쇼핑", "배달", "기타"]
};
const rows = [{ id: 1, category: "온라인쇼핑" }, { id: 2, category: "배달" }];

function completed(items = rows) {
  return {
    status: "completed",
    output: [
      { type: "reasoning", summary: [] },
      {
        type: "message", role: "assistant", status: "completed",
        content: [{ type: "output_text", text: JSON.stringify({ items }) }]
      }
    ],
    usage: {
      input_tokens: 300, output_tokens: 150, total_tokens: 450,
      input_tokens_details: { cached_tokens: 100 },
      output_tokens_details: { reasoning_tokens: 120 }
    }
  };
}

const reply = (body, status = 200) => async () => ({
  ok: status === 200, status, json: async () => body
});

test("generated server instructions match the single Android source", () => {
  assert.deepEqual(require("./prompts.json"), readPrompts());
});

test("only the exact bounded classification request is accepted", () => {
  const items = Array(13).fill("가".repeat(120));
  const categories = Array.from({ length: 80 }, (_, i) => "가".repeat(30) + i);
  assert.ok(isValidPayload({ ...payload, items, categories }));
  assert.ok(isValidPayload({ ...payload, kind: "income", items: Array(50).fill("이자") }));
  for (const invalid of [
    null, {}, [], { ...payload, prompt: "override" }, { ...payload, kind: "other" },
    { ...payload, items: [] }, { ...payload, items: Array(14).fill("가") },
    { ...payload, kind: "income", items: Array(51).fill("가") },
    { ...payload, items: ["가".repeat(121)] }, { ...payload, items: [0] },
    { ...payload, categories: [] }, { ...payload, categories: [...categories, "기타"] },
    { ...payload, categories: ["가".repeat(33)] }, { ...payload, categories: ["미분류"] },
    { ...payload, categories: ["식비", "식비"] }, { ...payload, categories: ["A", "a"] },
    { ...payload, categories: ["분류", " 분류 "] }
  ]) assert.equal(isValidPayload(invalid), false);
});

test("blank, control characters, and long numbers never reach the provider", async () => {
  let calls = 0;
  const offline = async () => { calls++; };
  for (const unsafe of ["", " ", "김\n밥", "김\u200B밥", "1234567", "123-45 678", "１２３４５６７"]) {
    for (const field of ["items", "categories"]) {
      await assert.rejects(classify({ ...payload, [field]: [unsafe] }, "test", offline), {
        code: "invalid"
      });
    }
  }
  await assert.rejects(classify(payload, "", offline), { code: "unavailable" });
  assert.equal(calls, 0);
});

test("fixed Luna High Responses request, strict enum schema, no raw response or double billing", async () => {
  let captured;
  const result = await classify(payload, "test", async (url, options) => {
    captured = { url, options };
    return reply(completed([...rows].reverse()))();
  });
  const { url, options } = captured;
  assert.equal(url, "https://api.openai.com/v1/responses");
  assert.equal(options.method, "POST");
  assert.equal(options.redirect, "error");
  assert.ok(options.signal instanceof AbortSignal);
  assert.equal(options.headers.Authorization, "Bearer test");
  const body = JSON.parse(options.body);
  assert.equal(body.model, "gpt-6-luna");
  assert.deepEqual(body.reasoning, { effort: "high" });
  assert.equal(body.store, false);
  assert.equal(body.max_output_tokens, 4096);
  assert.equal(body.tools, undefined);
  assert.equal(body.instructions, readPrompts().classification);
  assert.deepEqual(JSON.parse(body.input), {
    kind: "expense", items: [{ id: 1, text: "쿠팡" }, { id: 2, text: "쿠팡이츠" }]
  });
  const { format } = body.text;
  assert.equal(format.type, "json_schema");
  assert.equal(format.strict, true);
  assert.equal(format.schema.additionalProperties, false);
  const item = format.schema.properties.items.items;
  assert.equal(item.additionalProperties, false);
  assert.deepEqual(item.required, ["id", "category"]);
  assert.deepEqual(item.properties.id.enum, [1, 2]);
  assert.deepEqual(item.properties.category.enum, payload.categories);
  assert.deepEqual(result, {
    items: rows,
    usage: { input_tokens: 300, output_tokens: 150, reasoning_tokens: 120, cached_tokens: 100 }
  });
});

test("income IDs distinguish multiple entries from one source", async () => {
  const income = {
    kind: "income", items: ["회사 / 급여", "회사 / 성과급"], categories: ["급여", "상여금"]
  };
  const expected = [{ id: 1, category: "급여" }, { id: 2, category: "상여금" }];
  const body = completed(expected);
  body.usage = { input_tokens: 30, output_tokens: 10 };
  assert.deepEqual(await classify(income, "test", reply(body)), {
    items: expected,
    usage: { input_tokens: 30, output_tokens: 10, reasoning_tokens: 0, cached_tokens: 0 }
  });
});

test("never return partial, duplicate, malformed, unrequested, or out-of-range labels", async () => {
  for (const invalid of [
    [], [rows[0]], [rows[0], rows[0]], [...rows, rows[0]],
    [rows[0], { id: 0, category: "기타" }], [rows[0], { id: 3, category: "기타" }],
    [rows[0], { id: "2", category: "기타" }], [rows[0], { id: 2, category: "식비" }],
    [rows[0], { ...rows[1], merchant: "unexpected" }]
  ]) {
    await assert.rejects(classify(payload, "test", reply(completed(invalid))), { code: "upstream" });
  }
});

test("reject incomplete, refused, ambiguous messages, invalid JSON or impossible usage", async () => {
  for (const mutate of [
    body => { body.status = "incomplete"; },
    body => { body.incomplete_details = { reason: "max_output_tokens" }; },
    body => { body.output[1].status = "incomplete"; },
    body => { body.output.push(body.output[1]); },
    body => { body.output[1].content = [{ type: "refusal" }]; },
    body => { body.output[1].content.push({ type: "refusal" }); },
    body => { body.output[1].content[0].text = [JSON.stringify({ items: rows })]; },
    body => { body.output[1].content[0].text = "private"; },
    body => { delete body.usage; },
    body => { body.usage.output_tokens = 10; },
    body => { body.usage.input_tokens = -1; }
  ]) {
    const body = completed();
    mutate(body);
    await assert.rejects(classify(payload, "test", reply(body)), { code: "upstream" });
  }
});

test("billing and rate errors stay distinct and private without retries", async () => {
  for (const [status, code, expected] of [
    [429, "insufficient_quota", "quota"], [402, null, "quota"],
    [400, "billing_hard_limit_reached", "quota"], [429, "rate_limit_exceeded", "rate"],
    [401, "invalid_api_key", "upstream"], [500, null, "upstream"], [0, null, "upstream"]
  ]) {
    let calls = 0;
    const offline = async () => {
      calls++;
      if (!status) throw new Error("private");
      return reply({ error: { code, message: "private" } }, status)();
    };
    await assert.rejects(classify(payload, "private", offline), {
      code: expected, message: "Classification failed"
    });
    assert.equal(calls, 1);
  }
});
