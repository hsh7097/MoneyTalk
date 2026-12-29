---
type: module
title: SMS Pipeline 서브모듈
description: SMS/MMS/RCS 파싱 파이프라인 작업의 진입점과 필수 문서를 안내한다.
tags: [moneytalk, sms, pipeline, module]
resource: app/src/main/java/com/sanha/moneytalk/core/sms/
timestamp: 2026-07-11T00:00:00+09:00
status: draft
---

# SMS Pipeline 서브모듈

> 상태: draft
> 기준: 2026-07-11 현재 `core/sms`, `core/sync`, `receiver`, RTDB `sms_origin` 감사 결과 확인

SMS Pipeline은 문자 원본을 읽고 지출/수입 거래로 변환하는 공통 파이프라인이다.

2026-09-07에는 운영 표본 241개에서 지출 Fast Path 매칭을 3개에서 219개로 보강했다. 표본 편향과 잔여 17개 검토 사항은 import log에 기록한다. 화면 밖 미확정 후보 재처리와 원자적 저장 계약은 [../sms-parsing/06-ingestion-contract.md](../sms-parsing/06-ingestion-contract.md)를 본다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| [00-structure-map.md](00-structure-map.md) | 파일 구조, 책임, 핵심 파일을 정리한다. | 변경 파일이 어느 파이프라인 단계인지 판단할 때 본다. |
| [01-purpose-architecture.md](01-purpose-architecture.md) | 파이프라인 목적과 단계별 흐름을 설명한다. | 구조 변경 전 책임 경계를 확인할 때 본다. |
| [02-how-to-use.md](02-how-to-use.md) | 작업 유형별 참조 순서를 안내한다. | 실제 수정 전 어떤 파일을 열지 정할 때 본다. |
| [03-extension-points.md](03-extension-points.md) | 확장 지점과 주의할 계약을 정리한다. | 신규 룰, 필터, extractor, reader를 추가할 때 본다. |
| [04-files-checklist.md](04-files-checklist.md) | 수정 전후 파일 체크리스트다. | 리뷰 전 side effect를 점검할 때 본다. |
| [05-file-inventory.md](05-file-inventory.md) | 전체 파일 역할 인덱스다. | 파일 후보가 애매할 때 본다. |
| [06-rule-json-guide.md](06-rule-json-guide.md) | `sms_rules_v1.json`과 RTDB 룰 갱신 기준을 정리한다. | Fast Path sender regex 룰을 추가/검증할 때 본다. |
| [07-rtdb-sms-origin-import-log.md](07-rtdb-sms-origin-import-log.md) | RTDB `sms_origin` export 반영 이력과 보류 판단을 기록한다. | 운영 표본을 asset rule/파싱 개선으로 흡수한 근거를 볼 때 본다. |
| [change-log.md](change-log.md) | 서브모듈 KB 변경 로그다. | 문서 변경 이유를 확인할 때 본다. |

## 기준 패키지

- `app/src/main/java/com/sanha/moneytalk/core/sms/`
- `app/src/main/java/com/sanha/moneytalk/core/sync/`
- `app/src/main/java/com/sanha/moneytalk/receiver/`

## 핵심 흐름

```text
SmsSyncMessageReader / SmsReaderV2
→ SmsSyncCoordinator
→ SmsPreFilter
→ SmsIncomeFilter
→ SmsRegexRuleMatcher
→ SmsPipeline
→ SmsPatternMatcher / SmsGroupClassifier / GeminiSmsExtractor
→ SyncResult
```

Fast Path 룰 운영은 [06-rule-json-guide.md](06-rule-json-guide.md)를 기준으로 한다.

- `PaymentAmountPolicy`는 거래 동사와 원화 표기를 확인하고 잔액·누적·한도·원승인액 등 참고 금액을 제외한다. 발신자 규칙, 학습한 규칙과 원격 규칙은 금액을 캡처한 위치까지 확인한다. 외화 승인에 확정 원화가 별도로 있으면 발신자 규칙에서 상호·시각을 읽고 그 원화 금액을 쓴다. 환율·예상액만 있으면 자동 저장하지 않는다.
- 비결제 패턴은 발신자가 비어 있지 않고 비교용 대표번호가 일치할 때만 자동 제외한다. 템플릿에서 거절 상태를 상호로 치환하지 않고 잔액 등은 거래액보다 먼저 마스킹한다. 유사도 기준은 유지한다.
- `SmsGroupClassifier`는 대표값과 각 보완 응답의 금액이 해당 원문에 있는 거래액과 일치하는지 확인한다. 대표값과 충돌하거나 검증에서 탈락한 정규식은 등록·지연 학습·그룹 전파에 쓰지 않는다. `SmsGroupExtractor`의 앱 구현은 기존 `GeminiSmsExtractor`이며 단위 테스트에서는 모의 응답을 주입한다.

룰이 miss되면 embedding/vector/LLM 폴백이 계속 동작하므로, 파싱 실패와 성능 저하를 구분해서 본다.
RTDB `sms_origin` export를 반영한 실제 작업 이력은 [07-rtdb-sms-origin-import-log.md](07-rtdb-sms-origin-import-log.md)를 먼저 확인한다.
Gemini 요청은 `SmsSensitiveDataSanitizer`로 직접 식별정보를 최소화한다. release·personal의 `SmsRuleCounters`는 RTDB에 금융사·처리 결과별 건수와 일부 금융 문자의 실패 단계·사유·형식을 고정 기호로 구분한 건수만 집계한다. 문자 표본은 보내지 않으며 debug에서는 건수도 보내지 않는다. [진단 정책](06-rule-json-guide.md)에서 허용 항목과 과거 표본의 범위를 확인한다.
취소·환불 통지는 SKIP, 완료 카드대금 출금은 저장 후 통계 제외, 교통/KSNET/매출접수 N건 요약은 입력 SKIP이 현재 계약이다.
2026-07-11 export 재감사 기준 지출 Fast Path 165개, 수입 경로 11개, 고신뢰 SKIP 10개로 전체 `186/192`(96.9%)를 처리한다. 미처리 6개는 통화 모델이 필요한 외화 승인이다.
