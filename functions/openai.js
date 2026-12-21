"use strict";

function failure(code = "upstream") {
  return Object.assign(new Error("Classification failed"), { code });
}

async function postOpenAi(endpoint, request, apiKey, fetchImpl) {
  if (typeof apiKey !== "string" || !apiKey.trim()) throw failure("unavailable");

  let response;
  let body;
  try {
    response = await fetchImpl("https://api.openai.com/v1/" + endpoint, {
      method: "POST",
      redirect: "error",
      signal: AbortSignal.timeout(50_000),
      headers: { Authorization: "Bearer " + apiKey, "Content-Type": "application/json" },
      body: JSON.stringify(request)
    });
    body = await response.json();
  } catch {
    // 식별 정보가 섞일 수 있는 네트워크 오류 및 원본 응답은 전달하지 않는다.
    if (response?.status === 429) throw failure("rate");
    if (response?.status === 402) throw failure("quota");
    throw failure();
  }

  const error = body?.error;
  if (response.status === 402 ||
      [error?.code, error?.type].some(value => typeof value === "string" &&
        /^(insufficient_quota|billing_\w+|payment_required|insufficient_credits|credits_exhausted)$/.test(value)
      )) throw failure("quota");
  if (response.status === 429) throw failure("rate");
  if (!response.ok || error) throw failure();
  return body;
}

module.exports = { postOpenAi, failure };
