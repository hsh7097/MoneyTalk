---
type: log
title: History KB Change Log
description: History 도메인 KB 변경 상세 이력을 기록한다.
tags: [moneytalk, history, changelog]
resource: docs/moneytalk-kb/history/
timestamp: 2026-09-08T00:00:00+09:00
status: draft
---

# History Change Log

## 2026-12-19 - 가계부 진입 시 현재 정산 기간 선택

- 월 시작일을 변경하거나 새 기간에 가계부를 열면 오늘이 속한 기간을 선택한다. 탭에서 복원한 과거 페이지가 새 선택을 덮어쓰던 경로를 제거했다.
- `MonthPagerStateTest`에 연말 기간 전환·수동 탐색·복귀를, `HistorySearchViewModelTest`에 시작 시각 직전과 정각의 거래 구분을 추가했다.

## 2026-09-14 - 월 Pager 페이지 수 일관성

- 홈·카테고리 상세와 함께 실효 월을 Compose state로 관찰하고 페이지 수를 계산하도록 변경했다. 관찰 불가능한 시계 변화가 캐시와 측정에 서로 다른 페이지 수를 주는 충돌 경로를 제거한다.
- `MonthPagerStateTest`는 실제 Pager에 공용 helper를 연결해 월 증가 후 복귀, 시계 후퇴, 시작일 설정으로 페이지 수가 줄거나 늘어나는 경계를 검증한다.

## 2026-09-14 - 다음 날 복귀 시 달력 날짜 갱신

- 월/시작일만 사용하던 달력 캐시 키에 오늘 날짜를 포함하고 `ON_RESUME`에서 날짜를 갱신한다. 당일 거래가 있어도 전날의 미래일 판정으로 금액과 날짜 상세가 숨겨지는 기존 문제를 수정했다.
- `CalendarDateRolloverTest`는 같은 월과 같은 거래 입력에서 14일→15일→16일 복귀를 재현하여 지출·수입 표시, 날짜 상세 클릭, 무지출일 합계를 확인한다. API 36 에뮬레이터에서 통과했으며 기존 큰 글자 금액 레이아웃 2개도 통과했다.

## 2026-09-08 - 단건 정리와 수입 검색

- 롱클릭의 화면별 ViewModel → 공용 단건 수정/삭제 서비스 연결, 기존 상세 편집과의 책임을 rendering/data 문서에 반영했다.
- 지출/수입 전체 기간 검색, 수입 필터·합계, 취소된 검색의 페이지 덮어쓰기 방지 경계를 기록했다.
- 수입/이체의 기존 합계 정의 차이는 제품 검토의 별도 후속으로 연결했다. 최종 빌드·저장/화면 테스트 결과는 통합 로그 확인 후 기록한다.

## 2026-09-07 - 달력 날짜 상세 필터 유지

- 근거: 실기기 1.0.3에서 선택 카드의 달력 합계와 날짜 상세 거래 범위가 다른 현상 재현.
- 변경: 달력은 날짜 callback을 전달하고 HistoryScreen이 현재 필터를 날짜 상세 Activity로 함께 전달한다. 원본 거래는 변경하지 않는다.
- 관련: `package-reference/03-rendering-action.md`, `../transaction-list/**`, `../filtering/02-filter-surfaces.md`
- 검증: `TransactionDetailListFiltersTest` 추가. 통합 빌드 및 실기기에서 선택 카드/카테고리/유형/고정 필터 후 날짜 진입 재확인이 필요하다.

## 2026-07-03

- 기준: 현재 `feature/history/ui` 소스 확인
- 변경 근거: MoneyTalk KB 초기 생성
- 갱신한 KB:
  - `README.md`
  - `00-structure-map.md`
  - `05-file-inventory.md`
  - `package-reference/*`
- 다음 검증:
  - 신규 필터 조건 추가 작업에서 `HistoryFilter.kt`와 `HistoryViewModel.kt`를 정확히 찾는지 확인

## 2026-09-08 - 화면 상태와 목록/필터 기능 책임 분리

- `HistoryViewModel`에서 상태/Intent/목록 계약과 목록 mapper를 분리했다. 월 캐시와 조회 Job은 기존 ViewModel에 유지했다.
- 필터 임시 선택을 불변 `HistoryFilterSelection`으로 묶고, 선택 규칙과 타일/칩/전체 목록 시트의 파일을 분리했다.
- 기존 렌더링/정렬/통계 제외/달력 상세 조건을 유지하며 JVM 선택 상태 테스트와 Android 목록 mapper 회귀 테스트를 추가했다.
