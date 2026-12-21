---
type: reference
title: Similarity And Pipeline Threshold Registry
description: MoneyTalk SMS/분류/채팅 관련 주요 임계값과 정책 소유자를 정리한다.
tags: [moneytalk, kb, threshold, similarity, sms, category]
resource: app/src/main/java/com/sanha/moneytalk/core/similarity/
timestamp: 2026-07-09T05:10:00+09:00
status: draft
---

# Similarity And Pipeline Threshold Registry

> 기준: 흡수된 프로젝트 컨텍스트 원문의 임계값 레지스트리를 KB용으로 재작성

임계값의 원칙은 `VectorSearchEngine`은 계산만 하고, 도메인별 `SimilarityPolicy` 구현체가 판단 기준을 소유한다는 것이다. 숫자를 바꿀 때는 이 문서를 먼저 보고 실제 구현체와 테스트를 함께 확인한다.

## SimilarityPolicy 계층

```text
VectorSearchEngine
-> cosineSimilarity/findTopK/findBestMatch
-> SimilarityPolicy
   -> SmsPatternSimilarityPolicy
   -> StoreNameSimilarityPolicy
   -> CategoryPropagationPolicy
-> Service/Repository 행동
```

## SMS 패턴 유사도

| 항목 | 값 | 의미 | 주요 소비자 |
|---|---:|---|---|
| `SmsPatternSimilarityPolicy.profile.confirm` | 0.92 | 결제 문자 패턴 판정 | `SmsPatternMatcher` |
| `SmsPatternSimilarityPolicy.profile.autoApply` | 0.95 | 캐시된 파싱 결과 재사용 | `SmsPatternMatcher` |
| `SmsPatternSimilarityPolicy.profile.group` | 0.95 | SMS 패턴 벡터 그룹핑 | `SmsGroupClassifier` |
| `NON_PAYMENT_CACHE_THRESHOLD` | 0.97 | 비결제 패턴 캐시 히트 | `SmsPatternMatcher` |
| `LLM_TRIGGER_THRESHOLD` | 0.80 | LLM 호출 후보 선별 | `SmsPatternMatcher` |
| `RemoteSmsRule.DEFAULT_MIN_SIMILARITY` | 0.94 | RTDB 원격 룰 매칭 최소 유사도 | `RemoteSmsRule` |
| `RemoteSmsRuleRepository.CACHE_TTL_MS` | 10분 | 원격 룰 메모리 캐시 TTL | `RemoteSmsRuleRepository` |

## SmsGroupClassifier 주요 상수

| 항목 | 값 | 의미 |
|---|---:|---|
| `GROUPING_SIMILARITY` | 0.95 | 벡터 그룹핑 유사도 |
| `SMALL_GROUP_MERGE_THRESHOLD` | 5 | 소그룹 병합 대상 멤버 수 상한 |
| `SMALL_GROUP_MERGE_MIN_SIMILARITY` | 0.90 | 소그룹 병합 시 대표 벡터 최소 유사도 |
| `SIMILARITY_GROUPING_MAX_SIZE` | 120 | 유사도 그룹핑 최대 SMS 수 |
| `LLM_CONCURRENCY` | 5 | LLM 병렬 동시 실행 수 |
| `LLM_FALLBACK_MAX_SAMPLES` | 10 | Step 4.5 배치 LLM chunk 크기 |
| `GROUP_CONTEXT_MAX_SAMPLES` | 10 | 그룹 LLM 컨텍스트 샘플 수 |
| `REGEX_SAMPLE_SIZE` | 5 | regex 생성 샘플 수 |
| `REGEX_MIN_SAMPLES` | 5 | regex 생성 최소 그룹 크기 |
| `REGEX_VALIDATION_MIN_PASS_RATIO` | 0.80 | regex 검증 최소 파싱 성공률 |
| `REGEX_NEAR_MISS_MIN_RATIO` | 0.60 | near-miss regex 재시도 기준 |
| `REGEX_FAILURE_THRESHOLD` | 2 | regex 생성 실패 쿨다운 기준 |
| `REGEX_FAILURE_COOLDOWN_MS` | 30분 | regex 생성 실패 쿨다운 |
| `GROUP_TIME_BUDGET_MS` | 10초 | 단일 그룹 처리 제한 |
| `STEP5_TIME_BUDGET_MS` | 20초 | Step 5 전체 제한 |
| `UNSTABLE_MEDIAN_MIN_SIMILARITY` | 0.92 | unstable 그룹 중앙값 기준 |
| `UNSTABLE_P20_MIN_SIMILARITY` | 0.88 | unstable 그룹 P20 기준 |
| `LEARNING_QUEUE_MAX_SIZE` | 1000 | 백그라운드 학습 큐 최대 크기 |

## 문자 식별 시각과 환불 중복 판정

| 코드 | 범위 | 용도 |
|---|---|---|
| `SmsInput.fromInbox` | 수신 시각 기준 7일 전부터 1분 후까지 | 수신함의 양수 발송 시각을 실시간 수신과 같은 ID에 사용한다. 값이 없거나 범위를 벗어나면 수신 시각을 쓴다. |
| `SmsIngestionWriter.FUZZY_TIME_MARGIN_MS` | 60초 | 서로 다른 ID를 대조할 때 원문 등 근거가 있는 경우에만 적용한다. |
| `RefundIncomeSemanticDedupe.CROSS_CHANNEL_WINDOW_MS` | 60초 | 앱 알림과 문자에 공통 거래 근거가 있는 경우에 한한다. 국민은행·국민체크의 별도 문자 쌍은 명시된 거래 시각과 금액이 일치해야 한다. |
| `RefundIncomeSemanticDedupe.DEFAULT_WINDOW_MS` | 3일 | 취소 알림과 실제 입금 후보를 대조할 최대 범위다. 같은 금액의 다른 가맹점이나 다른 날의 승인 취소를 이 범위만으로 합치지 않는다. |

## 내 계좌 이체 확인

`core/transfer/OwnTransferMatcher.kt`에서 결정한다. 수집 단계의 중복 제거와 분리한다.

- `PRIORITY_MS`는 양방향 2,000ms 이하이다. 같은 양수 금액으로 출금·입금이 각각 확인돼야 한다. 거래 본문 분 단위 시각이나 DB 저장 시각으로 2초를 추정하지 않는다. 표준 `SmsInput.key`의 기준 시각 차이를 쓴다.
- `WITH_EVIDENCE_MS`는 최대 30,000ms이다. 2초를 넘으면 본인 계좌 표기, 일치하는 마스킹 이름·계좌, 명시된 받는 은행 등 별도 근거도 요구한다. 동일 은행은 비교 가능한 두 계좌 표시가 각각 하나씩 있고 서로 달라야 한다. KB 대표번호는 같은 은행으로 본다.
- `DATE_MARGIN_MS`는 분 단위 기록과 월 경계를 고려한 2분 조회 여유다. 두 거래 중 한 건은 조회 기간에 들어와야 한다. 조회 기간 밖 거래를 해당 월 합계에 더하지 않는다.
- 카드·승인·취소·환불·급여·자동이체, 환불을 연결한 원결제, 수동·앱 알림 키는 후보에서 제외한다. 시간과 금액이 맞아도 사용자 확인 전에는 집계를 바꾸지 않는다.

## SMS 파싱 source 신뢰도

| `SmsPatternEntity.parseSource` | 의미 | confidence |
|---|---|---:|
| `regex` | 하드코딩 정규식 파싱 | 1.0 |
| `llm_regex` | LLM 생성 정규식 파싱 성공 | 1.0 |
| `template_regex` | 같은 그룹 내 다른 SMS regex 재사용 | 0.85 |
| `llm` | LLM 직접 추출 | 0.8 |
| `llm_non_payment` | LLM 비결제 판정 | 0.8 |
| `remote_rule` | RTDB 원격 룰 매칭 후 로컬 승격 | 1.0 |

## 가게명/카테고리 유사도

| 항목 | 값 | 의미 | 주요 소비자 |
|---|---:|---|---|
| `StoreNameSimilarityPolicy.PERSONAL_AUTO_APPLY` | 0.97 | 개인용 3-large 가게명 분류, 유효 후보의 분류 일치 필요 | `PersonalStoreMatcher` |
| `StoreNameSimilarityPolicy.profile.autoApply` | 0.92 | 가게명 -> 카테고리 자동 적용 | `StoreEmbeddingRepository` |
| `StoreNameSimilarityPolicy.profile.confirm` | 0.92 | 가게명 매칭 확정 | `StoreEmbeddingRepository` |
| `StoreNameSimilarityPolicy.profile.propagate` | 0.90 | 유사 가게 카테고리 전파 | `StoreEmbeddingRepository` |
| `StoreNameSimilarityPolicy.profile.group` | 0.88 | 가게명 시맨틱 그룹핑 | `StoreNameGrouper` |
| `CategoryPropagationPolicy.profile.propagate` | 0.90 | 전파 유사도 기준 | `StoreEmbeddingRepository` |
| `CategoryPropagationPolicy.MIN_PROPAGATION_CONFIDENCE` | 0.6 | 낮은 confidence 전파 차단 | `StoreEmbeddingRepository` |

`MIN_PROPAGATION_CONFIDENCE` 0.6은 regex/remote rule/source=user처럼 신뢰도가 높은 결과만 전파하고, 낮은 품질의 LLM/heuristic 결과가 다수 거래로 번지는 것을 막기 위한 하한이다.

## 숫자별 의미

```text
0.97  비결제 패턴 캐시 재사용, 개인용 3-large 가게명 자동 적용
0.95  결제 패턴 캐시 재사용, SMS 벡터 그룹핑
0.94  원격 룰 최소 유사도
0.92  결제 문자 판정, 로컬 가게명 자동 적용/확정
0.90  카테고리 전파, 소그룹 병합 최소 유사도
0.88  가게명 시맨틱 그룹핑, unstable P20 기준
0.85  template_regex confidence
0.80  LLM trigger, LLM 기본 confidence, regex 검증 pass ratio
0.60  카테고리 전파 confidence 차단, near-miss regex 재시도 기준
```
