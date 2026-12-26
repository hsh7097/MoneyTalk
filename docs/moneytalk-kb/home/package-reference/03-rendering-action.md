---
type: package-reference
title: Home rendering/action
description: HomeScreen의 Composable 섹션, dialog, 클릭 action, 코치마크 연결을 설명한다.
tags: [moneytalk, home, compose, action]
resource: app/src/main/java/com/sanha/moneytalk/feature/home/ui/HomeScreen.kt
timestamp: 2026-09-09T00:00:00+09:00
status: draft
---

# Home rendering/action

## 주요 Composable

| Composable | 역할 | 액션 |
|---|---|---|
| `HomeScreen` | Home 탭 entry, state 수집, dialog/coachmark overlay | 월 이동, 분류 dialog, category detail, transaction edit |
| `HomeTheme` (`ui/theme/HomeTheme.kt`) | 기존 홈 Typography와 9b4b4bf 색상을 홈 범위에 제공 | 앱 테마 선택/시스템 바 처리와 다른 화면의 배치는 바깥에서 유지 |
| `HomePageContent` (`HomePageContent.kt`) | CTA → 월 요약 → 누적 차트 → 최근 소비 비교 → 카테고리 → 오늘 전체 내역 → 현재 월 고정 예상 | 섹션별 callback 전달, 분석 접기와 오늘 3건 제한 없음 |
| `MonthlyOverviewSection` / `MonthlySummary` | 월 이동과 기간, 녹색 카드의 지출·수입 | 월 이동 48dp, 금액 `displayMedium`, `FittedText` |
| `HomeImportDataCta` / `HomeFullSyncCta` (`component/**`) | 원래 홈의 테두리·색상·22dp 반지름을 보존한 수집 CTA | 기존 권한/부분 수집/광고 조건과 동기화 중 입력 차단 유지 |
| `HomeTransactionCard` (`component/HomeTransactionCard.kt`) | 기존 `TransactionCardInfo`로 홈의 카테고리 칩·테두리·지출 색상 복원 | 클릭/롱클릭을 상위에 위임, 큰 글자·긴 금액의 세로 배치 유지 |
| `HomeTrendSection` / `MonthlyPlot` | 월 전체 축에 당월 기록과 전월 실제 지출 표시 | 날짜 선택·닫기, 비교 선 선택 |
| `RecurringExpenseForecastCard` / `RecurringPeriodDetails` | 전체·납부 완료·남은 예상액, 최대 3건의 예정일과 회계월 상세 | 전체·납부 완료·남은 고정지출 선택, 실제 거래 열기. 같은 기간의 보험료 펼침 상태는 보험사·카드별로 보관 |
| `RecurringPeriodSheet` | 본문 목록과 상단 손잡이가 분리된 현황 창 | 본문 드래그는 목록에만 전달. 상단 손잡이, 닫기 버튼, 외부 터치와 시스템 뒤로가기로 닫기 |
| `FixedSuggestionEntry` / `FixedSuggestionList` | 현재 월의 추천, 자동 문구와 AI 확인 관리 | 동의·해제, 숨기기·복원, 자동 문구 해제 |
| `FixedSelectionDialog` | 문구와 카드·일자·금액 조건, 개별 결제 근거 | 직접 선택한 거래만 저장. 향후 자동 등록은 독립 체크 |
| `InsurancePayments` | 납부 건수·합계와 지난 기간 동일 금액 건수 | 펼친 뒤 각각의 실제 거래 ID로 이동 |
| `RecurringComparison` | 전체 보기에서 지난달과 이번 달 동일 일수의 고정비 납부액과 차이 표시 | 두 기간의 날짜, 색, 모양과 동일한 축의 막대로 구분. 예상액은 제외하며 비교 기간에 결제 미확인 건이 있으면 증감 대신 확인된 금액만 표시했다는 안내 제공 |
| `CumulativeInspectionReadout` (`core/ui/component/chart/CumulativeInspectionReadout.kt`) | 선택 날짜·기간 경과일과 표시 곡선의 원본 누적 금액을 차트 아래 표시 | 닫기로 선택 해제, 지출 금액은 빨강·곡선 구분은 점 색상 |
| `CategoryExpenseSection` (`component/CategoryExpenseSection.kt`) | 기존 카테고리 지출 행·비율/예산 상태 | 상위 3개·전체 펼침과 상세 이동 |
| `AiInsightCard` (`component/AiInsightCard.kt`) | 남아 있는 기존 선언; 현재 홈에서는 미호출 | 다시 연결하면 비용 정책부터 검토 |
| `EmptyExpenseSection` (`component/EmptyExpenseSection.kt`) | 데이터 없음 상태 | SMS 권한/동기화 CTA 확인 |

## Dialog와 overlay

| UI | 파일 | 역할 |
|---|---|---|
| 미분류 분류 dialog | `HomeScreen.kt` | 미분류 건이 있을 때 전체 분류 실행 유도 |
| 거래 작업 중앙 모달 | `feature/transactionactions/ui/TransactionQuickActionDialog.kt` | 오늘 거래 롱클릭으로 수정/삭제 메뉴 표시. 수정은 기존 편집 화면, 삭제는 확인 후 처리 |
| Home coachmark | `ui/coachmark/HomeCoachMark.kt`, `CoachMarkOverlay.kt` | 월 지출과 기존 누적 차트 `home_trend` 안내. 차트가 아직 compose되지 않아 target이 없으면 기존 정책에 따라 생략 |

## Navigation/action

- 홈·내역·카테고리 상세의 월 Pager는 `rememberMonthPagerPageCount`에서 계산한 동일한 페이지 수를 읽는다. 이 helper는 실효 현재 월을 Compose state로 보관하고 복귀/시작일 변경/재구성 때 갱신한다. 측정 중 시계를 직접 다시 읽지 않아 월 경계에서 Pager의 캐시와 측정 범위가 달라지는 충돌을 방지한다.
- 전경에서 아무 재구성 없이 월 경계를 넘긴 경우에는 이전 허용 월을 유지하다 일반 UI 갱신 또는 화면 복귀 때 새 월을 연다. 그 사이 오늘 탭 재클릭이 새 월로 즉시 이동하는 것까지는 보장하지 않으며, 이번 수정에 주기적인 시계 확인이나 추가 refresh wrapper를 넣지 않았다.
- 카테고리 클릭은 `CategoryDetailActivity.open()`으로 상세 화면을 연다.
- 거래 클릭 또는 수정은 `TransactionEditActivity` 경로를 확인한다.
- 오늘 거래 롱클릭은 `TransactionTarget.Expense/Income(id)`를 화면별 `TransactionQuickActionViewModel`에 전달한다. 모달에는 거래명·닫기·수정/삭제만 표시하며 닫기는 데이터를 바꾸지 않는다. 수정은 유형과 ID로 기존 상세 편집을 연다.
- 시스템 영역을 뺀 상단 6dp, 좌우 16dp, 목록 간격 16dp, 월 선택과 카드 사이 10dp다. 녹색 카드의 지출액과 수입 줄 사이 간격은 8dp다. 모서리 24dp, 좌우 22dp·상하 20dp를 유지하고 높이는 글자 크기에 맞춰 늘린다. 차트·카테고리·고정지출은 배경 카드, 오늘 거래는 각 22dp 둥근 카드로 유지한다. 큰 글씨에서는 스크롤을 허용한다.
- 현재 회계월의 고정지출 카드 아래에 오늘 거래를 최신순으로 모두 표시한다. 제목 옆 지출 합계와 클릭·롱클릭, 거래 유형별 ID를 유지한다.
- 홈 목록의 content padding은 위 16dp·아래 80dp다. 맨 아래까지 스크롤했을 때 마지막 거래 금액과 터치 영역이 ‘맨 위로’ FAB 위로 올라오도록 하단 공간을 확보한다.
- 전체 보기에서 기간·건수·금액과 납부율을 보여준다. 현재 기간 이후의 미리보기 항목은 전체 목록 끝에서 따로 펼치고 합계에서 제외한다. 예상을 실제 결제나 확정 일정으로 표현하지 않으며 클릭은 `sourceExpenseId`의 실제 거래를 연다. 홈의 각 예정 건에 거래처와 카드·분류, 월·일, 예상액과 반복 근거를 표시한다. 변동 요금은 마지막 납부액 추정임을 구분한다. 상세 납부 완료 행에서는 날짜·상태 문구만 민트 배경과 굵은 녹색 글씨로 구분한다. 결제일·금액이 달라질 수 있다는 안내는 유지한다.
- 전체 월 동기화는 Activity-scoped `MainViewModel.showFullSyncAdDialog()`와 연결된다.
- `onRequestSmsPermission`은 Activity 권한 요청 callback이므로 화면 내부에서 직접 permission launcher를 만들지 않는다.

## 누적 차트 날짜 선택

- `HomePageContent`는 `DateUtils.getCustomMonthPeriod()`의 실제 회계 기간 시작일을 `LocalDate`로 변환해 홈의 `HomeTrendSection`에 전달한다. 날짜 선택은 활성 페이지에서만 가능하며 카테고리 상세는 공통 누적 차트를 유지한다.
- 차트를 짧게 누르면 해당 날짜를 선택하고, 길게 누른 뒤 좌우로 움직이면 선택 날짜를 바꾼다. 롱프레스가 성립하기 전 이동은 소비하지 않아 홈 세로 스크롤과 가로 월 pager를 보존한다. 손을 떼어도 선택을 유지하며 `닫기`, 선택 월/회계 시작일 변경, 페이지 비활성화 시 초기화한다.
- 홈에서는 당월·전월·평균·예산 선의 끝과 비교일·선택일에 별도 점이나 네모를 그리지 않는다. 표시할 값이 첫날 하나뿐이면 첫날 선택 영역의 왼쪽 경계부터 실제 첫날 좌표까지 같은 굵기로 긋는다. 날짜 선택선은 지출선 뒤에 그린다. 금액 패널은 차트 아래에 두어 선택 중 차트 위치를 유지한다. 날짜는 `기간 시작일 + (dayIndex - 1)`이며 `M월 d일 · 기간 N일차 누적`으로 표시한다. 시작 0원인 index 0과 plot 밖은 날짜 내역으로 선택하지 않는다.
- `CumulativeChartInspection`은 주 곡선과 켜진 전월·3/6개월 평균·예산선의 원본 `Long`만 읽는다. 렌더링 애니메이션용 0원 배열이나 꺼진 선은 금액 근거로 사용하지 않고 실제 0원은 그대로 표시한다. 선택 범위는 선택 회계 기간과 표시 곡선의 실제 길이 안으로 제한한다.
- 당월 오늘 이후에는 당월 금액을 생략하고 오늘까지만 표시한다는 안내를 둔다. 같은 경과일의 전월·평균·예산 값이 있으면 조회할 수 있다. 각 비교선은 해당 index가 있을 때만 표시하며 짧은 전월의 말일 값을 이후 날짜로 연장하지 않는다. 이는 날짜별 조회 계약이며 아래의 기존 요약 비교 계산과 구분한다. 날짜 선택은 새 DB 조회·저장·AI 호출을 만들지 않는다.

## 분리 후 경계

- `HomeScreen`은 state 수집, pager와 ViewModel 연결, 알림/코치마크/분류 dialog를 담당한다. 선택 페이지의 이전 `year/month`에 대해 sync coverage와 부분 수집 여부를 확인해 `isPreviousMonthSynced`로 전달한다. 회계월 시작일과 연도 경계도 기존 coverage 정책을 따른다.
- `HomePageContent`는 월 합계, 추이, 카테고리, 고정지출, 오늘 내역을 조합한다. 기간 가져오기, 고정 추천·관리 등 보조 동작은 뒤에 둔다.
- `HomeTheme`과 공통 테마 색상은 최신 요청에 따라 `9b4b4bf` 기준으로 복원한다. 홈의 다크 보조 글자는 원래 `#6B7684`를 쓰고 고정 예상 카드의 기본 글자는 `onSurface`, 금액은 공통 지출색을 사용한다. 기존 Typography·시스템 바 처리·그라데이션·섹션 순서는 유지한다.
- `HomeColors`와 홈 전용 거래 카드/CTA는 원래 홈의 색상·테두리·카테고리 칩을 제공한다. `TransactionCardInfo`와 클릭 계약은 재사용하며 History 등 다른 화면은 공용 `TransactionCardCompose`/CTA의 현재 배치에 원래 팔레트를 적용한다.
- `BriefingBudgetSection`은 호출 제거 후 파일도 삭제했다. `SpendingBriefingCalculator`의 예산 `null`·0원·초과·잔여 일수 계산, 예산 설정과 차트의 양수 예산 토글은 유지한다. 과거 월 계산의 예산 값도 현재 공통 예산이며 월별 스냅샷은 아니다. `SpendingBriefingCard`는 `weeklyComparison`이 있을 때만 기록 안내와 고정 지출을 제외한 최근/이전 7일을 보여준다.
- `HomeSpendingComparison.calculate()`는 누적 배열 0번을 시작 0원으로 보고 당월 차트 비교는 `todayDayIndex`까지, 과거 월은 각 월 마지막 누적값을 비교한다. 전월이 더 짧으면 마지막 지점으로 제한한다. Hero는 `monthlyExpense`의 월 전체 기록을 표시하므로 미래 날짜 기록이 있으면 당월 차트의 오늘까지 금액과 다를 수 있다. 예산/카테고리도 저장된 월 전체 기록 기준을 유지한다.
- `HomeSpendingTrendInfo.from()`은 선택 기간의 수집 완료·부분 아님·SMS 권한과 이전 월의 수집 완료 여부를 비교 조건으로 사용한다. 수집 미완료와 배열 부재는 평가 대신 안내하고, 수집 범위가 확인된 전월 0원은 실제 금액 차이로 비교한다. 전월 곡선은 이전 월 수집 범위가 확인됐을 때만 표시한다. 이는 앱의 수집 상태 확인이며 실제 금융 기록 전체의 완전성 보장이 아니다.
- 홈은 `HomeTrendSection`의 선분과 점을 원본 경과일에 그린다. 카테고리 상세의 기존 차트는 유지한다.
- 카테고리 UI는 600996a의 행/퍼센트/예산 상태 표시로 복원하고 `HomeCategoryExpenseInfo`와 mapper 계산은 유지한다. 예산이 있으면 지출/카테고리 예산, 없으면 지출/전체 표시 지출 합계가 비율의 분모다. 복원 UI에는 별도 ‘예산 %’/‘비중 %’ 접두어가 없다.
- 최신 색상 복원은 홈과 공통 화면의 팔레트를 대상으로 하며 DB 저장·수집 정책·AI 호출·광고 조건을 바꾸지 않는다. 공통 컴포넌트를 사용하는 다른 화면의 현재 기능·배치는 유지한다.
- 월 이동, 실제 날짜와 같은 위치의 점, 고정지출 상세, 오늘 전체 거래와 탭·길게 누르기를 회귀 확인한다.

공통 표현 기준은 [금융 UI 디자인](../../project-context/05-finance-ui-design-system-20260908.md), 선택 이유는 [사용성 감사](../../project-context/06-finance-ux-plan-20260908.md)를 따른다.

- 기본 범례는 지난달 실적을 나타낸다. 비교선 메뉴에서 기간·평균·예산을 선택한다. 비교 기준과 버튼(화살표 포함)이 12dp 간격으로 들어갈 때만 한 줄에 놓는다. 공간이 부족하면 글자 크기를 유지하고 버튼을 4dp 아래의 다음 줄에 둔다.

- 이번 회계월의 전체·납부 완료·남은 예상액 아래에 오늘부터 기간 말까지 예정된 첫 3건을 표시한다. 4건 이상이면 전체 예정 건수와 표시 건수를 함께 적는다. 카드와 전체 보기 버튼은 같은 상세 창을 연다.

- 최신 색상은 `9b4b4bf`의 팔레트를 따른다. 공통 수입은 라이트 `#137FEC`·다크 `#3AC977`, 지출은 공통 `#EF4444`다. 홈 그라데이션의 큰 금액은 흰색, 수입은 흰색 80%, 점은 흰색 50%다. 통계 제외 금액은 보조색과 태그로 구분하고 고정 태그는 Coral을 사용한다. 편집은 지출 `FriendlyMoneyColors.Coral`, 수입 `FriendlyMoneyColors.Mint`, 이체 `FriendlyMoneyColors.Sky`를 사용한다. 기능·배치·차트 비교선은 유지한다. 이번 색상 복원의 실행 결과는 [후속 통합 검증 기록](../../project-context/08-home-ledger-ux-validation-20260909.md)의 색상 복원 절을 따른다.
