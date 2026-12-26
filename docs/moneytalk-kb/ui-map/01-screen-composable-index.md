---
type: reference
title: Screen Composable Index
description: MoneyTalk 화면별 Composable 계층과 관련 KB 라우팅을 요약한다.
tags: [moneytalk, ui, compose, screen]
resource: app/src/main/java/com/sanha/moneytalk/
timestamp: 2026-09-09T00:00:00+09:00
status: draft
---

# Screen Composable Index

> 기준: 2026-09-08 Composable 선언 목록에 2026-09-09 홈 차트 날짜 선택 경로를 반영했다. 화면 요구사항은 각 담당 KB를 함께 본다.

## 앱 진입

| 화면 | 주요 파일 | KB |
|---|---|---|
| Splash/Intro | `IntroActivity` → `SplashScreen` → 첫 실행 `OnboardingScreen` / `OnboardingPageContent` (자동 기록, AI, 결제 알림, 개인정보) → `PermissionScreen`. 런처와 같은 `ic_moneytalk_wallet` 사용 | [onboarding](../onboarding/README.md) |
| App root | `MainActivity.kt` → `MoneyTalkApp.kt`, `SmsSyncDialogs.kt`, 월별 sync 보상형 광고/전역 다이얼로그, `navigation/NavGraph.kt`, `navigation/BottomNavItem.kt` | [app-shell](../app-shell/README.md), [budget-credit-monetization](../budget-credit-monetization/02-policy-and-plans.md) |

## 하단 탭 4개

| 탭 | 주요 Composable/파일 | 함께 볼 KB |
|---|---|---|
| Home | `HomeScreen` → `HomePageContent` → 권한/가져오기 → `MonthlyOverviewSection` → `HomeReviewCard` → `SpendingTrendSection` → 오늘 `HomeTransactionCard` → `SpendingBriefingCard` → `CategoryExpenseSection` → `RecurringExpenseForecastCard` | [home](../home/README.md), [home surface map](../home/package-reference/05-surface-map.md) |
| History | `HistoryScreen` → `HistoryScrollLayout`, `PeriodSummaryCard`, `SearchBar`/`SearchSummary`, `FilterTabRow`/`FilterBottomSheet`, `TransactionListView`/`BillingCycleCalendarView`. 환불 행은 `TransactionReviewSheet`로 연결하고 날짜 선택은 필터와 정렬을 전달 | [history](../history/README.md), [filtering](../filtering/README.md) |
| 분석 (Chat) | `ChatScreen` → `AnalysisDashboard` → `AnalysisSummary`·`AnalysisChanges` → `AnalysisEvidence` 또는 `TransactionReviewSheet`. 질문은 `ChatRoomView`로 이동하고 지난 대화는 `ChatRoomListView`에 보존. 뒤로가기는 진입한 곳으로 복귀 | [chat](../chat/README.md) |
| Settings | `SettingsScreen`, 기능별 `Settings*Section`, `SettingsDialogs`, `SettingsLoadingOverlay`, `BudgetBottomSheet`, `ExportDialog` — 비율 예산 저장은 현재 전체 예산으로 계산하며 범위 초과 입력은 오류 표시와 함께 저장 차단 | [settings](../settings/README.md), [settings menu map](../settings/package-reference/05-menu-map.md) |

## 보조 화면

| 화면 | 주요 파일 | 함께 볼 KB |
|---|---|---|
| Category Detail | `CategoryDetailActivity`, `CategoryDetailScreen`, `CategoryDetailHeroCard`, `CategorySpendingTrendInfo`, `CategoryTransactionRow` → `TransactionReviewSheet` | [category-detail](../category-detail/README.md) |
| Transaction Edit | `TransactionEditActivity`, `TransactionEditScreen`, `TransactionEditDetailContent`, 기능별 `Transaction*Card`, `TransactionEditViewModel` | [transaction-edit](../transaction-edit/README.md), [transaction-mutation](../transaction-mutation/README.md) |
| 더치페이 | `SplitBillListHost`와 `SelectablePaymentCard`에서 다중 선택, `TransactionDetailSplitBillHost`는 상세에서 단건 정산 진입. `SplitBillScreen`의 인원 바로 아래 `SplitBillSummary`에서 부분 정산 잔여액을 포함한 내 지출을 확인한 뒤 `SplitBillApplyButton`으로 확정. 상세 설정은 별명·나눌 금액·참여자를 편집. 상단 공유 미리보기는 별도 경로이며 `SplitBillPreviewActions`는 공유·복사만 처리 | [history](../history/package-reference/03-rendering-action.md) |
| Transaction Detail List | `TransactionDetailListActivity`, `TransactionDetailListScreen` — 달력 조건과 원결제 필터, 전면 알림의 묶음 또는 월 누적 내역 표시. 월 누적 내역에서는 카테고리·가게명을 제목에 표시 | [transaction-list](../transaction-list/README.md) |
| SMS Settings | `SmsSettingsActivity`, `SmsSettingsScreen`, `SmsSettingsMainContent`, `BlockedPhraseManageScreen`, `BlockedSenderManageScreen`, `ExcludedCardManageScreen` | [sms-settings](../sms-settings/README.md) |
| AI Credit | `AiCreditActivity`, `AiCreditScreen`, AI credit repository state | [ai-credit-screen](../ai-credit-screen/README.md), [budget-credit-monetization](../budget-credit-monetization/README.md) |
| Weekly Evidence | `WeeklyEvidenceActivity`, `WeeklyEvidenceScreen`, `WeeklyEvidenceContent`: 전체/category별 두 기간 탭·합계·날짜 그룹·편집/롱클릭 | [home](../home/package-reference/03-rendering-action.md) |
| Category Review | `CategoryReviewActivity`, `CategoryReviewScreen` → `CategoryReviewContent`, `CategoryReviewList`, `CategoryReviewMessage`. 설정의 직접 확인 메뉴에서 기존 편집 화면으로 연결 | [settings](../settings/package-reference/03-rendering-action.md) |
| Category Settings | `CategorySettingsActivity`, `CategorySettingsScreen` | [category-settings](../category-settings/README.md), [category-classification](../category-classification/README.md) |
| Store Rule Settings | `StoreRuleSettingsActivity`, `StoreRuleSettingsScreen`, `StoreRuleEditorDialog.kt`의 `AddEditRuleDialog` | [store-rule-settings](../store-rule-settings/README.md) |

## 공통 컴포넌트

| 컴포넌트 | 역할 | 주의 |
|---|---|---|
| `TransactionCardCompose` / `TransactionCardInfo` | 거래명·금액 우선의 지출/수입 통합 카드 | History/CategoryDetail/TransactionList 공용. Home은 같은 Info를 받는 `HomeTransactionCard`로 원래 표현을 사용. 공용은 수입 라이트 파랑·다크 초록, 지출 빨강·별도 상태 FlowRow. 통계 제외 금액은 보조색, 고정 태그는 Coral. 양쪽 모두 글자 배율 1.3 초과·폭 320dp 미만·금액 12자 초과이면 금액을 다음 줄로 배치 |
| `TransactionQuickActionDialog` | 거래 롱클릭 중앙 모달의 수정/삭제 메뉴 | 거래명·닫기 X와 구분선 아래 아이콘 포함 세로 작업 행. 최대 320dp, 행 전체 터치, 삭제만 위험 색상. 수정은 기존 편집 화면, 삭제는 별도 확인. 4개 목록에서 유형과 ID 보존 |
| `TransactionGroupHeaderCompose` / `TransactionGroupHeaderInfo` | 날짜/그룹 헤더 | 목록 grouping 변경 시 확인 |
| `CumulativeTrendSection` / `VicoCumulativeChart` | 누적 추이 차트 | Home과 CategoryDetail의 기간/필터 차이를 같이 확인. 양축 라벨은 `onSurfaceVariant`. 0원 원점부터 `daysInMonth`까지 X축 경과일을 맞춘다. Home은 `showCard = false`와 실제 `inspectionPeriodStart`로 날짜 선택을 켜고, 다른 화면은 기본 true/null 유지 |
| `CumulativeInspectionReadout` | 선택 날짜·기간 경과일과 표시 곡선의 원본 누적 금액 | 활성 홈 페이지에서 선택 시 차트 아래·범례 위에 표시. 지출 금액 빨강, 곡선 구분은 점 색상. 닫기/기간·페이지 변경으로 초기화 |
| `SegmentedTabRowCompose` / `SegmentedTabInfo` | 아이콘 지원 탭, 최소 48dp 높이와 선택 상태 접근성 | History 및 CategorySettings의 `CategoryTypeTabRow`에서 재사용. 선택 색은 Info에서 전달하고 가계부에서만 선택 배경을 지정 |
| `SettingsItemCompose` / `SettingsSectionCompose` | 테마 표면의 설정 row/section | 최소 60dp 행, 부제가 있을 때만 추가 줄. 일반 아이콘 `primary`, 부제목 `onSurface` 60%, 화살표 30%, 위험 행 `error`. Settings menu map과 함께 갱신 |
| `CategoryIcon` | 카테고리 icon/색상 | custom category fallback 확인 |
| `FittedText` (`core/ui/component/FittedText.kt`) | 월, 금액, 하단 탭 이름 등 짧은 문구만 실제 폭에 맞춤 | `MoneyTalkApp`, `MonthlyOverviewSection`, `NetSpendingSummary`, `PeriodSummaryCard`, `PeriodAmount` |
| `rememberMonthPagerPageCount` (`core/ui/component/MonthPagerState.kt`) | 홈·내역·카테고리 상세의 실효 월과 페이지 수 snapshot | 복귀/시작일 변경/재구성 시 갱신. Pager callback에서 시계를 직접 읽지 않음 |
| `CategorySelectDialog` / `CategoryGridItem` | 거래 편집, History filter, Store Rule의 공통 카테고리 picker | `fontScale >= 1.5`에서는 3열과 최대 두 줄 라벨을 유지해 이름 말줄임을 방지 |

## Coachmark

코치마크는 홈, 내역, 설정, 채팅, 필터, 거래 편집, 거래처 규칙 화면에 연결되어 있다. 홈의 두 번째 단계는 원래 누적 차트 target `home_trend`를 사용한다. 접힌 분석 버튼 target은 제거했다. 화면 구조나 주요 버튼 위치를 바꾸면 [coachmark](../coachmark/README.md)를 같이 확인한다.

## 금융 UI 표시 체계

- `HomeTheme`의 다크 보조 글자는 원래 `#6B7684`를 사용한다. `RecurringExpenseForecastCard`의 기본 content color는 `onSurface`, 금액은 공통 지출색이며 날짜·근거와 차트 축은 보조색으로 구분한다.
- 고정 예상 행은 관측 개월 수와 변동 요금의 추정 근거를 표시한다. 홈에는 정액과 변동 요금이 합계에 어떻게 포함됐는지 표시한다. 근거 거래 열기 안내와 실제 결제일·금액의 불확실성 안내를 유지한다.
- 홈 차트는 탭 또는 롱프레스 후 드래그로 실제 회계 시작일 기준 날짜를 선택한다. 켜진 곡선의 원본 `Long`을 읽고, 당월 미래 값은 생략하되 전월·평균·예산의 실제 지점은 조회한다. 짧은 전월을 외삽하지 않는다. 손을 떼어도 선택을 유지하며 닫기/기간·페이지 변경으로 초기화하고 롱프레스 전 부모 스크롤·월 이동을 보존한다. 상세 계약은 [Home rendering/action](../home/package-reference/03-rendering-action.md#누적-차트-날짜-선택)을 본다.

색상·간격·큰 글자 규칙은 [금융 UI 디자인 기준](../project-context/05-finance-ui-design-system-20260908.md), 화면 위계와 독립 리뷰는 [금융 UI 사용성 감사](../project-context/06-finance-ux-plan-20260908.md)를 본다. `MoneyTalkTheme`의 `9b4b4bf` 팔레트와 역할을 공통으로 사용한다. 이번 색상 복원 결과는 아래 후속 검증 링크를 따르며, 과거 검사 통과 여부는 [통합 검증 기록](../project-context/07-finance-ui-validation-20260908.md)과 로그로 확인한다.

- Home은 `HomeTheme`/`HomeColors`로 기존 UI를 복원한다. CTA → 중앙 월 이동/초록·노랑 그라데이션의 월 전체 지출·수입 → 카드 없는 누적 차트 → 예산을 뺀 최근 소비 비교 → 카테고리 → 오늘 전체 내역 → 고정 예상 순서다. 주간 비교가 없으면 브리핑도 숨긴다. 차트의 당월 오늘까지/과거 전체·미래 날짜 제외·수집 상태·실제 0원 보정과 예산/평균 토글은 유지한다. Hero는 월 전체 기록이므로 당월 차트와 범위가 다를 수 있다. 카테고리의 예산/전체 표시 지출 분모 계산은 같고 원래 퍼센트 표시를 사용한다.
- 내역은 검색·추가를 제목에 두고 제목·기간 요약을 스크롤에 따라 접는다. 목록·달력·필터는 한 줄에 남는다. 달력은 큰 글자에서 셀 높이를 늘리고 월 전체를 세로로 스크롤한다.
- App root의 `NavigationBarItem`은 24dp 기본 아이콘과 `label` 슬롯을 사용한다. 선택 아이콘/글자는 `onSurface`, 비선택은 `onSurface` 50%, indicator는 `surface`를 사용한다. 아이콘 설명은 null로 두어 탭 이름을 중복 낭독하지 않는다.
- 채팅은 새 질문 버튼, 기존 대화 목록, 카테고리별 질문 행을 구분한다. 설정은 섹션/코치마크 순서를 유지하며 공통 행을 사용한다. 관리 화면은 복원한 테마를 사용하며 편집 유형색은 지출 `FriendlyMoneyColors.Coral`, 수입 `FriendlyMoneyColors.Mint`, 이체 `FriendlyMoneyColors.Sky`를 따른다.

## 기능별 선언 위치 (2026-09-09 홈 차트 갱신)

아래 경로는 `app/src/main/java/com/sanha/moneytalk/` 기준이다. 기존 책임 분리와 이후 추가한 제품 기능을 함께 기록한다. 공개 진입점, internal/private helper, 문자열을 반환하는 Composable도 실제 선언 기준으로 포함한다.

| 경로 | 선언된 Composable | 책임 |
|---|---|---|
| `MoneyTalkApp.kt` | `MoneyTalkApp`, `BackPressHandler` | 표준 아이콘/label 탭, IME 시 하단바 숨김, 전역 UI와 앱 종료 뒤로가기, 전면 팝업의 단건 상세·묶음 목록·월 누적 내역을 열기 전에 홈 탭 선택 |
| `feature/intro/ui/PermissionScreen.kt` | `PermissionScreen` | SMS 접근 설명과 허용·거절 버튼을 함께 스크롤한다. Play의 OpenAI 동의는 별도 설정이다. |
| `core/theme/Theme.kt` | `MoneyTalkTheme` | 라이트/다크 색상·Typography·확장 의미 색상 공급. 진녹색 시작 화면에서만 상태 표시줄 색상을 IntroActivity가 관리 |
| `core/ui/component/transaction/card/TransactionCardCompose.kt` | `TransactionCardCompose`, `TransactionCardInfo.refundTag` | 큰 글자·좁은 폭·큰 금액 대응, 원결제의 반환액과 환불 연결 상태 |
| `core/ui/component/transaction/header/TransactionGroupHeaderCompose.kt` | `TransactionGroupHeaderCompose` | 날짜/그룹별 수입·지출 표시 |
| `core/ui/component/tab/SegmentedTabRowCompose.kt` | `SegmentedTabRowCompose`, `SegmentedTab` | 선택 상태·아이콘·최소 터치 크기의 공통 탭 |
| `core/ui/component/settings/SettingsItemCompose.kt`, `SettingsSectionCompose.kt` | `SettingsItemCompose`, `SettingsSectionCompose` | 중립 설정 그룹과 내용에 따라 늘어나는 행 |
| `core/ui/component/cta/ImportDataCtaSection.kt`, `FullSyncCtaSection.kt` | `ImportDataCtaSection`, `FullSyncCtaSection` | Friendly elevated 표면·주/보조 글자와 가져오기 Coral/전체 Mint/부분 Honey 표시. 권한/부분 수집/광고 조건과 진행 차단 유지 |
| `core/ui/component/chart/CumulativeTrendSection.kt` | `CumulativeTrendSection` (두 오버로드), `LegendItem` | Info 오버로드의 `showCard` 기본 true. Home만 false로 원래 배치·큰 누적 금액 사용. `scaleToVisibleLines` 기본 false, Home true는 오늘까지 주 곡선·켜진 비교선 기준 Y축. Home의 실제 `inspectionPeriodStart`로 선택 상태/원본 금액 패널을 구성하며 Canvas 오버로드는 유지 |
| `core/ui/component/chart/VicoCumulativeChart.kt` | `VicoCumulativeChart` | 당월 주 곡선은 오늘까지, X축은 시작 0원부터 월말까지. 현재/비교 실선 3dp/2dp, 테마 축 색상·영역 채움 유지. opt-in 선택 가이드/점과 탭·롱프레스 드래그 연결 |
| `core/ui/component/chart/CumulativeInspectionReadout.kt` | `CumulativeInspectionReadout` | 실제 날짜/기간 경과일과 표시 곡선별 원본 Long 누적 금액, 미래/누락 안내와 닫기. 차트 아래 surface 표면에 빨강 지출 금액 표시 |
| `SmsSyncDialogs.kt` | `SmsSyncProgressDialog`, `SmsEngineSummaryDialog`, `SyncStepIndicator` | 동기화 진행 및 신규 지출·환불·수입 건수 표시 |
| `feature/categoryreview/ui/CategoryReviewScreen.kt` | `CategoryReviewScreen`, `CategoryReviewContent`, `CategoryReviewList`, `CategoryReviewMessage` | 전체 기간 미분류 목록, 날짜 그룹·건수, 로딩/오류/빈 상태, 기존 거래 편집 및 복귀 갱신 |
| `feature/home/ui/HomeScreen.kt` | `HomeScreen` | 탭 수명주기, pager, dialog/coachmark. 이전 페이지 연·월의 완료/부분 수집 상태 전달 |
| `feature/home/ui/HomePageContent.kt` | `HomePageContent` | 월간 순지출과 확인할 문자·환불을 먼저 보여준다. 오늘의 실제 거래를 주간 비교와 카테고리보다 위에 둔다. 차트의 실제 회계 시작일은 활성 페이지에 전달하고 마지막 행과 FAB 사이 여백을 유지한다. |
| `feature/home/ui/theme/HomeTheme.kt` | `HomeTheme` | 홈 범위의 기존 MaterialTheme·확장 색상·숫자 Typography 공급, 앱의 테마 선택·구조 유지 |
| `feature/home/ui/theme/HomeColors.kt` | `HomeColors`의 `isDark`, `elevatedCardBackground`, `textPrimary`, `textSecondary`, `border`, `mintTint`, `mintTintContent` (`@Composable` getter) | 홈 거래 카드·CTA·카테고리에 600996a 색상 제공 |
| `feature/home/ui/component/HomeTransactionCard.kt` | `HomeTransactionCard` | 원래 홈 카드의 22dp 반지름·테두리·카테고리 칩·지출 색상, 큰 글자 금액 배치와 기존 Info/클릭 계약 |
| `feature/home/ui/component/HomeImportDataCta.kt` | `HomeImportDataCta` | 원래 홈 가져오기 CTA와 동기화 중 입력 차단 |
| `feature/home/ui/component/HomeFullSyncCta.kt` | `HomeFullSyncCta` | 원래 홈 기간 가져오기 CTA, 부분 수집·광고 유무 안내 |
| `feature/home/briefing/SpendingBriefingCard.kt` | `SpendingBriefingCard` | 주간 비교가 있을 때만 ‘내 소비 한눈에’와 기록 기준·부분 수집 안내 표시. 예산 UI 제거 |
| `feature/home/briefing/BriefingWeeklySection.kt` | `BriefingWeeklySection`, `BriefingPeriodAmount` | 테두리 브리핑 안의 두 7일 금액/날짜(최근 지출색·이전 보조색), 고정 제외, 전체/category 근거 진입 |
| `feature/weeklyevidence/ui/WeeklyEvidenceScreen.kt` | `WeeklyEvidenceScreen`, `WeeklyEvidenceContent` | 동일 날짜·시간대·기준 시각의 두 기간 전환, 합계/목록 및 기존 편집/롱클릭 |
| `feature/home/recurring/RecurringExpenseForecastCard.kt` | `RecurringExpenseForecastCard`, `RecurringExpenseHeader`, `RecurringExpenseRow`, `recurringDate`, `recurringAmount` | 다가올 고정 지출 미리보기와 전체 보기 버튼, 날짜/금액 표시 |
| `feature/home/recurring/RecurringPeriodSheet.kt` | `RecurringPeriodSheet` | 고정지출 현황 전용 창. 손잡이만 아래로 끌어 닫고 본문은 목록에서 스크롤 |
| `feature/home/recurring/RecurringPeriodDetails.kt` | `RecurringPeriodDetails`, `RecurringPeriodSummary`, `RecurringPaymentRow` | 월 시작일 기준 3개 합계와 상태별 거래, 납부 진행률, 다음 기간 예상 펼치기 |
| `feature/home/recurring/RecurringComparison.kt` | `RecurringComparison`, `PaidBar` | 지난달·이번 달 같은 일수의 고정비 납부액 비교. 전체 보기에서만 표시 |
| `feature/home/recurring/InsurancePayments.kt` | `InsurancePayments` | 보험사·카드별 합계, 전월 금액 일치 건수, 원거래 펼치기 |
| `feature/home/recurring/FixedSuggestionEntry.kt` | `FixedSuggestionEntry`, `FixedSuggestionList`, `FixedPhraseHeader` | 고정지출 추천 목록·문구 관리·AI 확인 동의 |
| `feature/home/recurring/FixedSelectionDialog.kt` | `FixedSelectionDialog`, `FixedCheck` | 3개월 근거와 개별 선택, 별도 자동 적용 |
| `feature/home/ui/component/MonthlyOverviewSection.kt` | `MonthlyOverviewSection`, `NetSpendingSummary`, `FittedText` | 월 이동과 순지출, 원결제액·연결 환불·수입, 큰 숫자 한 줄 재측정 |
| `feature/home/ui/component/HomeReviewCard.kt` | `HomeReviewCard` | 수집 가능 범위, 빈 장부, 미연결 환불과 이체 후보·묶은 이체를 표시하고 확인 화면으로 진입 |
| `feature/review/TransactionReviewSheet.kt` | `TransactionReviewSheet`, `ReviewList` | 문자함 대조와 개별 복구, 권한·읽기 실패 상태, 직접 입력, 보류·거절 안내, 원결제 연결 목록. 분석에서 환불만 열면 이체와 문자 안내를 숨김 |
| `feature/review/RefundReviewQueue.kt` | `RefundQueueTabs`, `RefundQueueRow`, `RefundQueueAction` | 연결 전 환불의 대기·제외 목록과 개별 제외·복원 |
| `feature/review/OwnTransferEntry.kt` | `transferEntries` → `TransferToggle`, `OwnTransferEntry` → `TransferSummary` → `TransferSide` | 두 원문 대조, 중복 후보와 문자 시각 확인, 이체 묶기·해제, 후보 거절·복원 |
| `feature/review/ReviewEntry.kt` | `ReviewHeader`, `ReviewHint`, `ReviewEntry`, `RawMessage`, `RefundEntry`, `refundTitle`, `MessageEntry` | 상호·금액·연결 및 확인 제외 상태와 사용자가 펼치는 원문 |
| `feature/review/RefundDetails.kt` | `RefundDetails` | 같은 사용처 결제 필터, 이미 받은 환불과 연결 후 금액, 연결·해제·제안 정정 확인, 확인 제외·복원 |
| `feature/review/RefundStoreSearch.kt` | `RefundStoreSearch` | 환불 상호를 알 수 없을 때 원결제 상호 입력 |
| `feature/home/ui/model/HomeSpendingTrendInfo.kt` | `HomeSpendingTrendInfo.from`, `buildComparisonText` (`@Composable` factory/문구 함수) | `HomeSpendingComparison`의 동일 경과일/과거 전체/수집 상태를 차트로 변환. `AnalysisPeriod`의 당월·전월 색 적용. 실제 0원도 비교 |
| `feature/home/ui/component/CategoryExpenseSection.kt` | `CategoryExpenseSection`, `CategoryRankingExpenseRow` | 원래 카테고리 순위 행·퍼센트·예산 상태와 펼치기/선택 유지 |
| `feature/home/ui/component/AiInsightCard.kt` | `AiInsightCard`, `AiCoachMascot` | 기존 선언 유지, 현재 홈 자동 표시 경로에서는 미호출 |
| `feature/home/ui/component/EmptyExpenseSection.kt` | `EmptyExpenseSection` | 기존 빈 지출 표시 |
| `feature/home/ui/component/SpendingTrendSection.kt` | `SpendingTrendSection` | 공통 차트 연결. 기본 `showCard = true`/`scaleToVisibleLines = false`/`inspectionPeriodStart = null`, HomePageContent만 false/true와 활성 페이지의 실제 회계 시작일 지정 |
| `feature/splitbill/ui/` | `SplitBillListHost`, `SelectablePaymentCard`, `MemberCountSection`, `SplitBillExpenseRow`, `SplitBillSummary`, `SplitBillApplyButton`, `SplitBillNamesDialog`, `SplitBillParticipantsDialog`, `SplitBillAmountsDialog`, `SplitBillPreview`, `SplitBillPreviewActions` | 선택 목록 유지, 인원 변경과 내 지출 계산, 반영 확인, 상세 설정 및 선택적 공유 미리보기 |
| `feature/history/ui/HistoryScreen.kt` | `HistoryScreen`, `rememberHistoryPagerState`, `TransactionListView` | 탭 진입·월 시작일 변경·기간 전환 시 최신 월 선택, 현재 필터/검색/보기, 날짜별 거래 행과 롱클릭 메뉴 연결. `HistoryPaymentSelectionMenu`는 선택·수정·삭제 작업을 연결한다. 검색어가 있을 때 빈 목록은 검색 결과 안내를 표시하고 월별 수집 CTA를 숨김 |
| `feature/history/ui/HistoryHeader.kt` | `SearchBar`, `SearchSummary`, `HistoryTitleBar`, `PeriodSummaryCard`, `PeriodAmount`, `FilterTabRow`, `FilterActionButton` | 접히는 제목/월 요약과 고정 보기·필터 한 줄, 활성 조건명·별도 X 초기화 |
| `feature/history/ui/HistoryScrollLayout.kt` | `HistoryScrollLayout` | 기존 월별 목록/달력의 nested scroll을 받아 요약만 접고 도구 행은 고정. 월/검색/탭 재클릭/FAB 복원 |
| `feature/history/ui/HistoryCalendar.kt` | `rememberCalendarToday`, `BillingCycleCalendarView`, `CalendarDayCell`, `CalendarAmountText` | 복귀 시 오늘 날짜 갱신. 큰 글자에 맞춘 셀 높이·월 세로 스크롤. 7열 금액의 실제 폭을 측정해 부호·만/억 단위와 정확한 원 단위 접근성 설명을 보존 |
| `feature/history/ui/HistoryFilter.kt` | `FilterBottomSheet` | 임시 필터 상태와 시트 조합/적용 |
| `feature/history/ui/HistoryFilterControls.kt` | `FilterTransactionTypeSelector`, `FilterTypeTile`, `FilterGuideCard`, `FilterNoticeCard`, `FilterOptionPillRow`, `FilterOptionPill`, `FilterCategoryChipGroup`, `CategoryChoiceChip`, `FilterCategorySummaryRow` | 유형/옵션/카테고리 선택 UI |
| `feature/history/ui/HistoryFilterPickers.kt` | `CardFilterListBottomSheet`, `CategoryFilterListBottomSheet`, `CategoryFilterListRow` | 카드/카테고리 전체 목록 선택 |
| `feature/chat/ui/ChatScreen.kt` | `ChatScreen` | 분석·지난 대화·질문 전환, 원격 전송 확인과 변경 제안 |
| `feature/chat/analysis/AnalysisDashboard.kt` | `AnalysisDashboard`, `AnalysisContent`, `AnalysisCard`, `AnalysisRow`, `AnalysisNote`, `periodText`, `won` | 비교 가능 여부, 대기·제외한 환불, 미분류·중복·이체 후보, 질문 진입 |
| `feature/chat/analysis/AnalysisSummary.kt` | `AnalysisSummary`, `comparisonMessage` | 두 기간 비교, 순지출과 결제액 전환, 환불 영향 |
| `feature/chat/analysis/AnalysisChanges.kt` | `AnalysisChanges`, `CategoryDifference`, `PeriodComparison`, `PeriodPane` | 카테고리별 증감과 기간별 거래, 전체 내역 진입 |
| `feature/chat/analysis/AnalysisPeriod.kt` | `PeriodLabel`, `shortPeriod` | 기간별 날짜, 도형, 밝은 화면과 어두운 화면의 색 |
| `feature/chat/analysis/AnalysisEvidence.kt` | `AnalysisEvidence`, `EvidenceRow` | 기간별 원거래와 연결한 환불을 구분해 편집·확인으로 진입 |
| `feature/chat/ui/ChatChangeDialog.kt` | `ChatChangeDialog`, `ChangeDetails`, `paymentText` | 변경 전후 행을 모두 미선택으로 시작하고 선택 항목만 승인 |
| `feature/chat/ui/ChatRoomListView.kt` | `ChatRoomListView`, `SessionItem` | 새 질문 CTA, 기존 대화와 삭제 진입 |
| `feature/chat/ui/ChatRoomView.kt` | `ChatRoomView` | 메시지 목록/입력/전송 화면 |
| `feature/chat/ui/ChatGuideQuestions.kt` | `GuideQuestionsOverlay` | 질문 가이드 |
| `feature/chat/ui/ChatMessageBubble.kt` | `ChatBubble` | 기기 조회와 AI 응답을 구분하는 메시지 카드 |
| `feature/chat/ui/ChatTypingIndicator.kt` | `TypingIndicator` | 응답 진행 표시 |
| `feature/chat/ui/ChatRetryButton.kt` | `RetryButton` | 오류 재시도 |
| `feature/chat/ui/ChatRewardAdDialog.kt` | `RewardAdDialog` | 크레딧 충전 광고 안내 |
| `feature/chat/ui/ChatServiceUnavailableDialog.kt` | `AiServiceUnavailableDialog` | AI 서비스 상태 안내 |
| `feature/settings/ui/SettingsScreen.kt` | `SettingsScreen` | 탭 진입, launcher, state/intent 연결 |
| `feature/settings/ui/SettingsDisplaySection.kt` | `SettingsDisplaySection` | 테마/화면 설정 |
| `feature/settings/ui/SettingsBudgetSection.kt` | `SettingsBudgetSection` | 월 시작일/예산 메뉴 |
| `feature/settings/ui/SettingsCreditSection.kt` | `SettingsCreditSection` | AI 크레딧 메뉴와 잔액 화면의 단색 지갑은 `ic_notification` 사용 |
| `feature/settings/ui/SettingsCategorySection.kt` | `SettingsCategorySection` | 카테고리와 거래처 관리, 배포용 OpenAI 자동 분류 설정 |
| `feature/settings/ui/PlayAiConsentDialog.kt` | `PlayAiConsentDialog` | 분류와 가게명 비교를 위한 OpenAI 전송 안내, 동의와 철회 |
| `feature/settings/ui/SettingsDataSection.kt` | `SettingsDataSection` | 상단 거래 알림과 시스템 차단 상태, 전면 소비 알림 진입, 동기화/백업/복원/삭제 메뉴 |
| `feature/spendingalert/PaymentAlertGuide.kt` | `dialog_payment_guide` (XML) | 기존 사용자 홈에서 상단 알림 켜기와 전면 알림 미리 보기·설정 안내 |
| `feature/spendingalert/SpendingAlertSettingsActivity.kt` | `SpendingSettingsPanel`, `SpendingAlertView` (XML) | 알림 대상·월 누적 정보·배경 설정과 미리 보기. 실제 알림 창만 누적에 포함된 거래 목록으로 이동 |
| `feature/settings/ui/SettingsAppSection.kt` | `SettingsAppSection` | 앱 정보 메뉴 |
| `feature/settings/ui/SettingsDialogs.kt` | `SettingsDialogs` | activeDialog 분기와 이벤트 연결 |
| `feature/settings/ui/SettingsLoadingOverlay.kt` | `SettingsLoadingOverlay` | 장기 작업 진행 표시 |
| `feature/categorysettings/ui/CategorySettingsScreen.kt` | `CategorySettingsScreen`, `CategoryTypeTabRow`, `CategoryListItem` | 공통 세그먼트 기반 유형 선택, 카테고리 목록/삭제 |
| `feature/smssettings/ui/SmsSettingsScreen.kt` | `SmsSettingsScreen` | route/title/back과 하위 화면 조합 |
| `feature/smssettings/ui/SmsSettingsMainContent.kt` | `SmsSettingsMainContent` | SMS 설정 요약/동기화/관리 메뉴. 제외 카드 아이콘은 `ic_notification` 사용 |
| `feature/smssettings/ui/BlockedPhraseManageScreen.kt` | `BlockedPhraseManageScreen`, `BlockedPhraseItem` | 제외 문구 관리 |
| `feature/smssettings/ui/BlockedSenderManageScreen.kt` | `BlockedSenderManageScreen` | 차단 발신자 관리 |
| `feature/smssettings/ui/ExcludedCardManageScreen.kt` | `ExcludedCardManageScreen`, `ExcludedCardItem` | 제외 카드 관리 |
| `feature/storerulesettings/ui/StoreRuleSettingsScreen.kt` | `StoreRuleSettingsScreen`, `StoreRuleListItem` | 거래처 규칙 목록/화면 조합 |
| `feature/storerulesettings/ui/StoreRuleEditorDialog.kt` | `AddEditRuleDialog` | 규칙 추가/편집 입력 |
| `feature/transactionedit/ui/TransactionEditScreen.kt` | `TransactionEditScreen`, `TransactionEditForm`, `TimePickerDialog` | 상태 수집, 로딩/없는 거래 안내, picker/저장 결과 |
| `feature/transactionedit/ui/TransactionDetailSplitBill.kt` | `TransactionDetailSplitBillHost`, `TransactionDetailSplitAction` | 기존 지출의 상세 하단 1/N 정산·재정산·정산 취소, 공유와 반영 전 원본 검증 및 상세 복귀 |
| `feature/transactionedit/ui/TransactionEditDetailContent.kt` | `TransactionEditDetailContent` | 기능 카드 배치 |
| `feature/transactionedit/ui/TransactionEditChrome.kt` | `TransactionEditTopBar`, `TransactionEditBottomActions`, `TransactionEditSystemBars` | 상하단 액션과 시스템 바 |
| `feature/transactionedit/ui/TransactionHeroCard.kt` | `TransactionHeroCard`, `EditableHeroText`, `EditableHeroAmount`, `TransactionTypeSegmentedControl`, `TransactionType.accentColor` | 거래명 행 아래 전체 폭의 금액 입력, 사용자 글자 배율과 실제 표시 폭으로 크기 조정. 유형 Composable 확장 함수가 테마의 의미 색상 반환 |
| `feature/transactionedit/ui/TransactionBasicInfoCard.kt` | `TransactionBasicInfoCard`, `DetailActionRow`, `DetailStaticRow`, `DetailEditRow`, `DetailRowFrame`, `DetailLabel`, `CompactRuleCheckbox` | 기본 입력과 정보 행 |
| `feature/transactionedit/ui/TransactionAutomationCard.kt` | `TransactionAutomationCard`, `AutomationOptionRow`, `SameStoreHeaderCheckbox`, `fixedShortLabel`, `fixedDescription` | 고정/통계 제외 값과 일괄 적용 범위. 기존 false 규칙도 체크 영역을 유지하며 스위치 OFF는 false 값 적용, 체크 해제는 규칙 제거 |
| `feature/transactionedit/ui/TransactionSameStoreRuleCard.kt` | `TransactionSameStoreRuleCard`, `RuleKeywordInput`, `KeywordGuideCard` | 동일 거래처 적용 키워드 |
| `feature/transactionedit/ui/TransactionOriginalSmsCard.kt` | `TransactionOriginalSmsCard` | 원본 문자 표시 |
| `feature/transactionedit/ui/TransactionEditComponents.kt` | `TransactionSectionCard`, `TransactionDivider` | 거래 편집 카드 공통 요소 |
| `feature/transactionactions/ui/TransactionSelectionBar.kt` | `TransactionSelectionBar` | 선택 건수·적격 지출 합계, 현재 목록 전체 선택과 선택 해제, 취소·일괄 작업·더치페이 진입 |
| `feature/transactionactions/ui/BulkTransactionMenu.kt` | `BulkTransactionMenu` | 선택 상태에 맞는 작업 시트와 카테고리 선택, 변경·삭제 확인 및 적용 |
| `feature/transactionactions/ui/BulkActionSheet.kt` | `BulkActionSheet`, `ActionLabel`, `ChoiceRow`, `Choice` | 선택 요약, 카테고리·고정 거래·통계 반영의 현재 값과 혼합 상태, 분리된 삭제 행 |
| `feature/transactionactions/ui/TransactionQuickActionDialog.kt` | `TransactionQuickActionDialog`, `TransactionQuickActionContent`, `QuickTransactionMenuItem` | 중앙 모달의 거래명·닫기와 아이콘 포함 세로 수정/삭제 행, 기존 편집 화면 진입과 삭제 확인 |

알림 진입의 거래 식별/삭제 후 처리 계약은 [notification-display](../notification-display/README.md)와 [transaction-edit](../transaction-edit/README.md)를 따른다. 상태/서비스/mapper 분리의 전체 감사는 [화면과 기능 책임 감사](../project-context/03-screen-function-architecture-audit.md)를 본다.

- 홈 누적 추이의 현재/이전 월 범례는 월만 표시한다. 상단 월 선택과 실제 비교 기간은 연도를 유지한다.

- 현재 회계월 홈 최하단에 다가올 고정 지출을 최대 3건 표시한다. 전체 보기에서 월 시작일 기준 납부 현황을 연다. 미리보기 없이 이번 기간 내역만 있으면 전체 보기 버튼을 유지한다. 둘 다 없으면 숨긴다. 근거 거래 진입과 80dp 하단 여백은 유지한다.

- 최신 색상은 `9b4b4bf`의 팔레트를 따른다. 공통 수입은 라이트 `#137FEC`·다크 `#3AC977`, 지출은 공통 `#EF4444`다. 홈 그라데이션의 큰 금액은 흰색, 수입은 흰색 80%, 점은 흰색 50%다. 통계 제외 금액은 보조색과 태그로 구분하고 고정 태그는 Coral을 사용한다. 편집은 지출 `FriendlyMoneyColors.Coral`, 수입 `FriendlyMoneyColors.Mint`, 이체 `FriendlyMoneyColors.Sky`를 사용한다. 기능·배치·차트 비교선은 유지한다. 이번 색상 복원의 실행 결과는 [후속 통합 검증 기록](../project-context/08-home-ledger-ux-validation-20260909.md)의 색상 복원 절을 따른다.


- 가계부의 제목·월 요약은 내역 스크롤에 따라 접히고 목록·달력·필터는 한 줄에 남는다. 좁은 화면/큰 글자는 도구 행을 가로로 스크롤할 수 있으며 터치 영역을 줄이지 않는다. 활성 필터의 짧은 조건명과 전체 접근성 설명, 별도 초기화 X를 유지한다. 월 변경·검색 전환·탭 재클릭·맨 위로 이동하면 요약도 복원한다. 검색 중에는 목록을 표시하고 종료하면 기존 보기 모드로 돌아간다.
