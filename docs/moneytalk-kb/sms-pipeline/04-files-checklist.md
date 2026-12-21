---
type: checklist
title: SMS Pipeline Files Checklist
description: SMS Pipeline 수정 전후에 확인할 파일과 검증 질문을 정리한다.
tags: [moneytalk, sms, checklist]
resource: app/src/main/java/com/sanha/moneytalk/core/sms/
timestamp: 2026-07-11T00:00:00+09:00
status: draft
---

# 04 Files Checklist

## 수정 전 질문

- 이 변경이 원본 읽기, 필터, Fast Path, Vector/LLM, 실시간 수신 중 어디에 속하는가?
- 지출과 수입 경로가 분리되어 있는가?
- 동기화 범위 또는 coverage 기록에 영향이 있는가?
- DB 저장, 중복 제거, UI refresh까지 이어지는 변경인가?
- sender regex Fast Path 룰 변경이면 [06-rule-json-guide.md](06-rule-json-guide.md)를 먼저 확인했는가?
- Gemini 요청의 식별정보 최소화와 권한 고지를 확인했는가? release·personal에서 RTDB `/sms_origin/aggregate_v3`의 고정 금융사·이벤트별 건수만 원자적으로 증가하고 debug에서는 전송하지 않는가?
- 진단 경로와 값에 원문, 가린 문자 일부, 발신번호, 추출 필드, 식별자나 거래 상세가 포함되지 않는가?

## 빠른 파일 찾기

| 작업 | 확인 파일 |
|---|---|
| 배치 파싱 순서 | `SmsSyncCoordinator.kt`, `SmsPipeline.kt` |
| Fast Path | `SmsRegexRuleMatcher.kt`, `SmsRegexRuleSyncService.kt`, `SmsRegexRuleRepository.kt` |
| Fast Path 룰 운영 | [06-rule-json-guide.md](06-rule-json-guide.md), `app/src/main/assets/sms_rules_v1.json` |
| 수입 | `SmsIncomeFilter.kt`, `SmsIncomeParser.kt` |
| 원본 읽기 | `SmsReaderV2.kt`, `SmsSyncMessageReader.kt` |
| 실시간 | `SmsInstantProcessor.kt`, `receiver/*` |
| 외부 AI와 문자 진단 전송 확인 | `SmsRuleCounters.kt`, `SmsSensitiveDataSanitizer.kt`, `GeminiSmsExtractor.kt`, [진단 정책](06-rule-json-guide.md), [권한 고지](../onboarding/01-sms-permission-policy.md) |
| 저장 결과 | `MainViewModel.kt`, `finance-data` KB |
