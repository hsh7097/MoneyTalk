---
type: domain
title: Transaction List 도메인
description: 조건 기반 거래 상세 목록 화면의 entry, 데이터 로딩, 거래 수정 진입을 설명한다.
tags: [moneytalk, transaction-list, domain, compose]
resource: app/src/main/java/com/sanha/moneytalk/feature/transactionlist/
timestamp: 2026-07-09T01:55:05+09:00
status: draft
---

# Transaction List 도메인

> 상태: draft
> 기준: 2026-07-09 현재 `feature/transactionlist/ui/**` 및 실기기 진입 확인

Transaction List는 달력에서 선택한 날짜의 거래와 환불을 보여준다. 수입 필터에서 환불을 제외하고, 연결 환불은 원결제의 지출 카테고리·카드·고정 여부를 따른다. 미연결 환불은 지출 표시가 켜져 있고 카드·카테고리 지정과 고정 전용 조건이 없을 때 표시한다. 환불을 누르면 해당 날짜의 `TransactionReviewSheet`로 이동한다.

홈과 공통 거래 카드의 통계 제외 금액은 테마별 `onSurfaceVariant`를 불투명하게 표시한다. 제외 상태는 별도 태그와 배경으로 식별한다. `TransactionSemanticColorsTest`에서 밝은 테마와 어두운 테마의 실제 금액 텍스트 색상과 제외 카드 대비를 점검한다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| 이 문서 | 화면 entry, 핵심 파일, 수정 시 주의점을 정리한다. | 거래 목록 상세 화면 작업 |
| [package-reference/README.md](package-reference/README.md) | entry/data/rendering/checklist로 나눈 세부 개발 문서 인덱스다. | Transaction Detail List를 실제 수정하기 전 |
| [change-log.md](change-log.md) | KB 변경 로그다. | 문서 변경 이유 확인 |
| [../transaction-edit/README.md](../transaction-edit/README.md) | 거래 수정 화면 KB다. | 목록에서 거래 수정으로 이동할 때 |

## 핵심 파일

| 파일 | 역할 |
|---|---|
| `TransactionDetailListActivity.kt` | 목록 상세 Activity entry와 intent extra |
| `TransactionDetailListScreen.kt` | 거래 목록 렌더링과 empty/loading/error UI |
| `TransactionDetailListViewModel.kt` | 날짜별 조회, 전달된 필터 복원, refresh 후 같은 조건으로 재조회 |
| `TransactionDetailFilter.kt` | 달력 필터 값과 primitive intent extra 복원 계약 |
| `TransactionDetailListFilters.kt` | 표시 대상 필터링과 지출/수입 통합 정렬 |

묶은 내 계좌 이체는 두 건 모두 이체 표시와 내계좌이체 분류 필터를 따른다. 출금은 지출 전용 필터, 입금은 수입 전용 필터에서 숨긴다.

## 작업 판단

- 조건 추가는 Activity extra, ViewModel query, Screen 표시 문구를 같이 본다.
- 카드 숨김 필터는 `CardVisibilityFilter`와 [filtering/README.md](../filtering/README.md)를 같이 본다.
- 거래 카드 클릭은 지출/수입 모두 `TransactionEditActivity.open(...)`으로 이동한다.
  수입 카드는 `incomeId`, 지출 카드는 `expenseId`를 전달하므로 [transaction-edit/README.md](../transaction-edit/README.md)와 intent extra 계약을 같이 본다.
