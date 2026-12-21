"use strict";

const { classification } = require("./prompts.json");
const { postOpenAi, failure } = require("./openai");

function exactKeys(value, keys) {
  return value !== null && typeof value === "object" && !Array.isArray(value) &&
    Object.keys(value).length === keys.length && keys.every(key => Object.hasOwn(value, key));
}

function validText(value, limit) {
  if (typeof value !== "string" || value.length > limit || !value.trim()) return false;
  if (/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value)) return false;
  // 카드·계좌·전화번호가 공백이나 구분자로 나뉜 경우도 전송하지 않는다.
  return !/\p{Nd}(?:[\s.,/()\-]*\p{Nd}){6}|@|https?:\/\/|\p{Nd}[\p{Nd},]*\s*원/iu.test(value.normalize("NFKC"));
}

function isValidPayload(payload) {
  if (!exactKeys(payload, ["kind", "items", "categories"])) return false;
  const { kind, items, categories } = payload;
  if (kind !== "expense" && kind !== "income") return false;
  if (!Array.isArray(items) || !items.length || items.length > (kind === "expense" ? 13 : 50)) {
    return false;
  }
  if (!Array.isArray(categories) || !categories.length || categories.length > 80) return false;
  for (const item of items) {
    if (!validText(item, 120)) return false;
  }
  const names = new Set();
  for (const category of categories) {
    if (!validText(category, 32) || category !== category.trim()) return false;
    const name = category.normalize("NFKC").toLowerCase().replace(/\s/g, "");
    if (name === "미분류" || names.has(name)) return false;
    names.add(name);
  }
  return true;
}

function requestBody({ kind, items, categories }) {
  const rows = items.map((text, index) => ({ id: index + 1, text }));
  return {
    model: "gpt-6-luna",
    reasoning: { effort: "high" },
    store: false,
    max_output_tokens: 4096,
    instructions: classification,
    input: JSON.stringify({ kind, items: rows }),
    text: {
      format: {
        type: "json_schema",
        name: "moneytalk_categories",
        strict: true,
        schema: {
          type: "object",
          properties: {
            items: {
              type: "array",
              items: {
                type: "object",
                properties: {
                  id: { type: "integer", enum: rows.map(row => row.id) },
                  category: { type: "string", enum: categories }
                },
                required: ["id", "category"],
                additionalProperties: false
              }
            }
          },
          required: ["items"],
          additionalProperties: false
        }
      }
    }
  };
}

function readResult(response, { categories, items }) {
  if (response?.status !== "completed" || response.error || response.incomplete_details ||
      !Array.isArray(response.output)) throw failure();
  const messages = response.output.filter(part => part?.type !== "reasoning");
  const message = messages[0];
  if (messages.length !== 1 || message?.type !== "message" ||
      (message.status !== undefined && message.status !== "completed") ||
      (message.role !== undefined && message.role !== "assistant") ||
      !Array.isArray(message.content) || message.content.length !== 1 ||
      message.content[0]?.type !== "output_text" ||
      typeof message.content[0].text !== "string") throw failure();
  const result = JSON.parse(message.content[0].text);
  if (!exactKeys(result, ["items"]) || !Array.isArray(result.items) ||
      result.items.length !== items.length) throw failure();

  const ordered = new Array(items.length);
  for (const row of result.items) {
    if (!exactKeys(row, ["id", "category"]) || !Number.isInteger(row.id) ||
        row.id < 1 || row.id > items.length || ordered[row.id - 1] ||
        !categories.includes(row.category)) throw failure();
    ordered[row.id - 1] = row;
  }

  // 추론 토큰은 출력에, 캐시 토큰은 입력에 이미 포함된다.
  const usage = {
    input_tokens: response.usage?.input_tokens,
    output_tokens: response.usage?.output_tokens,
    reasoning_tokens: response.usage?.output_tokens_details?.reasoning_tokens ?? 0,
    cached_tokens: response.usage?.input_tokens_details?.cached_tokens ?? 0
  };
  if (!Object.values(usage).every(n => Number.isSafeInteger(n) && n >= 0) ||
      usage.cached_tokens > usage.input_tokens || usage.reasoning_tokens > usage.output_tokens) {
    throw failure();
  }
  return { items: ordered, usage };
}

async function classify(payload, apiKey, fetchImpl = fetch) {
  if (!isValidPayload(payload)) throw failure("invalid");
  const body = await postOpenAi("responses", requestBody(payload), apiKey, fetchImpl);
  try {
    return readResult(body, payload);
  } catch {
    throw failure();
  }
}

module.exports = { classify, isValidPayload };
