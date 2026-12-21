"use strict";

const { onRequest } = require("firebase-functions/v2/https");
const { initializeApp } = require("firebase-admin/app");
const { getAppCheck } = require("firebase-admin/app-check");
const { getDatabaseWithUrl } = require("firebase-admin/database");
const { createHandler } = require("./gateway");
const { createPlayHandler } = require("./play");

// 분류와 임베딩은 같은 Secret Manager 버전을 사용한다. 재배포 시에도 연결을 유지한다.
exports.classifyMoneyTalk = onRequest({
  region: "asia-northeast3",
  maxInstances: 1,
  minInstances: 0,
  concurrency: 1,
  memory: "256MiB",
  timeoutSeconds: 60,
  secrets: ["MONEYTALK_LUNA_API_KEY"]
}, createHandler());

// 기존 개인용 중계와 Play 인증 및 일일 호출 한도를 분리한다.
const app = initializeApp();
exports.classifyMoneyTalkPlay = onRequest({
  region: "asia-northeast3",
  maxInstances: 1,
  minInstances: 0,
  concurrency: 4,
  memory: "256MiB",
  timeoutSeconds: 60,
  secrets: ["MONEYTALK_LUNA_API_KEY"]
}, createPlayHandler(
  token => getAppCheck(app).verifyToken(token),
  path => getDatabaseWithUrl("https://moneytalk-258e5-default-rtdb.firebaseio.com", app).ref(path)
));

