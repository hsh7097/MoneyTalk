---
type: policy
title: SMS Permission Policy
description: MoneyTalk의 SMS 권한 요청 사유, 데이터 처리 고지, Play Console 릴리스 게이트를 정리한다.
tags: [moneytalk, onboarding, sms, permission, play-console]
resource: app/src/main/java/com/sanha/moneytalk/feature/intro/ui/PermissionScreen.kt
timestamp: 2026-12-29T00:00:00+09:00
status: draft
---

# 01 SMS Permission Policy

> 2026-12-29 기준. 1.2.1 출시 후보의 문자 진단과 Play 자동 분류 동의를 반영했다.

MoneyTalk는 SMS 기반 자동 가계부 생성을 핵심 기능으로 제공하기 때문에 `READ_SMS`, `RECEIVE_SMS` 권한을 요청한다.
권한 요청 UI, 개인정보 고지, Play Console 선언, Data safety 내용은 실제 데이터 흐름과 항상 맞아야 한다.

## 요청 권한

| 권한 | 용도 |
|---|---|
| `android.permission.READ_SMS` | 카드사/은행/결제 서비스 금융 SMS를 읽어 기존 거래를 가져온다. |
| `android.permission.RECEIVE_SMS` | 새로 수신된 금융 SMS를 감지해 거래로 저장한다. |

Google Play 권한 예외 카테고리는 SMS-based money management, 예시는 budget tracking app이다.
이 앱은 일반 SMS inbox, 번역, 연락처 프로파일링, 소셜 그래프 분석, 마케팅 조사, SMS 알림 강화 앱이 아니다.

## 핵심 기능 설명

MoneyTalk의 핵심 기능은 금융 SMS에서 금액, 거래처/출처, 결제/입금 시각, 카드/계좌 맥락을 추출해 사용자 가계부 거래를 자동 생성하는 것이다.
SMS 접근이 없으면 사용자는 카드 결제, 은행 입금, 이체 내역을 직접 입력해야 하므로 앱의 자동 추적 경험이 사라진다.

## SMS에서 수집하는 데이터

| 데이터 | 사용처 |
|---|---|
| 문자 본문 | 금액, 거래처, 거래 유형, 메모/원문 참조 추출 |
| 발신 번호 | 금융 발신자 판별과 sender regex 룰 적용 |
| 수신 시각 | 거래 시각 보정, 중복 방지 |
| 파싱된 금융 필드 | 지출/수입/이체 저장, 카테고리 분류, 요약/통계 표시 |

거래 데이터는 앱 로컬 DB에 저장된다.
사용자가 선택한 Google Drive 백업에는 거래 원문, 발신번호, 메모가 포함될 수 있다. 기기 장부와 별도로 설정에서 백업별로 삭제한다.
로컬 파싱이 실패한 금융 SMS는 자동 기록을 위해 정해진 패턴을 가린 본문 전체를 Gemini API로 보낼 수 있다. 본문에 거래처명, 금액과 날짜가 남을 수 있다.
전송 전 `SmsSensitiveDataSanitizer`가 사용자명과 계좌/카드 식별정보를 가능한 제거하거나 최소화한다.
### 문자 인식 규칙 진단

release·personal의 `SmsRuleCounters`는 Firebase RTDB에 다음 누계를 각각 1씩 증가시키도록 요청한다. debug에서는 두 경로 모두 전송하지 않는다.

- `/sms_origin/aggregate_v3`는 기존 금융사·처리 결과별 누계다. 규칙 없음, 불일치, 단건·그룹 학습 횟수를 센다.
- `/sms_origin/failure_v1`은 규칙이 없거나 맞지 않은 경우(`no_rule`, `local_miss`) 중 정해진 금융사 대표번호와 거래 문맥을 확인한 금융 문자만 대상으로 한다. 금융사·처리 결과에 실패 단계·사유와 문자 형식 코드를 더해 건수를 센다. 기기에서 `SmsRuleFailure`와 `SmsRuleShape`의 고정 항목만 선택하고 판별할 수 없는 항목은 미분류로 둔다. 예를 들어 `a_t_w`는 승인·결제 → 시각 → 원화 금액 순서다. 진단 예시는 이 형식에 가상 값을 넣어 만든다. 세부 건수는 기존 누계의 일부이므로 두 값을 합산하지 않는다.

진단 경로와 값에 원문·가린 일부, 임의 문자열, 개별 문자 서식·길이·해시, 발신번호, 실제 거래 값, 식별자나 비금융 메시지 내용을 넣지 않는다. 기기 내 거래 저장, 원격 규칙 읽기, AI 요청, 앱 오류 진단은 각 용도에 따라 별도로 안내한다. 구버전 앱과 과거 RTDB 자료의 범위는 [진단 정책](../sms-pipeline/06-rule-json-guide.md)을 본다.

### Play 자동 분류 동의

Play에서 분류 방식을 고른 기록이 없으면 설치·업데이트 후 첫 실행 시 Luna High를 기본 선택지로 추천한다. SMS 권한과 별개로 사용자가 동의한 경우에만 OpenAI 분류를 켠다. 창을 닫아도 동의한 것으로 처리하지 않는다. 이미 저장된 동의, Gemini 선택과 동의 철회를 유지한다. 동의하지 않으면 기존 Gemini 분류를 사용할 수 있다. 설정 → 카테고리 관리 → OpenAI로 자동 분류에서 언제든 동의하거나 철회할 수 있다.

동의하면 `classifyMoneyTalkPlay`를 통해 미분류 거래 정보와 카테고리 목록을 분류 모델에, 기존·신규 거래에서 선별한 가게명을 임베딩 모델에 전달할 수 있다. 문자 분석과 재무 상담은 계속 Gemini를 사용한다. 서버가 일일 한도 관리에 사용하는 기능별 호출 건수와 문자 수신·파싱 진단을 구분한다.

## 앱 내 고지 표면

| 표면 | 확인 항목 |
|---|---|
| Intro permission screen | `permission_sms_description`, `permission_note`가 SMS 접근 목적과 제한 사용을 설명하는가? |
| Privacy policy dialog | `privacy_collect_detail`, `privacy_usage_detail`, `privacy_storage_detail`, `privacy_thirdparty_detail`이 실제 흐름과 맞는가? |
| Privacy policy HTML | `docs/privacy-policy.html`이 SMS, Drive 백업, Gemini, 선택형 OpenAI 분류와 기존 가게명 처리, Firebase/AdMob 사용을 안내하는가? |
| MainActivity 권한 요청 | 시스템 권한 요청 전에 앱 자체 고지가 먼저 보이는가? |

권한을 거부해도 제한적인 수동 입력 기능을 사용할 수 있다는 점을 고지한다.

## 릴리스 게이트

프로덕션 릴리스에 SMS 권한이 포함되어 있으면 아래가 모두 완료되어야 한다.

1. Play Console Permissions Declaration Form에서 SMS-based money management use case를 선택한다.
2. 스토어 listing에 금융 SMS 기반 자동 가계부/예산 추적이 핵심 기능임을 명확히 적는다.
3. 앱 내 권한 고지와 개인정보 처리방침이 실제 데이터 흐름과 일치한다.
4. Data safety에 SMS 접근, 로컬 저장, AI 처리, Google Drive 백업, Firebase/AdMob 사용, 사용자 삭제 제어를 반영한다.
5. 새 SMS 처리 경로가 추가되면 [../sms-parsing/README.md](../sms-parsing/README.md), [../sms-pipeline/README.md](../sms-pipeline/README.md), [../notification-ingestion/README.md](../notification-ingestion/README.md)의 데이터 흐름도 함께 확인한다.
6. 문자 진단의 두 경로에서 정해진 분류별 건수만 전송하는지, debug 전송은 차단되는지, 원문 SMS가 release warning/error 로그에 남지 않는지 확인한다.

## 수정 시 주의

- 권한 설명 문구만 바꾸고 실제 수집/전송 경로를 놓치면 Play Console 선언과 불일치한다.
- Gemini 전송 데이터가 늘어나면 개인정보 고지와 prompt/data minimization 정책을 함께 본다.
- 금융앱 알림 수신 기능은 SMS 권한과 별개로 알림 접근/후보 승인 경로가 있으므로 [../notification-ingestion/README.md](../notification-ingestion/README.md)를 같이 확인한다.
- 자체 거래 알림 표시는 데이터 수신이 아니라 사용자에게 저장 결과를 보여주는 기능이므로 [../notification-display/README.md](../notification-display/README.md)와 구분한다.
