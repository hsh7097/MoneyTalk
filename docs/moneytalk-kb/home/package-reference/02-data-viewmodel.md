---
type: package-reference
title: Home data/ViewModel
description: HomeViewModel의 state, page cache, repository 조회, 로컬 브리핑과 고정 지출 예상, 분류 흐름을 설명한다.
tags: [moneytalk, home, viewmodel, data]
resource: app/src/main/java/com/sanha/moneytalk/feature/home/ui/HomeViewModel.kt
timestamp: 2026-09-08T00:00:00+09:00
status: draft
---

# Home data/ViewModel

## 상태

`HomeUiState`는 현재 year/month, page cache, 선택 카테고리, 로딩/error, 분류 dialog 상태를 가진다.
월별 데이터는 `HomePageData`로 묶으며 현재/인접 월을 cache한다. `spendingBriefing`과 `recurringForecast`는 순수 계산 결과이며 기존 `aiInsight` 필드는 제거했다.

## 데이터 흐름

```text
HomeViewModel.loadPageData(year, month)
-> SettingsDataStore monthStartDay/excluded cards
-> ExpenseRepository / IncomeRepository / BudgetDao
-> category sums, today expenses/incomes, monthly totals
-> SpendingBriefingCalculator / RecurringExpenseForecastCalculator
-> HomePageData cache update
-> HomePageContent render
```

## 주요 action

| 메서드 | 역할 | 주의 |
|---|---|---|
| `loadCurrentAndAdjacentPages()` | 현재/인접 월 page cache 로딩 | 월 이동 UX와 cache eviction 영향 |
| `observeDataRefreshEvents()` | 거래/카테고리/카드 변경 event 수집 | Home/History/CategoryDetail 갱신 경계 확인 |
| `refreshForDateChange()` | 다음 날짜에 화면이 resume되면 현재/인접 월 재계산 | 오늘 포함 잔여 일수와 예상일 갱신 |
| `selectCategory()` | 홈 카테고리 선택 state 변경 | category detail 이동과 혼동하지 않기 |
| `classifyUnclassifiedExpenses()` | 미분류 일괄 분류 | `category-classification` KB 필수 |
| `updateExpenseCategory()` | 가게명 기준 카테고리 변경 | Store rule/embedding 학습 영향 |

## 로컬 소비 브리핑

- 현재 회계월의 Flow 조회 시작을 현재 달력 월의 3개월 전 1일까지 넓힌다. `visibleHistory`에는 카드 숨김과 SMS 제외를 적용하고, 기존 월 합계/목록에는 회계월 날짜 필터를 다시 적용한다. 과거 회계월은 해당 월만 읽는다.
- `SpendingBriefingCalculator` 입력은 `BriefingExpense(amount: Long, category, dateTime, isFixed)`다. 호출자가 `isIncludedInExpenseStats()`까지 적용한다. 계산기는 카드/문자 정책을 다시 구현하거나 수입을 지출에서 빼지 않는다.
- 월 지출은 회계월 안에 저장된 미래일 수동 거래까지 기존 홈 합계와 같이 포함한다. 주간 비교는 오늘을 포함한 최근 7개 날짜와 직전 7개 날짜를 사용하되 현재 시각 이후 거래는 제외한다. 과거 월은 마지막 날을 기준으로 비교한다.
- 남은 예산은 전체 월 예산에서 월 지출을 뺀 값이다. 현재 회계월의 남은 날짜는 오늘을 포함한다. 하루 참고액은 남은 예산을 날짜 수로 나눈 원 단위 내림이며, 미설정·초과·과거/미래 월에서는 제공하지 않는다. 초과액은 별도 표시한다.
- 날짜는 `LocalDate`/`ZoneId`의 날짜 시작 경계로 계산하고 금액 합계는 `Long`이다. 현재 호출부의 회계월은 `DateUtils.getCustomMonthPeriod()`와 동일하다.
- 가장 증가한 카테고리는 최근 금액 순위가 아니라 두 주의 차액으로 고른다. 양수 증가만 표시하며 동률은 이름순이다. 버튼은 `WeeklyEvidenceActivity`로 동일한 두 7일 구간과 category, 계산 시각·시간대를 전달한다. 금액 카드는 category=null로 해당 기간 전체 소비를 열고, 증가 카테고리 버튼은 저장된 category가 정확히 같은 거래를 연다. 일반 월별 카테고리 행의 상세 이동은 유지한다.
- 이 계산 경로는 Gemini/광고/크레딧을 호출하지 않는다. `GeminiRepository.generateHomeInsight()`와 `AiInsightCard` 선언은 남아 있지만 현재 홈의 자동 실행/표시 경로에는 연결하지 않는다.

## 고정 지출 예상

- `RecurringExpenseForecastCalculator`는 가시성 필터만 적용한 과거 지출을 받는다. 통계 제외/비고정 행도 먼저 거래처+카드로 묶어 중복 월 청구나 최근 설정 변경을 숨기지 않는다.
- 계산기는 최근 6개월 안에서 최대 3개 관측 월을 확인한다. Home은 지난 회계월 시작일이 속한 달의 3개월 전부터 읽는다. 지난 회계월 첫 결제도 같은 규칙으로 확인하기 위해서다.
- 고정지출 화면에서만 동일한 거래 ID를 한 번 세고 거래처의 대소문자, 끝의 구분자, 분리된 이니시스 접미사와 넷플릭스의 영문 주소 표기를 정리한다. 다른 카드, 부분 문자열만 같은 상호, 같은 금액의 서로 다른 거래는 합치지 않는다.
- 이미 고정 표시된 지출의 예상은 최신 두 달이 연속이면 계산한다. 세 번째 기록의 공백이나 조건 불일치는 앞선 두 달을 무효화하지 않는다. 통계에 포함되는 양수의 일반 지출, 같은 결제수단과 카테고리, 날짜 차이 최대 3일 또는 모두 말일이 기준이다. 매월 고정 1건과 금액이 다른 일반 결제는 분리한다. 같은 금액의 중복이나 여러 고정 건은 모호하므로 보험료 외에는 임의로 선택하지 않는다.
- 다음 청구월에 금액이 다른 일반 지출이 먼저 찍혀도 예상일보다 3일 넘게 이른 경우에는 정액 예상을 유지한다. 같은 금액, 결제일 근처의 거래, 제외·이체 내역이나 변동 요금은 이미 납부했을 가능성이 있어 다시 예상하지 않는다.
- `RecurringBillCycle.kt`는 예상 계산 안에서만 청구월 표기를 대조한다. 통신비는 `FixedChargePattern`의 회선별 후보를 사용한다. 월 표시가 없는 완전한 휴대폰 번호의 끝자리는 보존한다. 일반 거래처의 앞·뒤 두 자리 숫자는 유효한 고정 지출이 세 달 연속 같은 위치에서 전월·당월·익월 중 일관된 월과 일치할 때만 연결한다. 관리비가 주말 말일 직후 첫 월요일에 납부된 경우에는 인접한 말일 결제와 전월 납부 여부를 대조해 청구 주기만 보정한다. 납부일·거래명·거래 ID를 바꾸지 않는다.
- 일반 결제는 같은 금액이 반복돼야 한다. 관리비와 통신비는 금액이 달라져도 마지막 납부액을 추정액으로 사용한다. 홈 예상 합계에 한 번 포함하고 정액과 변동 요금을 구분해 표시한다. 고정이 꺼진 자동 매칭은 이번 납부에만 반영한다. 고정지출 신규 추천은 별도의 3개월 기준을 유지한다.
- 최신 기록의 다음 달 일자만 계산하며 짧은 달은 말일로 보정한다. 예정을 다음 달로 계속 이월하지 않는다. 미리보기는 오늘부터 30일, 전체 보기는 `HomeViewModel`이 넘긴 월 시작일~종료일 양 끝을 포함한다.
- `RecurringExpensePeriod`의 납부 완료는 기록된 고정 지출과 출금 이체의 환불 전 원금이다. 통계 제외·내 계좌 이체·입금·미저장·미래 거래는 제외한다. 고정 표시가 없는 일반 결제도 같은 거래처·카드의 해당 달 유일한 거래이고 앞선 고정 내역에서 예측한 날짜·금액·분류가 모두 맞으면 이 화면에서만 납부로 인정한다. 실제 결제 ID와 이전 표기를 제공하고 자동 매칭 결과를 새 예측의 근거로 쓰지 않는다.
- 오늘부터 회계월 말까지의 예상만 남은 건수와 금액에 넣는다. 기한이 지난 미확인 건은 전체 보기에서 별도로 표시하고 전체·남은 금액 및 납부율 계산에서 제외한다. 이번 기간에 이미 납부한 거래의 다음 주기 예상은 이번 합계에 넣지 않는다.
- `RecurringPaidComparison`은 이전 회계월 시작일과 현재 시작일을 기준으로 오늘까지 두 기간에 공통인 일수만 비교한다. 두 기간 모두 납부 완료 원금만 사용하며 짧은 달을 넘어서는 이번 달 실제 납부액은 상단 합계에만 포함한다. 두 기간 수집 완료 전에는 증감 금액을 표시하지 않는다.
- 예상 결과는 DB에 저장하지 않고 월 예산에서 차감하지 않는다. `sourceExpenseId`는 최신 실제 거래 ID이며 누르면 그 거래 편집 화면을 연다.

## 갱신과 검증

- 거래 수정/삭제의 `TRANSACTION_ADDED`, 예산 저장의 `CATEGORY_UPDATED`, 카드 변경 이벤트로 현재/인접 페이지를 다시 읽는다. 날짜 변경은 Home `ON_RESUME`에서 확인하고 전체 월 캐시를 무효화한 뒤 현재/인접 월을 다시 읽는다. 인접 범위 밖에 남아 있던 월도 이전 날짜의 참고액/예상을 재사용하지 않는다.
- `SpendingBriefingCalculatorTest`: 회계월, 오늘 포함 일수, 윤일, 미설정/0/초과 예산, 월경계 주간 비교, 미래 거래 포함 범위, DST, 카테고리 증가·동률, Long 합계, 빈 기록.
- `RecurringExpenseForecastCalculatorTest`: 월말/윤년, 중복 월·누락 월·다른 카드, 변동 금액/일자, 고정 해제/제외/이체, 오래된 기록, 미래·미저장 거래, 실제 결제 도착과 Long 합계, 월 시작일 경계·기한 경과·납부만 있는 경우.
- `RecurringPeriodInteractionTest`는 기간과 요약의 배치, 정액과 변동 추정액, 세 필터, 근거 거래 ID, 다음 기간 분리, 큰 글자와 빈 목록을 확인한다.
- `RecurringBillCycleTest`는 청구월·회선·관리비 이월과 이전 기록 공백을 검사한다. `RecurringPeriodGestureTest`는 목록 중간의 연속 드래그, 손잡이 닫기와 보험 묶음 상태 유지를 검사한다.
- 부분 coverage/권한 없음, 큰 글자, 카테고리·실제 거래 도착은 UI 검증 대상이다. 최종 실행 결과는 제품 검토 문서에 별도 기록한다.

## 고정지출 추천과 보험료 묶음

- 홈의 현재 기간에서만 `RecurringSuggestions.find`가 이번 달 또는 직전 달로 끝나는 연속 3개월의 결제를 검사한다. 매달 한 건, 같은 카드·거래 유형·문구와 같은 납부일이 기준이다. 토·일 납부일이 같은 달의 월요일로 밀리거나 짧은 달에 말일로 조정된 경우도 허용한다. 최신 거래가 이미 고정이거나 현황의 자동 매칭으로 납부가 확인된 경우에는 다시 추천하지 않는다.
- `FixedChargePattern`은 KT·SK 회선 번호는 유지하고 당월·전월 표기가 일관될 때만 월을 제거한다. 화면의 회선은 뒷자리만 표시한다. 관리비와 통신료는 금액이 바뀔 수 있다. 일반 쇼핑·주유·배달은 제외하고 구독 단서는 별도로 판단한다. 연관 환불이 있는 후보, 제외 거래, 내 계좌 이체, 입금은 추천하지 않는다.
- 삼성화·삼성화재 등 지원 보험사의 숫자 접미사를 정리하고 같은 카드에서도 금액별로 납부를 비교한다. 같은 달에 같은 보험료가 여러 건이면 문구 추천을 보류한다. 현황에서는 동일 금액의 반복을 횟수별로 보존하고, 날짜가 구분될 때는 같은 날짜를 먼저 대응한다. `groupPayments`는 카드·보험사별로 화면에서만 묶고 지난 기간과의 동일 금액 건수는 금액별 양쪽 건수의 최솟값을 합산한다. 원거래 ID는 유지한다.
- `RecurringSuggestionRepository.save`는 Room 트랜잭션에서 현재 표시 범위, 환불, 월별 근거를 다시 확인하고 선택한 거래 ID의 고정 플래그만 바꾼다. 가게와 카테고리, 메모는 건드리지 않는다. `FixedReviewController`는 별도 체크가 있을 때만 이후 수집에 사용할 문구를 설정에 저장한다. 등록된 문구는 관리 화면에서 해제할 수 있다.
- `RecurringSuggestionStorageTest`와 `FixedSuggestionInteractionTest`가 선택 범위, 근거 변경, 동의와 동시 호출, 자동 적용 해제 및 묶음 펼치기를 확인한다. AI 응답은 테스트 대역을 사용한다.

## 함께 볼 데이터 문서

- [finance-data/README.md](../../finance-data/README.md): DAO/Repository/Entity
- [category-classification/README.md](../../category-classification/README.md): 자동/수동 카테고리 분류
- [data-refresh/README.md](../../data-refresh/README.md): `DataRefreshEvent` 갱신 흐름

## 화면 책임 점검 (2026-09-08)

- `HomeUiState.kt`에 화면/월 페이지 계약을 두고 ViewModel은 Repository 조회, 월 캐시, 취소 Job, 분류 진행 상태를 조율한다.
- 분류 알고리즘은 기존 `CategoryClassifierService`, 누적 계산은 `CumulativeChartDataBuilder`, 차트 변환은 `HomeSpendingTrendInfo`에 유지한다. MVI 전체 전환 없이 기존 MVVM 수명주기를 유지한다.
- 카테고리 순위/미분류 병합/예산 비율/90% 경고/초과 판정은 `HomeCategoryExpenseMapper`로 분리했다. 표시 모델은 DB 조회나 상태 변경을 하지 않는다.
- `HomeCategoryExpenseMapperTest`는 순위와 미분류 합산, 90%/100%/초과 예산, 미설정/0 예산, 빈 목록을 검증한다.

- 주간 비교와 증가 카테고리 계산에서만 `isFixed` 거래를 제외한다. 월 지출·예산·누적 차트는 전체 지출을 유지한다. 근거 화면도 카드/SMS/통계/고정 제외를 동일하게 적용하고 계산 시각 이후 거래는 제외한다. `WeeklyEvidenceViewModel`은 Room Flow와 DataRefreshEvent로 편집·삭제를 반영하며 합계와 날짜 그룹은 Default에서 계산한다.
