---
type: reference
title: AI Credit And Monetization Policy
description: AI 크레딧 차감/충전, 광고 gate, 유료화 후속 계획을 현재 구현과 계획으로 나눠 정리한다.
tags: [moneytalk, ai-credit, monetization, reward-ad, billing]
resource: app/src/main/java/com/sanha/moneytalk/core/ad/
timestamp: 2026-07-12T23:14:00+09:00
status: draft
---

# AI Credit And Monetization Policy

> 기준: 흡수된 AI 크레딧/심층 분석/수익화 원문 내용을 KB용으로 재작성

## 현재 구현 정책

| 기능 | 비용/보상 | 구현 기준 |
|---|---:|---|
| 기기 분석·로컬 조회·지난 대화 | 무료 | 질문·분석 내용을 원격 모델에 보내지 않고 기기에서 처리 |
| 확인한 원격 AI 질문 | 1크레딧 차감 | 기존 무료 플랜 광고 조건을 따르고 실패·추가 확인·변경 제안만 처리한 경우 선차감액을 반환 |
| 이전 문자 기록 월 데이터 가져오기 | 월 1개당 1크레딧 차감 | 월별 coverage가 부족한 과거 월을 사용자가 요청할 때 |
| 보상형 광고 1회 시청 | 2크레딧 고정 지급 | RTDB `reward_ad_chat_count` 값과 무관하게 현재 앱 정책은 2크레딧으로 고정 |
| 앱 첫 실행 보상 | 5크레딧 1회 지급 | `initial_ai_credit_granted` flag 기준으로 1회만 지급 |
| 유료 플랜 사용자 | 크레딧 UI/차감 미노출 | `ServiceTier.PREMIUM` 기반으로 비활성 취급 |

## Gate 조건

| Gate | 의미 |
|---|---|
| release 빌드 | 비릴리즈 빌드에서는 광고 로드/표시, 크레딧 차감/충전, 레거시 마이그레이션 쓰기를 수행하지 않는다. |
| personal 빌드 | 개인 설치 기본값이다. release의 서명, 최적화, Play Integrity 제공자를 사용한다. 광고 SDK 자동 초기화와 앱 ID 메타데이터를 제거하고 테스트 옵션도 항상 false로 고정한다. RTDB 설정과 관계없이 광고·크레딧 기능이 꺼진다. 외부 AI 호출에는 공급자별 요금이 적용된다. |
| test override 빌드 | `-Pmoneytalk.monetizationTestOverride=true`로 빌드한 실기기 검증 APK에서만 debug/develop release gate를 우회한다. |
| RTDB `/config/credit_ad_enable=true` | AI 크레딧 UI와 차감/충전 기능 활성화 조건이다. 값이 없거나 false면 숨긴다. |
| RTDB `/config/reward_ad_enabled=true` | 보상형 광고와 광고 기반 충전 흐름 활성 조건이다. |
| FREE tier | FREE 사용자만 크레딧 차감/광고 충전 흐름을 탄다. PREMIUM은 차감하지 않는다. |

대표 RTDB 설정:

```json
{
  "credit_ad_enable": true,
  "reward_ad_enabled": true,
  "reward_ad_chat_count": 2
}
```

> `reward_ad_chat_count`는 기존 RTDB 필드로 남아 있을 수 있으나, 현재 앱의 AI 크레딧 보상 금액은 2크레딧 고정이다.

## 월별 SMS 동기화 CTA

초기/증분 동기화는 무료 기본 범위로 수행한다. 사용자가 과거 월로 이동했을 때 `SyncCoverageRepository` 기준 coverage가 부족하면 월별 CTA를 보여주고, 해당 월 custom range 동기화에 1크레딧을 차감한다.

크레딧이 부족하면 보상형 광고 1회 시청으로 기본 2크레딧을 충전한 뒤 다시 차감한다. 광고 로드/표시/보상 실패 시 과거 월 데이터 가져오기를 우회 실행하지 않는다.

월별 요청은 사용자가 처음 누른 시점의 삭제 gate epoch를 광고 보상과 sync 시작까지 유지한다. 전체 삭제로 요청이 무효화되거나 시작된 월 sync가 취소·실패하면 `charged=true`로 실제 차감된 1크레딧만 `month_sync_refund` 원장으로 복구한다. 기능 비활성으로 차감하지 않은 요청에는 환불 크레딧을 만들지 않는다.

SMS 권한을 먼저 확인한 뒤 광고 전체 화면을 띄운다. 권한이 거부되면 광고를 표시하지 않고 충전 다이얼로그와 pending 요청을 유지한다. 광고를 실제로 띄울 때는 `showFullSyncAdDialog`만 끄고 pending epoch를 보존한다. 다이얼로그 취소와 광고 실패는 pending 요청을 제거하고, 보상 성공은 보존한 epoch를 사용해 크레딧 지급 후 월별 sync를 계속한다. UI 닫기와 요청 취소를 같은 메서드로 처리하면 보상만 지급되고 sync가 시작되지 않는 회귀가 생긴다.

현재 환불 경계는 coroutine 취소·시작 거부·sync 실패를 보호하지만 프로세스 강제 종료를 넘는 영속 정산은 제공하지 않는다. 유료 구매 크레딧을 운영하기 전에는 월별 sync request ID, `PENDING/COMPLETED/REFUNDED` 상태와 재시작 reconciliation을 추가해야 한다.

## 개인용 및 Play 분류비와 결제 경계

- 앱의 자동 수입·지출 분류는 앱 크레딧을 차감하지 않는다. `grantPurchaseCredits`와 원장의 구매 토큰 필드는 준비돼 있지만 Play 결제 시작·영수증 검증·정산은 연결돼 있지 않다. 광고 수익도 AI 공급자 결제와 분리된다.
- [OpenAI 표준 단가](https://developers.openai.com/api/docs/pricing) 기준 2026년 12월 16일 Luna 일반 입력은 100만 토큰당 $0.10, 캐시 읽기 $0.01, 출력 $0.50이다. `high`는 추론 토큰 수에 영향을 주며 추론 토큰은 이미 출력에 포함된다.
- `functions/gateway.js`는 정상 응답 시 사용량과 `estimated_nano_usd`를 기록한다. 10억으로 나눈 값이 달러다. 캐시 쓰기·세금·인프라·실패 또는 응답을 받지 못한 요청은 이 추정치에 포함되지 않는다. 실청구는 제공자 콘솔이 기준이다.
- 문자 임베딩과 동의하지 않은 Play 설치본의 거래처 임베딩은 기기에서 계산한다. 개인용과 동의한 Play 설치본의 [text-embedding-3-large](https://developers.openai.com/api/docs/models/text-embedding-3-large)는 입력 100만 토큰당 $0.13이다. 이전 시와 새 가게가 들어올 때 기기에 없는 이름만 요청한다. 키 여러 개로 프로젝트의 요청 한도가 늘지 않는다. OpenAI 분류는 중계 서버에만 키를 두고 결제 한도와 일시적인 429를 구분한다. [분류 흐름](../category-classification/06-classification-tiers.md)을 참조한다.

## API 비용 방어 장치

| 장치 | 비용 영향 |
|---|---|
| SMS Regex Fast Path | 룰 커버 발신번호는 임베딩/LLM 없이 파싱 |
| SMS Vector/패턴 캐시 | 유사 패턴은 재사용 |
| `LocalChatQueryRouter` | 안전한 단순 조회는 Gemini analyzer/final/summary 호출 없음 |
| Gemini Flash Lite 기본값 | 운영 기본 모델 비용 억제 |
| 크레딧 단가 고정 | FREE 사용자 사용량을 체감 가능한 단위로 제한 |

## 후속 계획

| 계획 | 현재 상태 | 주의점 |
|---|---|---|
| Play Billing `premium_monthly_7900` | 후속 | 결제 토큰 서버 검증, 환불/중복 지급 방지 필요 |
| 프리미엄 구독 UI | 후속 | FREE/PREMIUM gate와 크레딧 미노출 정책 동기화 필요 |
| 결제 기반 크레딧 패키지 | 후속 | 서버 검증과 ledger idempotency가 먼저 필요 |
| JSON 기반 심층 재무 상담 | 후속 | 앱 계산 결과 JSON을 만들고 Gemini는 해석/문장화만 담당해야 함 |
| 유료/고크레딧 AI 기능 | 후속 | Pro/preview 모델은 내부 테스트 또는 고비용 기능에 제한 |

## 심층 분석 설계 원칙

- 원본 거래 전체를 모델에 던지고 계산을 맡기지 않는다.
- 앱이 기간/카테고리/카드/가게별 집계 JSON을 만든다.
- Gemini는 앱이 계산한 값만 인용하고, 비율/평균/증감률이 JSON에 없으면 새로 계산하지 않는다.
- 데이터가 부족한 경우 추정하지 않고 추가 데이터 필요 또는 판단 불가를 안내한다.

## 변경 시 검증 질문

1. debug/release gate가 뒤섞이지 않았는가?
2. RTDB 값이 없거나 false일 때 크레딧 UI와 차감 로직이 완전히 숨겨지는가?
3. 광고 실패 시 유료성 기능이 우회 실행되지 않는가?
4. PREMIUM 사용자에게 크레딧 부족/광고 충전 UI가 노출되지 않는가?
5. 채팅 로컬 조회가 Gemini 비용을 쓰지 않아도 사용자 과금 정책과 모순되지 않는가?
