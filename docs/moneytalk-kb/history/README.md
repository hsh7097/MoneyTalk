---
type: domain
title: History 도메인
description: MoneyTalk 내역 화면 작업의 진입점, 필수 문서, 기준 패키지를 안내한다.
tags: [moneytalk, history, domain, compose]
resource: app/src/main/java/com/sanha/moneytalk/feature/history/
timestamp: 2026-07-03T16:30:00+09:00
status: draft
---

# History 도메인

> 상태: draft
> 기준: 2026-07-03 현재 `feature/history` 소스 확인

History는 내역 탭의 목록/달력/필터/상세 다이얼로그와 거래 수정 진입을 담당한다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| [00-structure-map.md](00-structure-map.md) | History 폴더, 핵심 파일, AI 참조 순서를 정리한다. | 변경 파일이 History 내부 어느 책임인지 판단할 때 본다. |
| [package-reference/README.md](package-reference/README.md) | 세부 개발 문서 인덱스다. | entry/data/rendering/checklist 중 어떤 문서로 내려갈지 고를 때 본다. |
| [package-reference/01-entry-screen.md](package-reference/01-entry-screen.md) | NavGraph, HistoryScreen 진입, 외부 filterCategory 흐름을 설명한다. | 화면 진입, route argument, 권한/동기화 상태 표시를 볼 때 본다. |
| [package-reference/02-data-viewmodel.md](package-reference/02-data-viewmodel.md) | HistoryViewModel, Repository, page cache, 필터 state를 설명한다. | 데이터 로딩, 필터, 정렬, 월별 cache 문제를 볼 때 본다. |
| [package-reference/03-rendering-action.md](package-reference/03-rendering-action.md) | HistoryScreen, Calendar, Filter, Dialog, 거래 카드 action을 설명한다. | 렌더링, 클릭/액션, navigation 문제를 볼 때 본다. |
| [package-reference/04-files-checklist.md](package-reference/04-files-checklist.md) | 수정 전후 확인할 파일과 검증 질문이다. | 리뷰 전 누락된 주변 파일을 점검할 때 본다. |
| [05-file-inventory.md](05-file-inventory.md) | History 전체 파일 역할 인덱스다. | 파일 후보가 애매할 때 본다. |
| [change-log.md](change-log.md) | History KB 변경 로그다. | 문서가 왜 바뀌었는지 확인할 때 본다. |

## 기준 패키지

- `app/src/main/java/com/sanha/moneytalk/feature/history/ui/`

## 핵심 흐름

1. `navigation/NavGraph.kt`의 `Screen.History.route`
2. `HistoryScreen`
3. `HistoryViewModel`
4. `ExpenseRepository`, `IncomeRepository`, `OwnedCardRepository`, `SettingsDataStore`
5. `HistoryPageData`, `TransactionListItem`
6. `HistoryCalendar`, `HistoryFilter`, `HistoryDialogs`, `HistoryHeader`
7. 일반 거래는 `TransactionEditActivity` 또는 거래 상세 다이얼로그, 환불 행은 `TransactionReviewSheet`

## 금액과 검색

- `HistoryViewModel.buildPage`에서 월·검색 공통으로 표시 카드, 제외 키워드, 거래 유형, 분류와 고정 상태를 적용한다. 순지출은 원결제에 연결한 금액만 환불일에 차감한다. 부분 환불을 포함해 원결제 행에는 전체 기간 반환 상태를 표시한다.
- `LedgerSearchTerm`은 원 단위 숫자, 천 단위 쉼표와 발신번호 별칭을 처리한다. 국가코드가 붙었던 기존 카카오뱅크·국민은행·국민카드 행도 조회한다. 환불 차감액이 결제를 넘는 날짜나 검색 결과에는 음수 순지출을 표시한다. 검색어의 `%`와 `_`는 일반 문자다. 가게 검색에서 원결제에 연결한 환불도 보이며 지출과 수입의 동일한 행 번호는 충돌하지 않는다.
- 검색 비어 있음, 필터 적용, 결과 없음은 별도로 표시한다. 빈 검색 결과에는 월 수집 버튼을 붙이지 않는다.

- `내 계좌 이체` 검색과 이체 필터에서 묶은 출금·입금 원본을 함께 찾는다. 양쪽 행의 기존 분류는 보존하며 표시에는 내 계좌 이체와 통계 제외를 쓴다. 날짜순·금액순·사용처순, 달력과 날짜 상세에서 같은 집계 규칙을 쓴다. 필터 결과가 비면 금액순 헤더도 숨긴다.

## 작업 판단

- 화면 진입/route argument 문제면 `package-reference/01-entry-screen.md`를 본다.
- 필터, 정렬, page cache, 데이터 로딩 문제면 `package-reference/02-data-viewmodel.md`를 본다.
- 목록/달력/다이얼로그/거래 카드 액션 문제면 `package-reference/03-rendering-action.md`를 본다.
- 수정 전 빠른 파일 점검은 `package-reference/04-files-checklist.md`와 `05-file-inventory.md`를 본다.
