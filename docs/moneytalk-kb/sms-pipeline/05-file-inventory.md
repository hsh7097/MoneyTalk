---
type: file-inventory
title: SMS Pipeline File Inventory
description: SMS Pipeline 파일별 역할과 참조 시점을 인덱싱한다.
tags: [moneytalk, sms, file-inventory]
resource: app/src/main/java/com/sanha/moneytalk/core/sms/
timestamp: 2026-12-24T00:30:00+09:00
status: draft
---

# SMS Pipeline File Inventory

| 파일 | 역할 | 언제 보는가 | 분류 |
|---|---|---|---|
| `SmsSyncCoordinator.kt` | 배치 파싱 외부 진입점 | 파싱 순서, Fast Path fallback | 핵심 |
| `SmsPipeline.kt` | Vector/LLM fallback orchestration | 미매칭 처리, batch extraction | 핵심 |
| `SmsPipelineModels.kt` | 파이프라인 모델 | model field 변경 | 핵심 후보 |
| `SmsFilter.kt` | 수신번호 정규화와 은행별 대표번호 별칭 | 국가코드, 삭제 이력 ID 호환 | 핵심 |
| `SmsPreFilter.kt` | 비거래성 SMS 사전 필터 | 누락/과필터 문제 | 핵심 후보 |
| `SmsTransactionNotice.kt` | 지출로 저장하지 않는 개별 안내의 종류·거래처·금액 추출 | 사용 내역과 거절·요청·예고 구분 | 핵심 |
| `ReceiptMerchant.kt` | 거래처 칸의 식별자와 상태 문구 판별 | 고객명·계좌·잔액 오인 방지 | 핵심 |
| `TransactionMessagePolicy.kt` | 거래 상태·방향 판정 | 문자와 앱 알림의 공통 판정 | 핵심 |
| `PaymentAmountPolicy.kt` | 거래액과 정규식 캡처 위치 검증 | 잔액·외화·모의 응답 검증 | 핵심 |
| `SmsIncomeFilter.kt` | PAYMENT/INCOME/SKIP 분류 | 수입/결제 분류 문제 | 핵심 |
| `RefundSmsPolicy.kt`, `IncomeAmountParser.kt` | 환불 상태·거래액·잔액 분리 | 부분취소와 금액 없는 안내 | 핵심 |
| `RefundIncomeSemanticDedupe.kt`, `KbCheckCardPayments.kt` | 서로 다른 발신 경로의 거래 대응 | 문자·알림 및 국민체크 이중 수신 | 핵심 |
| `SmsReviewService.kt` | 기간별 기기 대조와 선택 복구 | 예약 처리·실패·누락 구분, 확인 직전 재검증 | 핵심 |
| `SmsRegexRuleMatcher.kt` | sender regex Fast Path | 룰 매칭 문제 | 핵심 |
| `SmsPatternMatcher.kt` | 벡터 패턴 매칭 | 유사도/regex fallback | 핵심 |
| `SmsMatchPatterns.kt` | 두 매처가 공유하는 금융사 태그, 숫자·기호, 날짜·시각, 독립된 출금 줄 판별 | 카드명·거래처 후보 판별 | 보조 |
| `SmsGroupClassifier.kt` | 미매칭 그룹핑과 LLM regex 생성 | 신규 패턴 처리 | 핵심 |
| `SmsGroupExtractor.kt` | 그룹 분류에서 사용하는 추출·정규식 생성 인터페이스 | Gemini 구현과 테스트 대역 분리 | 핵심 |
| `GeminiSmsExtractor.kt` | LLM 추출과 regex 생성 | Gemini 추출 변경 | 핵심 |
| `SmsSensitiveDataSanitizer.kt` | 문자 분석 전 직접 식별정보 최소화 | Gemini 요청 | 핵심 |
| `SmsRuleCounters.kt` | release·personal의 금융사·처리 단계별 건수 집계 | `sms_origin/aggregate_v3` 고정 경로 | 핵심 |
| `SmsReaderV2.kt` | SMS/MMS/RCS 원본 읽기 | provider read 문제 | 핵심 |
| `SmsSyncMessageReader.kt` | 동기화 기간 원본 읽기 래퍼 | 기간 동기화 문제 | 핵심 후보 |
| `SmsInstantProcessor.kt` | 실시간 1건 처리 | receiver/notification 즉시 저장 | 핵심 후보 |
| `SmsIngestionWriter.kt` | 화면/백그라운드 공통 저장 정책 | 중복·수입/환불 보정, 저장 결과 | 핵심 |
| `SmsFallbackQueue.kt` | 미확정 후보와 재시도 예산 영속화 | 재시작/중복 enqueue/전체 삭제 | 핵심 후보 |
| `SmsFallbackScheduler.kt` | JobScheduler 예약과 세대 관리 | 화면 밖 후속 처리 | 핵심 후보 |
| `SmsFallbackProcessor.kt` | 후보 파싱과 공통 writer 실행 | 네트워크 재시도/분류 소유권 | 핵심 후보 |
| `receiver/SmsFallbackJobService.kt` | Android Job 생명주기 | 시작/중단/재예약 | 핵심 후보 |
| `receiver/ProviderChangeQueue.kt`, `receiver/ProviderBodyReader.kt` | provider 변경 병합 및 지연 본문 재조회 | MMS/RCS 늦은 반영 | 핵심 후보 |
| `SmsTransactionDateResolver.kt` | 거래 날짜/시간 해석 | 날짜 파싱 오류 | 핵심 |
| `SmsRegexRuleSyncService.kt` | Asset seed + RTDB overlay 병합 | 룰 동기화 | 핵심 후보 |
| `VectorSearchEngine.kt` | 벡터 유사도 계산 | similarity 계산 | 보조 |
| `DeletedSmsTracker.kt` | 삭제 SMS 재삽입 방지 | 삭제 후 재등장 문제 | 핵심 후보 |

## 운영 문서

| 파일 | 역할 |
|---|---|
| `06-rule-json-guide.md` | `sms_rules_v1.json`, RTDB overlay, ruleKey, priority, 검증 절차 |
| `scripts/sms_rule_templates.py` | 공통 양식 20개의 정규식과 규칙 키를 로컬 JSON과 대조하거나 다시 생성 |
| `../source-docs/01-consolidation-map.md` | 삭제된 레거시 루트 가이드와 현재 KB 목적지 매핑 |
