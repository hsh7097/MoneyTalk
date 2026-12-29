---
type: guide
title: SMS Rule JSON Guide
description: sms_rules_v1.json과 RTDB SMS 룰 overlay 갱신 기준, ruleKey, priority, 검증 절차를 정리한다.
tags: [moneytalk, sms, regex, fast-path, rtdb]
resource: app/src/main/assets/sms_rules_v1.json
timestamp: 2026-12-24T00:30:00+09:00
status: draft
---

# 06 Rule JSON Guide

> 기준: 2026-07-11 현재 `core/sms/**`, `sms_rules_v1.json`, RTDB `sms_origin` export와 런타임 테스트 확인

이 문서는 SMS sender regex Fast Path 룰을 추가하거나 운영 표본으로 갱신할 때 보는 가이드다.
문자 파싱 전체 흐름은 [README.md](README.md)와 [../sms-parsing/README.md](../sms-parsing/README.md)를 먼저 본다.

## 핵심 원칙

- 파싱 1차 경로는 `sender + type + priority` 기반 regex 매칭이다.
- JSON/RTDB 룰이 충분하면 Step 1.5에서 대부분 처리되어 동기화가 빨라진다.
- JSON/RTDB 룰이 없거나 miss가 많으면 기존 embedding/vector/LLM 파이프라인으로 폴백된다.
- 룰 키는 결정적 `ruleKey`를 사용해 동일 룰 중복 누적을 막는다.
- 신한 `15998000`과 우리 `15885000`의 출금 양식은 발신자와 은행명, 날짜·시각, 마스킹 계좌, 상호, 출금액, 잔액 줄을 함께 확인한다. 은행명 끝의 ‘은행’, 날짜 구분자, 초 단위, 출금액 줄바꿈, ‘잔액’과 ‘잔고’의 차이를 허용한다. 출금액의 ‘원’이 생략되어도 잔액을 사용하지 않는다.
- 발신자 규칙은 먼저 원문 줄바꿈만 정리해 시도한다. 실패하면 숫자와 독립된 ‘원’ 사이의 가로 공백을 뺀 본문에 같은 규칙을 적용한다. 금액 캡처 위치는 매칭한 본문에서 검증하고 저장 원문과 ID는 유지한다.
- KB국민체크 해외승인의 USD·JPY·EUR 표기는 상호와 시각을 찾는 데 쓴다. 별도의 확정 원화가 필요하다. 외화 값, 원화 예상액, 누적 금액으로 거래액을 만들지 않는다.
- Fast Path 룰은 결제 계열만 다룬다.
- 수입 SMS는 asset regex 룰이 아니라 `SmsIncomeFilter -> SmsIncomeParser` 경로로 처리한다.
- 취소·환불 처리 통지는 건너뛴다. `cancel` asset 룰은 과거 호환 데이터일 뿐 Fast Path 실행 대상이 아니다.
- 정규식이 표본과 일치하는 것과 실제 런타임에서 해당 룰에 도달하는 것은 별도로 검증한다.

### 거래처와 금액 검증

- 상호 위치가 고정된 양식은 `storeGroup=merchant`로 지정한다. `ReceiptMerchant`가 빈 칸, 식별자, 잔액·누적·상태 문구를 거르면 다른 줄을 거래처로 쓰지 않는다. 기존 `store` 그룹도 상호가 비었거나 번호뿐일 때 고객명이나 카드 헤더로 대체하지 않는다. `debit/recipient`의 계좌 이체 표시는 유지한다.
- `amount`는 승인액 또는 출금액 위치에서만 캡처한다. 잔액·누적액·가능액·남은금액은 대상에서 뺀다. 전액 지원과 부분 지원, 대금의 일부 출금처럼 두 금액이 우연히 같은 표본도 첫 거래액과 보조 금액을 서로 다르게 바꿔 검증한다.
- 은행명이 없는 `출금 → 시각 → 금액 → 계좌 → 내용 → 메모 → 잔액` 양식은 발신자와 양식을 함께 확인한다. 기업은행 통신료 적요는 통신사 앞의 휴대폰 번호를 상호에 포함하지 않는다. 연도 있는 날짜와 한글 월·일·시·분 표기는 `SmsTransactionDateResolver`에서 정규화한다.
- 미청구·미출금, 지원금, 단건 매출접수, 승인 오류, 포인트 사용 요청과 출금 예고는 지출 규칙으로 승격하지 않는다. 필드 추출 여부는 [수집 계약](../sms-parsing/06-ingestion-contract.md)의 `SyncResult.notices`에서 구분한다.

## 런타임 적용 순서

```text
sms_rules_v1.json asset load
-> Room seed (최초 매칭 전 완료), RTDB sms_rules overlay는 백그라운드에서 갱신
-> 결제 후보 SMS에 Step 1.5 SenderRegex 적용
   -> sms_regex_rules(asset/rtdb/local_learned)
   -> sms_patterns sender 보조 regex(amountRegex/storeRegex)
-> Fast Path miss만 SmsPipeline embedding/vector/LLM 폴백
```

RTDB overlay에서 동일 key가 있으면 RTDB 룰이 asset 룰을 덮어쓴다.
`income`, `cancel` 타입 룰은 새로 추가하지 않는다. 기존 asset/DB에 남은 `cancel` 룰은 `SmsRegexRuleMatcher` 허용 타입 필터에서 제외되며, 취소 처리 통지는 그보다 앞선 `SmsIncomeFilter`와 `AppNotificationTypeClassifier`에서 `SKIP`으로 분기된다.

주의: MoneyTalk에는 RTDB regex 경로가 두 갈래 있다.
기본 규칙은 `SmsRegexRuleDao.insertMissing`으로 없는 키만 추가한다. 앱 재시작으로 원격 비활성 처리와 기기 매칭 횟수를 덮어쓰지 않는다. 규칙 본문을 바꿀 때는 새 fingerprint를 사용한다. `mergeRemote`는 이전 버전의 덮어쓰기를 막고 같은 정규식의 매칭·실패 횟수와 마지막 성공 시각을 유지한다. 원격 갱신 실패는 다음 시도까지 로컬 경로를 그대로 둔다.

Step 1.5 Fast Path overlay는 `/sms_rules/{sender}/{type}/{ruleKey}` 구조를 쓰고, 벡터 매칭 보조 원격 룰은 `RemoteSmsRuleRepository`의 `/sms_regex_rules/v1/{sender}/{ruleId}` 구조를 쓴다.
`sms_rules_v1.json` 갱신 작업에서는 이 둘을 섞지 않는다.

`/sms_regex_rules/v1`의 `embedding`은 768차원이라는 사실만으로 현재 `SmsEmbeddingService`의 local feature-hash vector와 호환되지 않는다. Gemini embedding 시절 생성한 원격 vector는 유사도 점수가 의미 없으므로 enabled 운영 룰로 신뢰하지 않는다. 현재 release의 파싱 SSOT는 asset/RTDB `/sms_rules` sender regex와 이후 안전한 LLM fallback이다. 원격 벡터 룰을 다시 사용하려면 현재 local 알고리즘으로 전부 재생성하고, 향후 schema에 `embeddingContract` 같은 명시적 버전을 추가한 뒤 버전 불일치 룰을 loader에서 거부해야 한다.

## JSON 구조

경로는 `sms_rules/{sender}/{type}/{ruleKey}`를 사용한다.

```json
{
  "sms_rules": {
    "16449999": {
      "expense": {
        "edf33275a7a1edd209939b31": {
          "type": "expense",
          "priority": 915,
          "bodyRegex": "(?s)...",
          "amountGroup": "amount",
          "storeGroup": "store",
          "cardGroup": "card",
          "dateGroup": "date",
          "status": "ACTIVE",
          "source": "asset",
          "version": 1
        }
      }
    }
  }
}
```

JSON 주석은 사용할 수 없다.
룰 비활성화가 필요하면 삭제보다 `status: "INACTIVE"`를 먼저 고려한다.

## Fast Path 허용 타입

| type | 의미 |
|---|---|
| `expense` | 출금/결제/승인 |
| `overseas` | 해외승인/해외결제 |
| `payment` | 운영/RTDB 호환용 결제 계열 타입 |
| `debit` | 결제 계열 타입. `storeGroup=recipient`인 이체 출금은 아래 규칙을 적용한다. |

토스뱅크 `16617654`의 송금 완료 문구와 우리·신한의 출금액 및 입금계좌가 함께 있는 양식은 `debit` 규칙으로 처리한다. 토스뱅크는 수취인과 금액의 순서에 맞는 완료 동사가 필요하다. 우리·신한은 출금액이 입금계좌 앞뒤에 올 수 있다. 수취인 이름은 상호로 쓰고 마스킹 계좌번호만 있으면 ‘계좌출금’으로 표시한다. 초기 카테고리는 ‘이체’이며 저장 단계의 사용자 매핑이 우선한다.

sender 내에서는 `priority DESC`로 룰을 순차 시도하고, 첫 성공 룰의 type이 최종 type이 된다.
런타임은 sender/type별 ACTIVE 룰을 우선순위 순으로 최대 5개만 유지하므로, 감사 스크립트도 같은 상한을 적용한다.
`cancel`은 허용 타입이 아니다. 기존 JSON의 ACTIVE cancel 노드는 로더 단계에서 걸러지는 dormant 데이터이며, 정리 작업 전까지 구조 검증 대상으로만 남을 수 있다.

## ruleKey 생성

같은 룰은 어느 기기나 작업자에게서도 같은 key가 되어야 한다.

```text
keyInput = sender|type|bodyRegex|amountGroup|storeGroup|cardGroup|dateGroup|version
ruleKey = sha256(keyInput) 앞 24자리 hex
```

PowerShell에서는 별도 스크립트나 해시 유틸을 써도 되지만, 결과가 위 입력식과 일치해야 한다.

## priority 기준

| 범위 | 용도 |
|---|---|
| 900~950 | 빈도 높고 안정적인 대표 형식 |
| 750~890 | 파생/예외 형식 |
| 600~740 | 희귀 형식 |

운영 중 match/fail 통계에 따라 local learned 룰의 우선순위가 보정될 수 있다.
asset 초기값은 위 범위에서 시작한다.

## RTDB 진단 정책

카카오뱅크와 국민은행·국민카드 대표번호는 `SmsFilter.bankSender`를 통해 국가코드 표기를 해석한다. 국민은행의 15889999·15999999에는 별도 활성 규칙과 로컬 패턴이 없고 `[KB]` 계좌 헤더까지 확인된 경우에만 16449999의 규칙을 대조한다. 거래 원문과 발신번호, 기존 ID는 그대로 유지한다.

`SmsRuleCounters`는 release·personal에서 RTDB `/sms_origin/aggregate_v3/{bank}/{event}`의 기존 16개 누계를 유지한다. 각 쓰기는 `ServerValue.increment(1L)` 한 번이다. debug이거나 데이터베이스가 없으면 전송하지 않는다. 누락 확인 등 읽기 전용 미리 보기도 집계하지 않는다.

| 구분 | 허용값 |
|---|---|
| `bank` | `kakao`, `kb_bank`, `kb_card`, `other` |
| `event` | `no_rule`, `local_miss`, `learned_single`, `learned_group` |

### 1.2.1 실패 유형별 집계

Fast Path가 결제 후보에 적용할 규칙을 찾지 못하거나 매칭에 실패하면 마지막 실패 원인을 사용한다. `SmsRuleShape`에 명시된 금융사 대표번호에서 온 문자 중 사전 필터를 통과하고 승인·결제·출금·인출과 금액 단서가 있는 경우만 `/sms_origin/failure_v1/{bank}/{event}/{stage}/{reason}/{shape}`에 1을 더한다. 앱 알림, 임의 발신자, 비거래 안내에는 형식 집계가 없다. 원격 규칙을 추가해도 진단 대상 번호는 늘지 않는다.

기존 누계와 세부 누계는 독립적으로 갱신한다. 세부 누계가 거절돼도 기존 숫자 노드를 덮어쓰지 않는다. 세부 누계는 기존 누계의 일부이므로 둘을 합산하지 않는다. 한 문자를 다시 처리할 때도 건수가 늘 수 있다. 이 수치만으로 최종 미저장 건수, 사용자 수, 파싱 성공률을 알 수 없다.

| 이벤트 | 단계 | 허용 사유 |
|---|---|---|
| `no_rule` | `fast_path_rule_lookup` | `no_active_rule` |
| `local_miss` | `fast_path_regex_compile` | `invalid_regex` |
| `local_miss` | `fast_path_regex` | `no_regex_match`, `amount_extract_failed`, `amount_not_confirmed`, `store_extract_failed` |
| `local_miss` | `fast_path_local_template` | `local_template_mismatch` |
| `local_miss` | `fast_path_local_regex_compile` | `local_regex_compile_failed` |
| `local_miss` | `fast_path_local_regex` | `local_no_regex_match`, `local_amount_extract_failed`, `local_amount_not_confirmed`, `local_store_extract_failed` |
| `local_miss` | `unknown` | `unknown` (목록에 없는 단계·사유 조합) |

### 형식 기호로 합성 예시 만들기

아래 문구는 모두 가상 예시다. 단계와 사유는 어느 검사에서 실패했는지, 형식은 일부 표지의 상대 순서만 나타낸다. `a`는 승인·결제, `d`는 출금·인출, `t`는 시각, `w`는 원 단위 금액, `n`은 원 표시 없는 숫자, `b`는 잔액·잔고 표지다. 앱은 아래 형식 중 하나만 고른다.

| 형식 | 합성 예시 |
|---|---|
| `a_t_w` | 가상카드 승인 09:30 1,200원 가상가게 |
| `a_w_t` | 가상카드 승인 1,200원 09:30 가상가게 |
| `a_w` | 가상카드 승인 1,200원 가상가게 일시불 |
| `w_a` | 가상카드 1,200원 승인 가상가게 일시불 |
| `d_w_b` | 가상은행 출금 1,200원 가상가게 잔액 8,800원 |
| `d_n_b` | 가상은행 가상가게 / 출금 / 1,200 / 잔액 8,800원 (슬래시는 줄바꿈) |
| `d_w` | 가상은행 09:30 출금 1,200원 가상가게 |
| `w_d` | 가상은행 09:30 1,200원 출금 가상가게 |
| `unknown` | 미분류. 형식을 추정하지 않는다. |

예를 들어 `fast_path_regex/store_extract_failed/a_w_t`가 많으면 표의 가상 문구에서 상호 위치나 구분자를 바꿔 로컬 테스트를 만든다. 집계만으로 해당 상호나 정확한 문구, 실패 원문을 복원하거나 새 규칙을 확정할 수 없다. `SmsRuleCountersTest`는 고정 경로 468개와 합성 예시를, `SmsRegexRuleMatcherAssetIntegrationTest`는 실제 매처의 기존 누계와 세부 누계 분리를 검사한다.

문자 진단의 경로나 값에 원문, 마스킹한 일부, 임의 문자열, 발신번호, 추출 필드, 실제 거래 정보, 문자별 템플릿, 길이, 본문 해시나 식별자를 넣지 않는다. 원격 파싱 룰 읽기, 기기 내 거래 저장, [AI 요청과 사용량 집계](../onboarding/01-sms-permission-policy.md)는 별도 경로다.

새 건수 집계는 과거 RTDB 문자 표본을 수정하거나 삭제하지 않는다. 구버전 앱의 동작과 과거 자료의 보관·정리는 별도 운영 검토 대상이다. 과거 export를 분석할 때 `scripts/sms_origin_rule_audit.py`의 기본 출력만 사용하고 원문과 사용자 식별정보를 저장소에 복사하지 않는다.

### `sms_origin` 후보 승격 금지 조건

과거 `sms_origin` 실패 표본의 `bodyRegex`와 `ruleKey`는 구버전 수집기가 만든 후보로만 취급한다.
아래 조건 중 하나라도 해당하면 asset rule 또는 RTDB `/sms_rules`로 승격하지 않는다.

| 조건 | 이유 |
|---|---|
| 카드대금 예정/청구서/명세서/결제일 안내 | 실제 출금이 완료되지 않은 안내이므로 거래가 아님 |
| 교통카드 N건 합산, 출금예정 | 개별 거래가 아니라 합산 또는 예정 알림 |
| KSNET 마이장부, 매출접수/매출집계 | 사용자 지출이 아니라 가맹점/정산 요약 성격 |
| `storeGroup` 결과가 `출`, `결제대금`, `이용대금`, `교통카드`, `매출접수` 같은 흐름 토큰 | 상호가 아니므로 이후 카테고리/통계가 오염됨 |
| 마스킹 사용자명, 계좌번호, 카드번호, 특정 상호가 literal로 고정된 regex | 다른 사용자/다른 거래에서 miss 또는 개인정보성 패턴 고착 위험 |
| `USD`, `GBP` 등 외화 금액만 있는 해외승인 | 현재 원화 `Int` 모델에는 통화 코드/환율 필드가 없어 외화 금액을 원화로 오인할 수 있음 |
| 승인 금액이 `0원`인 알림 | 런타임 계약이 `amount > 0`이므로 고신뢰 비거래로 SKIP |
| 쇼핑 금액과 입금계좌만 있는 안내 | 승인/출금/사용 완료 근거가 없어 고신뢰 비거래로 SKIP |

### 카드대금 완료 출금 예외

카드대금/결제대금/이용대금/이용금액 문구를 전부 버리면 실제 계좌 출금 기록이 사라진다. 아래 조건을 모두 만족하는 완료 출금은 `expense` 룰로 허용한다.

1. 카드대금 계열 문구와 `출금` 또는 `인출` 완료 표현이 함께 있다.
2. 실제 출금액이 `원` 단위로 명시되어 있다.
3. `예정`, `명세서`, `청구서`, `납부안내`, `결제일` 문구가 없다.
4. 승인/일시불/할부/가맹점 사용 알림이 아니다.
5. 여러 금액이 있으면 총 청구액이 아니라 실제 완료 출금액을 `amount`로 캡처한다.
6. `storeGroup`과 `cardGroup`에는 `결제대금` 같은 흐름 토큰 대신 카드사 식별자를 사용한다.

이 거래는 저장하되 `StatsExclusionClassifier`가 `isExcludedFromStats=true`로 처리한다. 카드 승인 시점에 이미 소비로 잡힌 금액을 월 지출에 중복 합산하지 않기 위한 계약이다.

서비스 수수료처럼 실제 지출명이 흐름 키워드를 포함하는 예외는 별도 판단한다.
예: `입출금알림수수료`는 수수료 지출명으로 허용할 수 있지만, 일반 store 캡처가 `출금` 또는 `교통카드`만 잡히는 것은 허용하지 않는다.

## 중복 양식 작성과 검증

`scripts/sms_rule_templates.py`에서 우리·신한은행의 이체 두 순서와 계좌 출금 양식 3쌍, `merchant` 양식 14개의 공통 표현을 관리한다. 금융사별 조건과 캡처 위치를 유지하고 앱에는 완성된 정규식이 담긴 `sms_rules_v1.json`을 넣는다. 이 스크립트는 원문 문자, RTDB, 앱 빌드에 접근하지 않는다.

1. 해당 양식은 스크립트의 공통 표현 또는 금융사별 조합을 수정한다. 프로젝트 루트에서 `python scripts/sms_rule_templates.py`를 실행하면 바뀔 규칙을 보여 준다. 차이가 있으면 종료 코드 1을 반환한다.
2. 변경이 의도한 범위인지 확인한 뒤 `python scripts/sms_rule_templates.py --write`로 로컬 JSON의 `bodyRegex`와 `ruleKey`를 갱신한다. 발신자·타입·우선순위·이름 있는 캡처 순서로 대상이 하나만 정해져야 한다. 캡처 구조나 우선순위 자체를 바꿀 때는 대상 규칙을 별도로 검토한다.
3. 다시 검사해 차이가 0인지 확인하고 JSON diff와 아래 런타임 테스트를 함께 본다. 나머지 규칙은 기존 방식대로 개별 관리한다.

앱에서는 `SmsMatchPatterns`가 금융사 태그, 숫자·구분 기호, 날짜·시각, 독립된 ‘출금’ 줄을 판별한다. 한 글자 상호 처리, 제외 단어와 거래처 보정 순서는 `SmsRegexRuleMatcher`와 `SmsPatternMatcher` 각각의 기준을 유지한다. 두 경로를 수정할 때는 `SmsMatchPatternsTest`와 발신자별 통합 테스트를 함께 실행한다.

## 업데이트 절차

1. 입력 표본을 준비한다.
   - 초기 구축: `moneytalk_backup_*.csv`의 `유형`, `전화번호`, `문자원본`, 선택 `카드/출처`
   - 새 규칙은 비식별 테스트 사례로 검증한다. 기존 재현 사례를 대조할 때는 허용된 과거 `sms_origin` JSON export를 사용할 수 있다.
2. `SmsPreFilter -> SmsIncomeFilter` 기준으로 입력 정책을 먼저 분류한다. 취소/환불, 예정/요약 알림은 룰 후보에서 제외한다.
3. sender/type별로 그룹화한다.
4. 같은 구조인데 가게명/금액/날짜만 다른 표본은 하나의 룰로 통합한다.
5. `failureTemplate` placeholder를 generic regex로 변환한다. `{USER_NAME}`, `{ACCOUNT_OR_CARD}`는 샘플 literal이 아니라 비식별화 토큰이므로 실제 이름/숫자/마스킹 구조로 일반화한다.
   - `{AMOUNT}` -> `(?<amount>[\\d,]+)`
   - `{DATE}` -> `(?<date>\\d{2}/\\d{2})`
   - `{TIME}` -> `\\d{2}:\\d{2}`
   - `{N}` -> `\\d+`
   - `{CARD_NO}` -> `\\d+\\*+\\d+`
   - `{USER_NAME}` -> `\\S+`
   - `{ACCOUNT_OR_CARD}` -> 숫자/하이픈/공백/마스킹 기호를 허용하는 계좌·카드 패턴
   - 하드코딩 가게명 -> `(?<store>[^\\n]+)` 또는 `(?<store>.+?)`
6. `amountGroup`, `storeGroup`을 반드시 지정한다.
7. 가능하면 Java regex named group을 쓴다.
8. `(?s)` prefix로 DOTALL mode를 명시한다.
9. 결정적 `ruleKey`와 `priority`를 정한다.
10. `app/src/main/assets/sms_rules_v1.json`에 반영한다.
11. raw regex, runtime matcher, 입력 필터를 함께 검증한 뒤 match 증가와 fallback 감소를 확인한다.

## 검증

```powershell
python scripts/sms_origin_rule_audit.py --origin <sms_origin-export.json> --asset app/src/main/assets/sms_rules_v1.json
python scripts/sms_origin_rule_audit.py --origin <sms_origin-export.json> --asset app/src/main/assets/sms_rules_v1.json --all-outcomes --min-pipeline-success-rate 92
.\gradlew.bat :app:testDebugUnitTest --tests com.sanha.moneytalk.core.sms.SmsRegexRuleAssetTest --tests com.sanha.moneytalk.core.sms.SmsRegexRuleMatcherAssetIntegrationTest --tests com.sanha.moneytalk.core.sms.SmsMatchPatternsTest --tests com.sanha.moneytalk.core.sms.SmsNonTransactionNoticeFilterTest
.\gradlew.bat :app:assembleDebug
```

위 Python 명령은 과거 표본이 있는 경우에만 사용한다. 감사 결과는 표본 row와 `count` 누적 관측치를 구분해서 읽는다.

과거 `sms_origin` 표본은 실패 사례에 치우칠 수 있으므로 이 표본의 매칭률을 전체 사용자의 정확도로 표현하지 않는다. 감사 스크립트는 Vector/Gemini를 실행하지 않는다. `pipeline_*`라는 출력 이름도 로컬 지출 룰·수입·SKIP 재생 결과이며 앱 전체 파이프라인의 최종 성공률을 뜻하지 않는다. 2026-09-07 추가 표본 결과와 보류 항목은 [07-rtdb-sms-origin-import-log.md](07-rtdb-sms-origin-import-log.md)를 본다.

런타임 priority는 DAO의 실제 성공/실패 이벤트에서 조정한다. 조회할 때마다 누적 match/fail 점수를 다시 더하지 않는다. 일반적인 regex 불일치는 실패 카운터를 올리는 이벤트가 아니며, 기존 비활성화 임계값과 sender/type별 ACTIVE 상한은 유지한다.

| 항목 | 의미 |
|---|---|
| `current_asset_matched` | regex 일치 후 금액 `> 0`과 유효 store 검증까지 통과한 표본 row 수 |
| `current_asset_matched_observations` | 위 row의 `count` 합 |
| `non_transaction` | 광고/요약/예정 등 비거래로 차단할 row 수 |
| `routed_income` | 취소/입금으로 판별되어 `SmsIncomeFilter -> SmsIncomeParser`에서 처리되는 row 수 |
| `unsupported_type` | `cancel`, `income` 등 Fast Path 미지원 row 수 |
| `unsupported_currency` | 현재 원화 `Int` 모델로 안전하게 저장할 수 없는 외화 row 수 |
| `insufficient_evidence` | 금액은 있으나 승인/출금 완료 근거가 없는 row 수 |
| `invalid_amount` | regex 구조는 맞지만 `amount <= 0`이라 거부한 row 수 |
| `policy_false_positive` | 제외 대상인데 asset 룰이 매칭한 오류 row 수. 반드시 0이어야 함 |
| `actionable_unmatched` | 위 분류 후 실제 수동 룰 검토가 필요한 row 수 |
| `valid_candidate_success_rate` | `matched / (matched + actionable_unmatched)` row 성공률 |
| `pipeline_handled` | 지출 Fast Path 성공 + 수입 처리 + 고신뢰 SKIP row 수 |
| `pipeline_success_rate` | 전체 audit scope 중 `pipeline_handled` 비율 |
| `pipeline_unhandled` | 어느 안전한 앱 경로에서도 처리하지 못한 row 수 |

`--all-outcomes`를 주면 RTDB의 과거 `outcome`과 무관하게 전체 snapshot을 현재 룰로 다시 평가한다.
지출 Fast Path 성공률과 전체 파이프라인 처리율을 구분한다. 취소는 수입, 0원/요약/미완료 안내는 SKIP으로 처리해야 하며, 이들을 지출 룰에 포함해 Fast Path 수치를 높이면 안 된다. 외화 단독 금액은 통화 모델이 생기기 전까지 `pipeline_unhandled`로 남긴다.
2026-07-11 기준 snapshot의 전체 파이프라인 처리율은 `186/192`(96.9%)이며, 92% 이상을 회귀 기준으로 사용한다.

로그에서는 아래 값을 본다.

```text
Asset 룰 로드 완료: N건
RTDB 룰 로드 완료: M건
Step1.5 SenderRegex: 매칭 X건, 폴백 Y건
```

좋은 상태는 `X`가 크고 `Y`가 작은 상태다.
`X=0`에 가깝고 `Y`가 결제 후보 수와 유사하면 Fast Path가 작동하지 않는 상태다.

## 품질 체크리스트

- sender는 normalize된 숫자 기준인가?
- `amountGroup`, `storeGroup`이 실제 캡처되는가?
- type이 `expense`, `overseas`, `payment`, `debit` 중 하나인가?
- `ruleKey`가 결정적 입력식의 SHA-256 앞 24자리와 일치하는가?
- 오탐 가능성이 큰 과도한 `.*`를 피했는가?
- 동일 sender/type에서 중복 룰이 늘어나지 않는가?
- 신규 룰 후 기존 주요 sender 매칭률이 유지 또는 개선되는가?
- `dateGroup`이 없는 룰은 날짜 없는 SMS 구조에만 사용했는가?
- 같은 sender의 다른 type 룰과 오분류 가능성이 없는가?
- 완료된 카드대금 출금은 실제 출금액을 잡고 통계 제외되는가?
- 외화 금액을 원화 `Int`로 오인하거나 0원 거래를 생성하지 않는가?
- `policy_false_positive=0`이며, `actionable_unmatched`의 잔여 항목에 보류 근거가 기록됐는가?
- 취소/환불은 Fast Path가 아니라 수입 경로로 가는가?
- 교통/KSNET/매출접수 N건 요약이 입력 단계와 LLM 이전 방어 단계에서 모두 차단되는가?
