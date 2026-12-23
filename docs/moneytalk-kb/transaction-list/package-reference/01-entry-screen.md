---
type: package-reference
title: Transaction List entry screen
description: 날짜별 거래 상세 목록 화면의 사용자 진입 경로와 Activity extra 계약을 정리한다.
tags: [moneytalk, transaction-list, entry, activity]
resource: app/src/main/java/com/sanha/moneytalk/feature/transactionlist/ui/TransactionDetailListActivity.kt
timestamp: 2026-09-07T00:00:00+09:00
status: draft
---

# Transaction List entry screen

## 진입 흐름

```text
History calendar/day surface
-> HistoryScreen.onDateClick
-> TransactionDetailListActivity.open(context, date, filter)
-> TransactionDetailListActivity
-> TransactionDetailListScreen
-> TransactionDetailListViewModel(savedStateHandle)
```

Transaction Detail List는 하단 탭 route가 아니라 날짜별 거래를 보여주는 별도 Activity다.
달력 진입은 날짜 `yyyy-MM-dd` 문자열과 현재 내역 필터를 함께 전달한다. 기존 `open(context, date)`와 날짜 extra만 있는 intent는 필터 없는 기본 동작을 유지한다.

잠금 중 전면 소비 알림의 묶음에서 앱을 열면 `spendingIntent(context, ids)`로 결제 ID 배열만 전달한다. 날짜를 넘긴 경우에도 해당 묶음의 거래만 표시한다. 단건은 거래 상세로 바로 이동한다.

전면 창의 ‘내역 보기’ 또는 묶음 각 행의 누적 정보를 누르면 홈에서 거래 목록을 연다. `SpendingHistoryFilter.arguments(alert)`에 카테고리 또는 가게명, 조회 기간, 고정지출 제외 여부를 담고 이번 달 집계에 실제 포함된 거래 ID와 함께 목록에 전달한다. 목록은 이 조건으로 거래를 다시 확인한다. 알림 수신 금액 하한은 집계와 목록 조회에 적용하지 않는다. 결제 날짜가 여러 날에 걸칠 수 있어 각 행에 날짜와 시각을 함께 표시한다.

## Activity 계약

| 항목 | 현재 값 | 사용 위치 | 변경 시 같이 볼 파일 |
|---|---|---|---|
| `EXTRA_DATE` | `extra_date` | `TransactionDetailListActivity.open`, `TransactionDetailListViewModel` | History 날짜 클릭부, 날짜 포맷 문구 |
| `date` 형식 | `yyyy-MM-dd` | `SimpleDateFormat("yyyy-MM-dd", Locale.KOREA)` | 날짜 파싱, title 표시, empty state |
| 필터 여부 | `extra_filter_enabled` Boolean | `TransactionDetailFilter.fromSavedStateHandle` | 누락/false이면 기존 날짜 단독 진입 |
| 정렬/고정 조건 | `extra_sort_order`, `extra_fixed_filter` String | enum name 복원, 미지원 값은 기본값 | History 정렬/고정 필터 |
| 거래 유형 | `extra_show_expenses`, `extra_show_incomes`, `extra_show_transfers` Boolean | 유형별 표시, 누락 시 true | History 필터 |
| 카테고리/카드 | `extra_expense_categories`, `extra_income_categories`, `extra_transfer_categories`, `extra_card_names` String ArrayList | 선택 집합 복원, 누락 시 전체 | History 필터 |

## Activity 책임

| 파일 | 책임 |
|---|---|
| `TransactionDetailListActivity.kt` | `open(context, date, filter = null)` helper, primitive extra 작성, theme 및 finish 연결 |
| `TransactionDetailListViewModel.kt` | SavedStateHandle에서 날짜와 선택 필터를 복원하고 하루 범위의 지출/수입에 적용한다. |
| `TransactionDetailListScreen.kt` | 날짜 title과 거래 카드 목록을 표시하고 카드 클릭 시 거래 편집으로 이동한다. |

## 수정 기준

1. 날짜 외 조건을 추가하면 Activity extra, ViewModel state, 화면 title/empty 문구를 동시에 갱신한다.
2. date 포맷을 바꾸면 `parseDateAndLoad()`와 `loadTransactions()`의 `SimpleDateFormat`을 같이 바꾼다.
3. 지출/수입 카드 클릭은 `TransactionEditActivity.open(context, expenseId = ...)` 또는 `incomeId = ...` 계약을 따른다.
4. Activity 진입점이 바뀌면 [../../02-screen-entry-paths.md](../../02-screen-entry-paths.md)와 [../../screen-requirements/01-screen-requirements-index.md](../../screen-requirements/01-screen-requirements-index.md)를 갱신한다.
