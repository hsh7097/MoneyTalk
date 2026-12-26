---
type: rendering-action
title: History Rendering Action
description: History 화면의 Composable, action, navigation 연결을 설명한다.
tags: [moneytalk, history, rendering, action, compose]
resource: app/src/main/java/com/sanha/moneytalk/feature/history/ui/
timestamp: 2026-09-09T00:00:00+09:00
status: draft
---

# 03 Rendering Action

## 렌더링 구성

```text
HistoryScreen
├── HistoryScrollLayout
│   ├── HistoryTitleBar / SearchBar + PeriodSummaryCard (접히는 요약)
│   ├── FilterTabRow (고정 도구 한 줄)
│   └── HorizontalPager → LazyColumn 거래 목록 / HistoryCalendar
├── HistoryFilter
├── HistoryDialogs
├── TransactionCardCompose
├── TransactionQuickActionDialog
└── TransactionGroupHeaderCompose
```

## Action 흐름

- 월 Pager의 페이지 수는 `rememberMonthPagerPageCount`의 실효 월 snapshot을 사용한다. 복귀/시작일 변경/재구성 시 갱신하며 Pager 측정 중 현재 날짜를 직접 다시 읽지 않는다. 월 증가뿐 아니라 시계 후퇴와 시작일 변경으로 마지막 페이지가 줄어드는 경계도 `MonthPagerStateTest`에서 확인한다.
- `rememberHistoryPagerState`는 가계부 탭을 열거나 월 시작일·마지막 페이지가 바뀌면 최신 기간에서 시작하고, 선택 페이지의 연·월을 `HistoryViewModel.setMonth`에 전달한다. 같은 기간에 목록이 갱신되거나 상세 화면에서 복귀할 때는 직접 탐색한 월을 유지한다.
- 외부 카테고리 필터는 `HistoryScreen`의 `LaunchedEffect(filterCategory)`에서 한 번 소비된다.
- 일반 거래 클릭은 상세 편집으로 이동한다. 롱클릭은 화면별 `TransactionQuickActionViewModel`의 수정/삭제 메뉴를 연다. 수정은 기존 `TransactionEditActivity`, 확인한 단건 삭제는 공용 `TransactionQuickActionService`가 처리한다. 기존 상세 dialog의 `HistoryIntent` 경로와 구분한다.
- `+` 버튼 또는 수정 진입은 `TransactionEditActivity`를 확인한다.
- 달력 날짜 클릭은 `BillingCycleCalendarView.onDateClick`을 통해 `HistoryScreen`으로 전달한다. `HistoryScreen`은 현재 유형/카테고리/카드/고정/정렬을 `TransactionDetailFilter`로 묶어 날짜 상세 Activity에 전달한다.
- 동기화 CTA, 권한 상태는 `MainViewModel.screenSyncUiState`를 통해 표시된다.

## 수정 시 확인

| 작업 | 먼저 볼 파일 | 함께 볼 파일 |
|---|---|---|
| 목록 카드 UI 변경 | `HistoryScreen.kt` | `core/ui/component/transaction/card/*` |
| 그룹 헤더 변경 | `HistoryScreen.kt` | `core/ui/component/transaction/header/*` |
| 달력 UI 변경 | `HistoryCalendar.kt` | `HistoryViewModel.kt` |
| 필터 UI 변경 | `HistoryFilter.kt` | `HistoryViewModel.kt` |
| 상세/삭제/메모 dialog 변경 | `HistoryDialogs.kt` | `HistoryViewModel.kt` |
| 롱클릭 수정/삭제 메뉴 | `feature/transactionactions/ui/TransactionQuickActionDialog.kt` | `TransactionQuickActionViewModel`, `TransactionQuickActionService`, `TransactionEditActivity` |

## 직접 정리와 검색

- 목록의 지출/수입 카드에 `onLongClick`을 전달한다. `TransactionTarget`에 유형과 실제 ID를 함께 보존하므로 동일 숫자 ID의 지출과 수입이 충돌하지 않는다.
- 내역의 중앙 모달에는 거래명·닫기 X와 선택·수정·삭제가 있다. 수정은 유형과 ID로 기존 상세 편집을 열고, 삭제는 거래명·금액이 있는 별도 확인 dialog를 거친다. 카테고리·고정·통계 제외 등 입력은 상세 편집에서 처리한다.
- 내역 검색은 전체 기간 지출과 수입을 모두 조회한다. 수입 전용 보기에서도 검색 결과를 표시하며 검색 종료 시 선택 월의 일반 목록으로 돌아간다. 유형·카드·카테고리·고정·SMS 제외가 적용되는 세부 경계는 `02-data-viewmodel.md`를 본다.
- 검색어가 있는 상태에서 결과가 비면 월별 수집 CTA 대신 검색 결과 없음 문구와 검색어/필터 변경 안내를 표시한다. 검색어가 없는 일반 목록의 빈 상태와 수집 CTA는 유지한다.
- 기존 미분류/카테고리 필터 뒤에서 롱클릭으로 직접 정리할 수 있다. `기타`를 오류나 미분류로 간주하는 새 검토 상태는 추가하지 않는다.
- 검증: 수입 전용 검색, 검색어 연속 변경/검색 종료, 검색 결과에서 편집 후 결과 유지/갱신, 메뉴 닫기, 삭제한 거래 재열기, 삭제 중 중복 동작 차단.

## 거래 다중 선택과 일괄 작업

- 월별·검색 목록과 달력 날짜의 거래에서 **길게 누르기 → 선택**으로 진입한다. 하단의 **전체 선택**은 현재 월·검색·날짜의 필터를 통과해 목록에 표시되는 거래만 체크한다. 스크롤 밖의 표시 대상도 포함한다. 이후 새로 들어오는 거래는 자동 추가하지 않는다. **선택 해제**는 선택 모드를 유지하며, 선택이 비면 일괄 작업과 더치페이를 비활성화한다.
- **일괄 작업** 하단 시트에는 선택 요약, 카테고리 변경, 고정 거래 설정·해제, 통계 반영 포함·제외, 구분선 아래 삭제가 있다. 항목별로 현재 값이 같을 때만 선택 표시를 한다. 서로 다르면 **혼합**을 표시하고 양쪽 값을 모두 선택할 수 있다. 시트를 닫으면 선택한 거래와 원장은 그대로 유지한다.
- 지출·수입은 숫자 ID가 같아도 다른 거래다. 같은 유형의 선택은 한 카테고리로 변경할 수 있다. 지출·수입·이체의 카테고리 유형을 섞으면 해당 메뉴에 이유를 표시한다. 고정 설정·해제는 고정 거래를 지원하는 행에, 통계 포함·제외는 지출·이체 행에 적용한다.
- 삭제와 수정 모두 작업 및 선택 건수를 확인한 뒤 적용한다. 선택 행 변경·숨김·삭제가 확인되면 다시 검토한다. DB는 확인한 전체 선택을 한 번에 반영하며, 연결된 거래를 보호하기 위해 적용할 수 없는 작업은 전체를 중단한다. 개별 거래의 금액·상호·메모 등은 기존 상세에서 편집한다.
- 선택에 정산할 수 없는 거래가 있으면 더치페이 버튼이 비활성화된다. 선택한 거래가 모두 정산 가능하면 선택 건수와 정산·환불 차감 후 합계를 표시한다. 목록 필터·검색·정렬 상태는 취소나 뒤로 가기 후에도 유지한다.

## 더치페이

- 월별·검색 목록 또는 달력의 날짜별 상세에서 거래를 길게 누르고 **선택**하면 해당 결제가 체크된다. 선택 도중에는 행 터치로 체크를 바꾸고 하단에서 건수·합계를 확인한다. 취소나 뒤로가기는 목록으로 돌아간다.
- **더치페이**는 각 결제의 ID·공유용 상호·금액을 복사해 연다. 기본은 나와 친구 1이며, 인원과 별명은 전체 결제에 적용된다. 인원을 바꾸면 바로 아래 **정산 후 내 지출**과 받을 금액을 갱신한다. **상세 설정**에서 별명·정산 금액·결제별 참여자를 바꾼다. 연결 환불을 차감한 잔여 금액이 있는 일반 지출만 정산할 수 있다.
- `feature/splitbill/model`은 참여자 목록 순서를 유지한 원 단위 분배, 중복 ID 제거, 총액·내 몫·받을 금액 및 메시지 생성을 담당한다. 부분 정산은 나누지 않은 금액과 내 분담액의 합계를 내 지출로 보여 준다. 이때 공유 문구는 정산 대상 합계와 정산 내 몫을 구분한다. 기본 공유 문구에는 송금액이 같으면 ‘각 10,000원’처럼 한 번만 적고 다르면 보내는 사람별 금액만 적는다. 원거래 금액은 그대로 유지한다. 카카오톡에 텍스트를 넘긴 뒤 사용자가 대화방을 고른다. 카카오톡이 열리지 않으면 복사 또는 Android 일반 공유를 선택한다.
- 월·검색 결과를 다시 읽을 때에는 공유를 보류한다. 정렬은 선택 ID 순서를 바꾸지 않는다. 목록에서 선택 건이 사라지거나 내용이 바뀌면 사용자에게 목록을 다시 확인하도록 안내한다.
- 카카오톡, 일반 공유, 복사를 누를 때마다 `SplitBillSourceCheck`가 선택된 ID의 최신 원거래·제외 규칙·연결 환불을 읽고 현재 목록과 대조한다. 다시 확인하는 동안 화면을 떠나거나 미리보기 금액을 바꾸면 이전 문구를 내보내지 않는다.
- 공유·복사는 가계부에 쓰지 않는다. 미리보기의 **내 가계부**에는 거래별 원결제와 내 지출을 나란히 표시한다. 정산 첫 화면에서 **가계부에 내 몫 반영 → 반영하기**를 선택하면 거래 전체를 다시 검증하고 한 번에 반영한다. 상단 **공유 미리보기**는 별도 경로이며 저장 버튼을 두지 않는다. 수입을 생성하지 않는다. 상세에서 개별 거래를 다시 정산하거나 취소할 수 있다. [저장과 집계](../../finance-data/03-extension-points.md#1n-정산-확정과-내-소비-반영)를 참고한다.

## 필터 기능 분리 (2026-09-08)

- `HistoryFilterSelection`은 시트 안의 9개 임시 선택 값을 하나로 묶는다. `copy`/`selectType`/`selectCategories`로 새 값을 만들며 적용 전에는 ViewModel 필터를 바꾸지 않는다.
- 유형 버튼을 다시 누르면 전체로 돌아간다. 전체 상태의 첫 세부 카테고리 선택은 해당 유형만 남기며, 이후 다른 유형 카테고리 선택은 기존 선택과 함께 유지한다. 전체 선택/초기화 시 이 규칙을 다시 시작한다.
- 카드/카테고리 전체 선택 시트는 `HistoryFilterPickers.kt`, 타일/칩/안내/요약 렌더링은 `HistoryFilterControls.kt`에 둔다. `FilterBottomSheet`는 조합, 임시 상태, 적용/닫기, 확장 스크롤과 코치마크를 담당한다.
- 달력(`HistoryCalendar`), 기간 헤더(`HistoryHeader`), 거래 대화상자(`HistoryDialogs`)는 이미 기능 경계가 있어 유지한다. 미사용 기존 `AddExpenseDialog`를 이번 작업에서 삭제하지 않는다.
- 검증: `HistoryFilterSelectionTest`의 유형 재선택·첫 카테고리 축소·다중 유형·카드/고정 유지·초기화 및 실제 시트 적용/닫기. 목록/달력 전환과 날짜 상세 필터 전달도 함께 확인한다.

## 금융 UI 정리 (2026-09-08)

- `PeriodSummaryCard`는 실제 월 기간과 순지출·수입을 표시한다. 두 금액을 나란히 놓을 수 없으면 세로로 전환한다. 320dp에서 글자를 200%로 키워도 `FittedText`가 양쪽 월 이동 버튼 사이에 월을 한 줄로 맞추며, 금액과 단위도 함께 표시한다. 다음 달 버튼은 연·월 순서로 활성 여부를 판단한다.
- `FilterTabRow`는 목록·달력·필터를 한 행에 둔다. 활성 필터는 선택한 단일 카테고리/카드 또는 조건 종류를 표시하며, 긴 이름은 말줄임한다. 필터 아이콘과 오른쪽 48dp X는 독립적이고, X만 초기화한다. 전체 필터 상태는 접근성 `stateDescription`으로 유지한다.
- 검색·추가·월 이동은 48dp 터치 영역을 사용한다. 필터 유형/선택 상태는 앱의 단일 강조색을 쓰며 장식 그라데이션과 안내 이모지는 제거한다.
- `BillingCycleCalendarView`는 헤더가 커지거나 화면이 작아도 날짜와 금액을 압축하지 않도록 본문을 세로 스크롤한다. 날짜 상세 콜백·유형·카테고리·고정 필터 전달과 합계 의미는 유지한다.
- `rememberCalendarToday`는 `ON_RESUME` 때 현재 날짜를 갱신하며 달력 날짜 생성의 `remember` 키에도 오늘을 포함한다. 프로세스를 유지한 채 다음 날 복귀해도 당일 클릭·금액 표시·무지출일이 전날 기준에 머물지 않는다. `CalendarDateRolloverTest`는 월/거래 입력을 유지하고 수명주기 복귀와 날짜만 바꾸어 이 경계를 검증한다.
- 일별 금액은 `CalendarAmountText`에서 실제 셀 너비와 글자 배율로 측정하여 부호·숫자·만/억 단위가 한 줄에 모두 들어오는 크기를 사용한다. 표시 금액 포맷과 정확한 원 단위 접근성 설명은 그대로 유지한다. `CalendarAmountLayoutTest`는 320dp·7열에서 1.5/2배 글자와 만/억/콤마 금액의 실제 레이아웃 및 접근성 설명을 검증한다.
- 확인 항목: 필터 적용 → 같은 필터 다시 열기 → 취소 시 선택 유지 → 전용 X 초기화, 목록/달력 전환 후 날짜 상세 진입, 큰 글자에서 월 금액/날짜/필터 버튼 접근, 밝은/어두운 화면의 지출 빨강·수입 라이트 파랑/다크 초록과 통계 제외 보조색.


## 가계부 목록 공간과 고정 도구 (2026-09-09)

- `HistoryTitleBar`에 검색/추가 48dp 버튼을 배치한다. 제목·기간·월 합계는 `HistoryScrollLayout`에서 목록 또는 달력의 위 방향 중첩 스크롤만큼 먼저 접히며, 자식 목록/달력이 맨 위에 도달한 뒤 아래로 당기면 펼쳐진다.
- 보기·필터 도구는 접히는 영역 밖에 남는다. 좁은 폭/큰 글자에서는 도구를 가로로 이동할 수 있고 초기화 X는 항상 오른쪽에 유지한다. 별도의 하단 필터 행은 없다.
- 월, 결제 시작일, 검색 진입/종료와 내역 탭 재클릭은 요약을 펼친다. 목록↔달력 전환은 접힌 높이를 유지한다. 기존 목록의 맨 위로 버튼도 목록 이동 완료 후 요약을 복원한다.
- 검색 모드에서는 요약 접힘과 월 페이징을 멈추고 검색 바를 고정한다. 달력에서 검색을 시작해도 거래 목록을 표시하며, 검색을 닫으면 선택한 보기 모드로 돌아간다. 월별 데이터/집계/필터/날짜 상세 전달은 바꾸지 않는다.
- `HistoryScrollInteractionTest`는 실제 `TransactionListView`와 `BillingCycleCalendarView`를 DB 없는 fixture에 연결해 제스처에 따른 요약 접힘/회복, 고정 도구 위치, 월·검색 전환, 320dp·1.5배 글자에서 도구 접근을 검증한다. 밝은 초기/접힘·어두운 큰 글자 PNG를 저장한다. `HistoryFilterInteractionTest`는 재편집·취소·전용 초기화 및 접근성 상태를 검증한다. 실행 결과와 실제 화면 검수는 통합 QA 기록에서 별도로 확인한다.
