"use strict";

const { createHandler } = require("./gateway");
const { classify } = require("./classifier");
const { embed } = require("./embeddings");
const { failure } = require("./openai");

// google-services.json의 com.sanha.moneytalk Android 등록 정보. 다른 Firebase 앱 토큰은 거부한다.
const ANDROID_APP_ID = "1:697533481824:android:2eea5bcc093860e5721405";
const DAILY_LIMITS = { classification: 1000, embedding: 2500 };

// 한국 시간 기준으로 모델 호출 전에 1회를 예약한다. 응답을 받지 못해도 과금됐을 수 있어 되돌리지 않는다.
async function reserveDailyCall(ref, feature) {
  const day = new Date(Date.now() + 9 * 3600_000).toISOString().slice(0, 10);
  let timer;
  try {
    const counter = ref("_server/moneytalkPlayQuota/" + day + "/" + feature);
    const result = await Promise.race([
      counter.transaction(current => {
        if (current === null) return 1;
        if (Number.isSafeInteger(current) && current >= 0 && current < DAILY_LIMITS[feature]) {
          return current + 1;
        }
        return undefined;
      }, undefined, false),
      new Promise(resolve => { timer = setTimeout(() => resolve(null), 5000); })
    ]);
    if (result?.committed === true) return;
  } catch {
    // 권한 오류나 연결 장애로 한도를 확인하지 못하면 모델을 호출하지 않는다.
  } finally {
    clearTimeout(timer);
  }
  throw failure("unavailable");
}

function createPlayHandler(verifyToken, ref, run = classify, runEmbed = embed) {
  async function acceptPlayToken(token) {
    if (typeof token !== "string" || !token || token.length > 8192) return false;
    try {
      const verified = await verifyToken(token);
      return verified.appId === ANDROID_APP_ID && !verified.alreadyConsumed;
    } catch {
      return false;
    }
  }

  // 임베딩은 캐시 적중과 동일 요청 합치기가 끝난 뒤에만 예약한다.
  return createHandler(async (input, apiKey) => {
    await reserveDailyCall(ref, "classification");
    return run(input, apiKey);
  }, async (input, apiKey) => {
    await reserveDailyCall(ref, "embedding");
    return runEmbed(input, apiKey);
  }, acceptPlayToken);
}

module.exports = { createPlayHandler };
