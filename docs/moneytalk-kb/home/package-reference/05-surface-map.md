---
type: package-reference
title: Home surface map
description: Home 탭의 화면 블록, 데이터 출처, 사용자 진입점, 보조 화면 연결을 섹션 단위로 정리한다.
tags: [moneytalk, home, surface-map, compose]
resource: app/src/main/java/com/sanha/moneytalk/feature/home/ui/HomeScreen.kt
timestamp: 2026-09-09T00:00:00+09:00
status: draft
---

# Home surface map

하단 첫 탭의 월 선택과 합계, 누적 그래프, 카테고리, 고정지출, 오늘 내역 순서는 화면 크기에 관계없이 같다. `HomeScreen`이 권한과 수집 상태를 연결한다.

## 화면 블록

| 블록 | 표시 조건 | 데이터/상태 | 사용자 액션 | 함께 볼 파일 |
|---|---|---|---|---|
| SMS 가져오기 CTA | 현재 월이고 SMS 권한이 없거나 현재 월이 아직 동기화되지 않은 빈 상태 | `hasSmsPermission`, `isMonthSynced`, `pageData.monthlyExpense/monthlyIncome` | 현재 월 증분 동기화 요청 | `HomeScreen.kt`, `MainViewModel.kt`, `HomeImportDataCta` |
| 과거 월 전체 동기화 CTA | 현재 월이 아니고 해당 월 sync coverage가 없을 때 | `isPartiallyCovered`, `isAdEnabled`, `isSyncing` | 광고/크레딧 정책을 거쳐 월별 full sync 요청 | `HomeFullSyncCta`, `MainViewModel.showFullSyncAdDialog()` |
| 월간 현황 | 항상 | 설정한 회계월 지출·수입 | 이전/다음 월 이동 | `MonthlyOverviewSection`, `FittedText`, `DateUtils.getCustomMonthPeriod()` |
| 누적 그래프 | 기록이 있을 때 | 이전 회계월 대비 지출 차이와 실제 누적선 | 전월/평균/예산 선택, 날짜 탭·길게 눌러 이동 | `HomeTrendSection`, `HomeSpendingTrendInfo`, `CumulativeChartDataBuilder` |
| 선택 날짜 누적 금액 | 활성 홈 페이지에서 유효한 차트 날짜를 선택했을 때, 차트 아래 | 실제 회계 시작일로 계산한 날짜/경과일, 표시 곡선의 원본 `Long` 누적 금액과 당월 표시 범위 안내 | 닫기로 선택 해제 | `CumulativeInspectionReadout`, `CumulativeChartInspection` |
| 전면 소비 알림 체험 | 현재 회계월의 활성 페이지, 기존 결제 안내 완료, 전면 알림 미활성, 카드 미닫음 | 홈 복귀 시 실제 권한과 설정 재확인, 빈 홈에도 표시 | 예시 체험, 카드 닫기 | `PaymentAlertGuide`, `view_spending_trial_card` |
| 카테고리 | 월 기록이 있을 때 | 통계 대상 상위 3개와 금액 | 전체 펼침·접기, 상세 | `CategoryExpenseSection` |
| 고정지출 | 진행 월에 예상 또는 납부 내역이 있을 때 | 회계월 전체·납부 완료·남은 예상액, 예정일이 가까운 3건 | 납부·예상 내역과 근거, 이전 기간 비교, 거래 열기 | `RecurringExpenseForecastCard`, `RecurringPeriodSheet`, `RecurringPeriodDetails` |
| 오늘 내역 | 현재 회계월에 기록이 있을 때 | 오늘 지출과 결제·수입 전체, 최근순 | 탭으로 상세, 길게 눌러 빠른 작업 | `HomeTransactionCard`, `TransactionQuickActionDialog` |
| Scroll to top FAB | 리스트가 스크롤된 뒤 표시 | `LazyListState` | 최상단으로 스크롤 | `HomePageContent` |

## 데이터 생성 기준

`HomeViewModel.loadPageData()`는 월별 page cache를 기준으로 데이터를 쌓는다.

```text
monthStartDay
-> DateUtils.getCustomMonthPeriod()
-> ExpenseRepository / IncomeRepository
-> SmsExclusionRepository keyword filter
-> OwnedCardRepository excluded card filter
-> isIncludedInExpenseStats() 통계 포함 필터
-> spendingAmount (결제 원금에서 정산한 타인 몫만 제외)
-> HomePageData
```

필터가 적용되는 지점은 세 단계로 나뉜다.

| 필터 | 적용 위치 | 의미 |
|---|---|---|
| SMS 제외 키워드 | `originalSms` 포함 여부로 지출/수입 목록에서 제외 | 사용자가 SMS 설정에서 제외한 문구가 포함된 거래를 화면/집계에서 숨김 |
| 제외 카드 | `CardVisibilityFilter.filterVisibleExpenses()` | 보유 카드 관리에서 숨긴 카드를 홈 노출/집계에서 제외 |
| 통계 제외 | `ExpenseEntity.isIncludedInExpenseStats()` | 목록에는 남기되 월 지출, 오늘 지출, 차트, 카테고리 합계에서 제외 |

고정 지출 예상에는 가시성 필터 뒤의 기록을 전달한다. 같은 거래처·카드의 비고정·통계 제외·이체 기록도 검사해 모호한 반복을 차단한다.

Hero는 `monthlyExpense`와 `monthlyIncome`의 월 전체 기록을 표시한다. 누적 차트의 금액과 전월 차이는 유지한 `HomeSpendingComparison`이 계산한다. 당월은 시작 0원 다음부터 오늘의 경과일 지점까지, 과거 월은 각 월 전체 누적을 사용한다. 전월 일수가 더 짧으면 전월 마지막 값으로 제한한다. 미래 날짜 기록은 당월 차트 금액과 주 곡선에서 제외하지만 Hero·예산·카테고리는 월 전체 기록 기준이므로 값이 다를 수 있다.

현재 월과 전월을 경과일로 정렬하고 짧은 쪽의 마지막 점을 연장하지 않는다. 전월의 비교일 이후 구간은 흐린 실적 선이다. 진행 월의 오늘 이후 값은 그리지 않고 축 상한에도 사용하지 않는다. 차트에 표시된 날짜와 같은 좌표로 선택을 판정한다.

차트의 현재 기간은 `isMonthSynced && !isPartiallyCovered && hasSmsPermission`, 전월은 선택 페이지의 이전 `year/month`에 대한 완료·부분 아님으로 비교 가능 여부를 판단한다. 현재 미완료 → 전월 미완료 → 누적 배열 부재 순으로 안내하며 해당 상태에서 많음/적음 평가는 하지 않는다. 수집 완료 전월의 실제 0원은 금액 차이로 비교하고 0으로 나누는 퍼센트는 만들지 않는다. 전월 미완료면 전월 선을 숨긴다. 수집 완료는 앱 coverage 정책상 상태이며 실제 계좌 기록의 완전성을 뜻하지 않는다.

`FittedText`는 월 제목과 흰색 지출액(기본 36sp), 수입을 글꼴 배율에 맞춰 측정하고 넘칠 때만 줄인다.

`HomeTrendSection`은 두 회계월을 같은 일차에 맞춘다. `MonthlyPlot`에 보이는 범위를 사용해 그리며, 꺼둔 비교선은 축 계산에서 제외한다.

날짜 선택은 활성 홈 페이지가 실제 회계 기간 시작일을 `inspectionPeriodStart`로 전달할 때만 켜진다. index 1은 기간 첫날이며 시작 0원인 index 0은 선택하지 않는다. 차트를 탭하거나 길게 누른 뒤 좌우로 움직이면 선 뒤의 세로 가이드와 `CumulativeInspectionReadout`을 갱신한다. 날짜/기간 경과일, 곡선별 점·이름과 빨강 지출 금액을 차트 아래에 표시한다. 손을 떼어도 유지하고 닫기·월/회계 시작일 변경·페이지 비활성화로 초기화한다. 롱프레스 전에는 부모 세로 스크롤과 가로 월 이동을 보존한다. CategoryDetail의 기본 null과 기존 Canvas 오버로드는 선택 기능을 사용하지 않는다.

선택 금액은 켜진 비교선과 주 곡선의 원본 `Long`이며 애니메이션 배열을 사용하지 않는다. 당월 미래 지점은 당월 금액만 생략하고 오늘까지만 표시한다는 안내를 둔다. 같은 경과일에 전월·평균·예산 값이 있으면 조회 가능하다. 선택 기간과 실제 곡선 길이 안에서만 조회하며 짧은 전월의 마지막 값을 이후 지점에 외삽하지 않는다. 실제 0원과 없는 지점은 구분한다. 위의 전월 마지막 값 제한은 요약 비교 계산에만 해당하며 날짜별 조회에는 적용하지 않는다. 상세 구현 경계는 [Home rendering/action](03-rendering-action.md#누적-차트-날짜-선택)을 본다.

오늘 목록에는 지출과 수입을 모두 표시한다. 헤더에는 오늘 지출만 표시하며 거래 건수 제한은 없다.

`HomeTransactionCard`는 기존 `TransactionCardInfo`를 재사용하면서 원래 카테고리 칩·테두리·지출/수입 색상을 홈에만 제공한다. 큰 글자·좁은 폭·긴 금액의 세로 배치와 메타데이터 줄바꿈은 유지한다. `HomeImportDataCta`/`HomeFullSyncCta`도 원래 색상·테두리를 `HomeColors`에서 읽으며 다른 화면의 공용 카드/CTA도 색상만 복원하고 배치는 유지한다.

카테고리 행은 원래 배치와 퍼센트 칩/예산 상태로 복원한다. 예산이 있으면 해당 카테고리 예산, 없으면 전체 표시 지출이 비율의 분모이며 별도 ‘예산’/‘비중’ 접두어는 없다. 예산 초과/주의 상태와 총액·퍼센트는 기존 `HomeCategoryExpenseMapper`를 따른다.

## 보조 화면 연결

현재 월의 오늘 내역 아래에서 추천 또는 자동 문구 관리로 진입한다. 후보가 없어도 장부 기록이나 활성 문구가 있으면 관리할 수 있다. AI 업종 확인을 켜거나 꺼도 거래 등록은 사용자가 선택한 시점에만 일어난다.

| 홈 액션 | 진입 대상 | 전달 값 | 주의 |
|---|---|---|---|
| 카테고리 상세 | `CategoryDetailActivity.open(context, category, year, month)` | 선택 category, 현재 year/month | 사용자 정의 하위 카테고리명도 저장된 문자열 기준으로 전달한다. |
| 지출 거래 카드 | `TransactionEditActivity.open(context, expenseId = id)` | `expense.id` | 수정 후 `DataRefreshEvent.TRANSACTION_ADDED/CATEGORY_UPDATED` 계열 refresh를 확인한다. |
| 수입 거래 카드 | `TransactionEditActivity.open(context, incomeId = id)` | `income.id` | 수입은 카드/통계 제외가 아니라 recurring/fixed 성격을 확인한다. |
| 오늘 거래 롱클릭 | `TransactionQuickActionViewModel.open(target)` | 지출/수입 유형과 실제 ID | 수정은 기존 편집 화면을 열고 삭제는 별도 확인 후 한 건만 처리한다. |
| 예상 거래 | `TransactionEditActivity.open(context, expenseId = sourceExpenseId)` | 실제 근거 ID | 미래 예상 행을 새 거래로 삽입하지 않는다. |
| 현재 월 가져오기 | Activity callback `onIncrementalSync` | 없음 | SMS 권한/알림 접근 권한은 Activity/ViewModel 쪽 정책을 따른다. |
| 과거 월 가져오기 | Activity callback `onFullSync` | 현재 page의 year/month | 광고/크레딧 정책과 sync coverage를 같이 본다. |

## 변경 시 체크

1. 홈 섹션을 추가하면 `HomePageData` 생성 위치와 `HomePageContent` 렌더링 위치가 모두 설명되는가?
2. 월 시작일이 1일이 아닐 때 이전/다음 월, 기간 라벨, 동기화 CTA가 같은 기준을 쓰는가?
3. 제외 카드/통계 제외/SMS 제외 키워드가 목록, 합계, 차트, 반복 예상의 각 계약에 맞게 적용되는가?
4. 카테고리 상세/거래 편집 진입 extra가 보조 화면 KB와 일치하는가?
5. Hero 월 전체 기록과 당월 차트 오늘까지 금액의 범위를 구분하는가? 전월 비교의 같은 경과일/수집 상태·실제 0원·짧은 전월·미래 날짜·연도 경계를 확인했는가?
6. 홈 전용 테마·누적 차트이 다른 화면의 기능·배치/공통 차트 기본값에 영향을 주지 않는가?
7. 날짜 선택이 실제 회계 시작일·표시 곡선의 원본 금액과 맞고, 당월 미래/짧은 전월/꺼진 선·실제 0원을 구분하는가? 닫기·기간/페이지 변경 시 초기화와 기존 부모 스크롤을 보존하는가?

- 이번 회계월의 전체·납부 완료·남은 예상액 아래에 오늘부터 기간 말까지 예정된 첫 3건을 표시한다. 4건 이상이면 전체 예정 건수와 표시 건수를 함께 적는다. 카드와 전체 보기 버튼은 같은 상세 창을 연다.

- 최신 색상은 `9b4b4bf`의 팔레트를 따른다. 공통 수입은 라이트 `#137FEC`·다크 `#3AC977`, 지출은 공통 `#EF4444`다. 홈 그라데이션의 큰 금액은 흰색, 수입은 흰색 80%, 점은 흰색 50%다. 통계 제외 금액은 보조색과 태그로 구분하고 고정 태그는 Coral을 사용한다. 편집은 지출 `FriendlyMoneyColors.Coral`, 수입 `FriendlyMoneyColors.Mint`, 이체 `FriendlyMoneyColors.Sky`를 사용한다. 기능·배치·차트 비교선은 유지한다. 이번 색상 복원의 실행 결과는 [후속 통합 검증 기록](../../project-context/08-home-ledger-ux-validation-20260909.md)의 색상 복원 절을 따른다.
