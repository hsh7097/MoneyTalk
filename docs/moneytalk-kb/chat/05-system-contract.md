---
type: reference
title: Chat System Contract
description: AI 채팅의 Local Fast Path, Gemini 3-step, 쿼리/액션/ANALYTICS, 모델/프롬프트 경계를 설명한다.
tags: [moneytalk, chat, gemini, data-query, analytics]
resource: app/src/main/java/com/sanha/moneytalk/feature/chat/
timestamp: 2026-07-09T05:30:00+09:00
status: draft
---

# Chat System Contract

> 기준: 흡수된 채팅 시스템 원문과 project-context 채팅 파트를 KB용으로 재작성

채팅 시스템은 자연어 질문을 앱 내부 `DataQuery`/`Action`/`ANALYTICS` 계약으로 바꾼 뒤, 실제 계산과 DB 수정은 앱이 수행하고 Gemini는 분석 요청 생성과 최종 문장화를 담당한다.

## 분석과 대화 진입

하단 `Screen.Chat` 경로는 유지하고 첫 화면은 기기 저장 내역 기반 `AnalysisDashboard`다. `AnalysisViewModel`은 월 시작일, 오늘까지의 거래와 지난달 같은 일수, 제외 목록, 환불 원결제를 읽는다. 두 달의 동기화가 충분하고 이전 기간 내역이 있을 때만 증감액을 보여준다. 근거 행의 환불은 해당 환불 상세로, 원거래는 편집으로 이동한다. 미분류·동일 시각/카드/금액/가게 중복 후보는 삭제 없이 검토한다.

- `comparisonRanges`는 현지 날짜 기준으로 오늘까지의 일수를 세고 전월 구간을 이번 기간 시작 직전까지로 제한한다. 시작일 29~31일이 말일로 보정되어도 같은 거래가 양쪽에 들어갈 수 없다. 두 구간의 날짜 수가 다르면 ‘같은 기간’ 대신 비교 날짜를 표시한다.
- 비교할 때 상단의 전체 거래 건수 링크를 없애고 `AnalysisSummary`에서 기간별 금액과 차이를 보여준다. `AnalysisChanges`는 두 기간에 등장한 카테고리를 합쳐 차이의 절댓값순으로 정렬한다. 지난달에만 있는 카테고리도 이번 달 0원으로 표시한다. 각 기간의 최신 세 행을 미리 보고 같은 카테고리 내역 전체를 열 수 있다. 펼친 항목은 환불 반영을 전환해 순위가 내려가도 유지한다. 이전 기간은 보라색 원, 현재 기간은 청록색 사각형과 날짜로 구별한다.
- `SettingsDataStore.analysisIncludeRefundsFlow`의 기본값은 true다. 끄면 `SpendingAnalysis.paymentsOnly()`가 양쪽에서 연결 환불을 빼고 결제액을 다시 비교한다. 환불만 있었던 항목은 0원도 표시한다. 비교 가능 여부는 필터 적용 전 기록으로 판단한다. 홈·가계부와 질문 답변의 집계, 원결제 연결에는 영향을 주지 않는다.
- 연결 전 확정 환불은 대기와 확인 제외로 나뉜다. `RefundQueueTabs`에서 마지막 항목도 복원할 수 있다. 로컬 환불 조회 역시 확인 제외를 미처리 건수에 합산하지 않는다. [거래 보존과 확인 상태](../finance-data/README.md)를 따른다.

분석의 확인할 내역에서 [내 계좌 이체](../finance-data/README.md) 후보도 연다. 확인한 쌍은 소비 분석·소비 근거·일반 수입·지출 질의에서 제외한다. 연결된 거래를 대화에서 삭제하거나 금액 변경 대상으로 자동 처리하지 않는다.

`지난 대화`는 메시지나 요약이 있는 방을 표시한다. 빈 방은 삭제하지 않는다. 빈 목록 안내와 삭제 확인은 대화 단위로 표시한다. 새 질문 화면은 첫 전송 전까지 세션을 만들지 않는다. 방을 나갈 때 제목 생성용 외부 요청을 하지 않고 기존 제목과 기록을 유지한다. 재시도도 직전 두 행을 삭제하지 않는다.

## 전송과 방 전환

광고 보상 수신 시 질문과 방 진입 시점이 여전히 같은지 확인한다. 비용을 차감하던 중 방을 나갔거나 새 방으로 전환한 경우 요청을 이어서 전송하지 않고 기존 차감분을 반환한다. 이미 차감한 크레딧은 광고 노출 설정이 도중에 바뀌어도 반환 대상이다. 잔액이나 변경 결과를 확인하지 못하면 가계부와 잔액 확인을 안내한다.

## 실행 흐름

`ChatViewModel.sendMessage`는 먼저 기기 조회 가능 여부를 확인한다. 로컬 조회와 조건 재확인은 크레딧, 광고, 원격 모델을 거치지 않는다. AI가 필요한 경우 전송할 질문, 전송 정보와 적용되는 비용을 보여주고 사용자가 확인한 후에만 실행한다.

```text
LocalChatQueryRouter.tryRoute
  -> 기기 조회 또는 범위 재확인 -> saveLocalExchange
  -> AI 요청 확인 -> 기존 요금제 및 잔액 검사
     -> sendMessageAndBuildContext -> analyzeQueryNeeds -> DataQueryParser
     -> 조회 -> ChatQueryExecutor / ChatAnalyticsCalculator -> 최종 답변
     -> 변경 -> ChatActionExecutor.preview -> 사용자가 반영할 항목 선택
        -> applyConfirmed -> 최신 행과 계획 재검증 -> 선택된 행만 트랜잭션으로 반영
```

변경 제안만 처리한 요청은 선차감 크레딧을 반환한다. 삭제 포함 모든 변경의 초기 선택은 0건이다. 대상 추가·삭제·수정, 같은 행의 중복 지정, 환불이 연결된 원결제의 삭제·금액 변경은 자동 반영하지 않는다. 키워드 조건을 쓰기 SQL로 재실행하지 않는다. 분석 화면은 자동 분류용 Gemini와 독립적이다.

## Local Fast Path

`LocalChatQueryRouter`가 안전하게 해석할 수 있는 단순 조회는 Gemini analyzer, final answer, Rolling Summary 요약 모델을 호출하지 않는다. 라우터가 만든 `DataQuery`는 기존 `ChatQueryExecutor.execute()`를 재사용하고, 응답은 템플릿으로 저장한다.

| 로컬 처리 | 비고 |
|---|---|
| 이번 달 순지출 | 사용자 설정 월 시작일을 반영하고 연결한 환불을 환불일에 차감한다. 결제와 연결 환불 건수를 구분한다. |
| 지난달·지정 월 환불, 금융사별 환불 | `refundSummary`가 확정·연결·대기 금액과 건수를 구분한다. 거절·예정은 제외한다. |
| 지정 월·금융사 지출과 목록 | 명시한 월은 달력 월, 연도 생략 시 가장 최근 해당 월을 사용한다. 금액과 목록에 기간·조건·건수를 표시한다. |
| 이번 달 상위 가게, 요일별 지출 | `ANALYTICS`로 기기에서 계산한다. |
| 특정 카테고리 지출/내역 | 명시적 식비 조회는 하위 카테고리 포함 |
| 카테고리별 지출 | leaf 카테고리 분해 유지 |
| 최근 지출 N건 | 결과 리스트를 Gemini에 다시 보내지 않음 |
| 예산 현황 | 기존 예산 query 재사용 |
| 미분류 항목 | 카테고리 정리 CTA는 템플릿 처리 |
| 올해 월별 지출, 이번 달 일별 지출 | 안전한 기간만 로컬 처리 |
| 카드 목록, 중복 지출 조회, 이번 달 수입 합계 | 조회만 처리 |

조건이 여러 개이거나 지원하지 않는 지정 조건이면 `CLARIFY_SCOPE`로 재확인한다. 아래 해석·상담 질문은 전송 확인을 거쳐 Gemini로 넘긴다.

| 제외 범위 | 이유 |
|---|---|
| 분석, 비교, 추세, 패턴, 원인 | 화면과 지원된 정형 조회 이외의 해석·상담 요청 |
| 절약, 추천, 조언, 평가 | 단순 조회가 아니라 판단 요청 |
| 설정, 변경, 수정, 삭제, 추가 | DB 수정 action 안전 경로 필요 |
| 지난달, 오늘, 어제, 지난 3개월 등 미지원 기간 표현 | 잘못된 기본 기간 계산 방지 |
| 쇼핑처럼 모호한 카테고리 | clarification 여지 유지 |

## Query 타입

| 타입 | 설명 |
|---|---|
| `total_expense` | 기간 내 총 지출 |
| `total_income` | 기간 내 총 수입 |
| `expense_by_category` | 카테고리별 지출 합계 |
| `expense_list` | 지출 내역 리스트 |
| `expense_by_store` | 특정 가게 지출 |
| `expense_by_card` | 특정 카드 지출 |
| `daily_totals` | 일별 지출 합계 |
| `monthly_totals` | 월별 지출 합계 |
| `monthly_income` | 설정된 월 수입 |
| `uncategorized_list` | 미분류 항목 |
| `category_ratio` | 수입 대비 비율 분석 |
| `search_expense` | 가게/카테고리/카드 검색 |
| `card_list` | 사용 카드 목록 |
| `income_list` | 수입 내역 |
| `duplicate_list` | 중복 지출 항목 |
| `sms_exclusion_list` | SMS 제외 키워드 목록 |
| `analytics` | 필터/그룹핑/집계 복합 분석 |
| `budget_status` | 예산 현황 |

## Action 타입

| 타입 | 설명 |
|---|---|
| `update_category` | 특정 지출 카테고리 변경 |
| `update_category_by_store` | 가게명 기준 일괄 변경 |
| `update_category_by_keyword` | 키워드 기준 일괄 변경 |
| `delete_expense` | 특정 지출 삭제 |
| `delete_by_keyword` | 키워드 기준 일괄 삭제 |
| `delete_duplicates` | 중복 항목 전체 삭제 |
| `add_expense` | 수동 지출 추가 |
| `update_memo` | 메모 수정 |
| `update_store_name` | 가게명 수정 |
| `update_amount` | 금액 수정 |
| `add_sms_exclusion` | SMS 제외 키워드 추가 |
| `remove_sms_exclusion` | SMS 제외 키워드 삭제 |
| `set_budget` | 카테고리별 월 예산 설정/변경 |

## ANALYTICS 계약

| 구성 | 지원 값 |
|---|---|
| 필터 연산자 | `==`, `!=`, `>`, `>=`, `<`, `<=`, `contains`, `not_contains`, `in`, `not_in` |
| 필터 필드 | `category`, `storeName`, `cardName`, `amount`, `memo`, `dayOfWeek` |
| 그룹핑 | `category`, `storeName`, `cardName`, `date`, `month`, `dayOfWeek` |
| 집계 metric | `sum`, `avg`, `count`, `max`, `min` |
| 정렬 | `asc`, `desc` |

수치 안전 원칙:

- 합계/평균/건수/최대/최소는 `ChatAnalyticsCalculator.calculate()` 또는 Room query가 계산한다.
- Gemini final answer는 `[조회된 데이터]`, `[ANALYTICS 계산 결과]`만 인용한다.
- 서로 다른 query 결과를 Gemini가 임의 합산/비교해 새 수치를 만들지 않는다.
- 데이터가 없거나 표본이 1~2건이면 패턴/습관/추세 판단을 보류한다.

연결 환불은 기간 합계에서 차감한다. 건수와 결제별 평균·최소·최대는 양수인 거래를 대상으로 한다. 환불만 있는 기간은 합계가 음수이며 결제 건수는 0이다. 앱 함수도 같은 기준을 따른다. 카테고리별 지출 비율은 양수인 카테고리 순지출의 합을 분모로 쓴다.

## 모델과 프롬프트

| 역할 | 기본 모델 | temperature | 프롬프트 |
|---|---|---:|---|
| Query analyzer | `GeminiModelConfig.queryAnalyzer` (기본 `gemini-3.1-flash-lite`) | 0.3 | `prompt_query_analyzer_system`, `prompt_query_analyzer_user` |
| Financial advisor final answer | `GeminiModelConfig.financialAdvisor` (기본 `gemini-3.1-flash-lite`) | 0.7 | `prompt_financial_advisor_system`, `prompt_final_answer_*` |
| Rolling Summary / title | `GeminiModelConfig.summary` (기본 `gemini-3.5-flash`) | 0.3 | `prompt_summary_system`, `prompt_rolling_summary_*`, `prompt_chat_title_user` |

프롬프트 본문은 `app/src/main/res/values/string_prompt.xml`에서 관리한다. 보조 라벨/상태 문자열은 `app/src/main/res/values/strings.xml`의 `ai_*` 또는 chat 관련 string을 확인한다.
모델 객체는 `FirebaseAiModelFactory`에서 생성하며 일반 배포용 release 요청은 Play Integrity App Check 검증을 통과해야 한다.

### 인증 실패 처리

- query analyzer가 App Check 인증 오류로 실패하면 같은 질문의 기본 조회 보완과 final answer 호출을 중단한다. 일반 파싱·모델 오류의 기존 fallback은 유지한다.
- 분류 기준은 카테고리 AI가 사용하는 `FirebaseAiRateLimitPolicy`를 재사용하며, 감싸진 예외의 cause도 확인한다. `Too many attempts`만으로는 인증 실패로 단정하지 않고 App Check 문맥이 함께 있어야 한다.
- analyzer와 final answer 예외는 원인 cause를 보존하고 coroutine 취소는 다시 전파한다. 인증 실패 시 이미 차감한 크레딧은 기존 `CreditRefundGuard` 경로로 한 번만 반환한다.
- 사용자에게는 `chat_app_verification_failed`의 한국어 인증 안내를 표시한다. 영어 내부 오류를 그대로 보여주거나 설치 방식이 원인이라고 단정하지 않는다.
- 이 변경은 App Check 설정·토큰 갱신·카테고리의 기존 15분 차단 정책을 바꾸지 않는다. SDK의 `Too many attempts` 상태나 실제 Play Integrity 거절 원인은 별도 운영 진단 대상이다.

`FirebaseAiRateLimitPolicyTest`는 감싸진 인증 실패, 일반 quota/JSON 파싱 실패 유지, App Check 문맥이 있는/없는 시도 제한 오류를 구분한다. 실제 채팅의 final 호출 생략과 안내·환불 표시는 통합 검증 대상이다.

### AI 연결 운영 진단 (2026-09-09 당시 상태)

- 에뮬레이터의 `8890134` 빌드에서 `식비가 수입 대비 적절해?`를 실행하면 Debug App Check의 `403 App attestation failed` 뒤 `Firebase App Check token is invalid`로 실패했다. 같은 빌드의 `이번 달 총 지출 얼마야?`는 Local Fast Path로 정상 응답했다. 로컬 조회 성공을 Gemini 연결 성공으로 판단하지 않는다. 이후 알림/수집/편집 보완에서 AI 연결 코드는 변경하지 않았다.
- Firebase CLI의 기존 로그인으로 SDK 설정, App Check와 RTDB 설정을 읽기 전용 확인했다. Firebase SDK 설정의 API 키는 로컬 `google-services.json`과 일치했고, RTDB의 서비스/무료 사용 플래그와 모델 설정도 활성 상태였다. `local.properties`의 별도 Gemini/Claude 키는 현재 Firebase AI Logic 채팅 경로가 사용하지 않는다. 이번 장애의 첫 실패 지점은 앱 인증이며 API 키 교체 근거는 확인되지 않았다.
- App Check에는 기존 개인 실기기용 debug 등록만 있고 현재 에뮬레이터 등록은 없었다. AI 서비스의 App Check enforcement는 켜져 있었다. 에뮬레이터는 해당 기기의 debug secret을 별도로 등록한 뒤 실제 Gemini 응답까지 재검증해야 한다. 토큰과 인증값은 문서·커밋·진단 출력에 남기지 않는다.
- 마지막 개인용 실기기 설치본은 Release의 Play Integrity 제공자를 유지한다. 보존된 9월 8일 실기기 로그에도 같은 인증 거절이 있어 이번 알림 액션 변경 전부터 발생했다. 현재 로컬 Release 서명과 Firebase 등록 SHA-256이 다르며 `allowUnrecognizedVersion`도 허용하지 않은 상태다. 따라서 개인용 APK 설치 방식과 인증 설정을 함께 맞춰야 한다. 실기기는 이번 점검에 연결되지 않아 수정 후 실기기 인증 성공은 검증하지 못했다.
- 운영 enforcement 해제, Play Integrity 정책 완화, API 키 갱신은 수행하지 않았다. 에뮬레이터 단독 debug 등록은 별도 승인 대기 상태이며, 인증 통과 뒤 모델·할당량·최종 답변까지 확인해야 복구 완료로 판단할 수 있다.

개선 방향: 배포 점검에 실제 설치 경로의 AI 질문 1건을 포함한다. RTDB 활성 플래그나 로컬 조회 성공만으로 연결 상태를 판정하지 않는다. 개인용 배포도 등록된 서명과 설치 경로에 맞는 App Check 검증을 유지한다.

공식 근거: [Android debug provider](https://firebase.google.com/docs/app-check/android/debug-provider), [Play Integrity 설정](https://firebase.google.com/docs/reference/appcheck/rest/v1/projects.apps.playIntegrityConfig). 당시 비밀값을 제거한 점검 결과와 화면은 로컬 `artifacts/ai-notification-audit-20260909/`에 보관한다.

### 개인 설치본 AI 인증 복구 (2026-09-10)

- 사용자가 Firebase 설정 수정을 요청한 뒤 기존 CLI 로그인으로 작업했다. API 키 교체 없이 아래 등록과 개인용 APK의 인증 제공자 조정으로 연결이 복구됐다.
- Firebase Android 앱에 실제 개인 Release 서명에서 검증한 SHA-256을 추가했다. 기존 서명 등록은 보존했다. 이 등록만 적용한 기존 개인 Release에서는 실기기 인증 실패가 다시 확인되어 서명 등록과 설치 경로의 인증을 별도로 맞췄다.
- 에뮬레이터의 기존 Debug App Check secret을 등록하고 토큰 교환 성공을 확인했다. 앱을 다시 실행해 `식비가 수입 대비 적절해?`의 실제 Gemini 답변까지 확인했다. Local Fast Path 성공으로 대체하지 않았다.
- 실기기는 `f9f708f` 기준 개인용 Release APK에만 광고 제외와 Debug App Check 제공자를 적용했다. 기존 Firebase BoM이 관리하는 `firebase-appcheck-debug`를 일회성 빌드에만 포함했다. `DEBUG=false`, 동일 패키지·버전·서명, 기존 Activity 공개 범위를 확인했으며 debug 소스셋 전체를 포함하지 않았다.
- 실기기에서 생성된 Debug secret을 별도로 등록하고 토큰 교환 성공을 확인했다. secret은 메모리에서만 처리하고 문서·소스·점검 출력·로컬 로그 파일에 저장하지 않았다. 이 secret은 등록된 테스트 설치본의 자격 증명이며 하드웨어에 강하게 결속된 기기 인증이라고 해석하지 않는다.
- 실기기에 데이터 삭제 없이 업데이트 설치한 뒤 홈의 월 지출·수입 합계가 설치 전과 같음을 확인했다. 새 앱 실행에서 `Reply only CONNECTION_OK. Do not query transactions.`를 전송하고 AI의 별도 답변 말풍선 `CONNECTION_OK`를 화면/XML로 확인했다. 같은 프로세스의 알려진 App Check 오류와 크래시 로그는 없었다. 이는 채팅 연결 확인이며 DB 전체 무결성 검사나 모든 AI 기능의 회귀 테스트를 뜻하지 않는다.
- Firebase AI Logic의 App Check enforcement는 `ENFORCED`를 유지했다. 일반 배포본의 Play Integrity 정책과 기존 debug 등록은 보존했다. `allowUnrecognizedVersion` 허용이나 API 키 갱신은 수행하지 않았다.
- Debug/Release 빌드가 성공했고, 개인 APK 보관 후 임시 변경한 두 소스와 표준 APK·메타데이터를 원본으로 복원했다. 빌드·서명·난독화 설정 파일의 영구 변경은 없다. 개인용 APK와 비밀값을 제외한 검증 결과는 로컬 `artifacts/ai-auth-fix-20260910/`에 보관한다.

후속 개인용 빌드에서는 광고 제외와 이번 인증 제공자 조합을 함께 유지한다. 일반 `assembleRelease` 결과는 원래 Play Integrity 제공자를 사용하므로 이번 개인용 설치본과 인증 경로가 다르다. 일반 배포본의 AI 동작은 실제 Play 설치 경로에서 별도로 검증한다.

## Rolling Summary

- 최근 3턴, 6개 메시지를 window로 유지한다.
- window 밖 메시지는 summary model로 200자 이내 한국어 요약으로 압축한다.
- 요약은 `ChatSessionEntity.currentSummary`에 세션별로 저장한다.
- Local Fast Path 응답은 `saveLocalExchange()` 경로로 저장해 summary 갱신 모델 호출을 생략한다.
