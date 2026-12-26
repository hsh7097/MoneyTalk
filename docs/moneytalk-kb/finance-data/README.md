---
type: module
title: Finance Data 서브모듈
description: MoneyTalk 금융 데이터, Room DB, DAO, Repository 작업의 진입점이다.
tags: [moneytalk, finance-data, room, repository]
resource: app/src/main/java/com/sanha/moneytalk/core/database/
timestamp: 2026-07-03T16:30:00+09:00
status: draft
---

# Finance Data 서브모듈

> 상태: draft
> 기준: 2026-07-03 현재 `core/database`와 `feature/home/data` 소스 확인

Finance Data는 지출/수입/예산/카테고리/거래처/크레딧 등 앱의 주요 금융 데이터를 저장하고 조회하는 영역이다.

## 1/N 정산과 Room v12

- `MIGRATION_11_12`는 지출에 선택적인 정산 대상액·내 몫·인원 열을 추가한다. 기존 거래의 원금과 지출은 그대로다.
- 결제 원금과 문자 대조는 `amount`, 지출 합계는 `spendingAmount`를 사용한다. [내 몫 반영과 취소](03-extension-points.md#1n-정산-확정과-내-소비-반영)에서 부분 정산, 환불일 조정, 저장과 복원 조건을 확인한다.

## 환불 확인 제외와 Room v11

- `MIGRATION_10_11`은 `incomes.refundReviewDismissed`를 기본값 0인 정수 열로 추가한다. 기존 거래 키, 원금, 메모, 연결과 이체는 유지한다. `DatabaseModule`에 이전 버전부터 순서대로 등록한다.
- `RefundLinkService.setReviewDismissed`는 거래를 다시 읽고 화면에 있던 행과 같은지 확인한다. 확정 환불 중 원결제와 이체 연결이 없는 행만 제외·복원할 수 있다. 제외한 환불을 연결하려면 먼저 복원한다. 중복 수신, 보류·거절 안내, 이미 처리한 행으로 기존 연결을 바꾸지 않는다.
- `RefundLedger.reviewCount`에는 확인 대기만 센다. `dismissedCount`는 복원할 수 있는 건수다. 확인 제외는 소득이나 순지출을 바꾸지 않는다. 문자 재수집, 중복 정리, 메모 변경 때도 확인 상태를 보존한다. 분석의 결제액 비교 설정은 [분석 화면](../chat/05-system-contract.md)에만 적용한다.

## 환불과 Room v9

- `MIGRATION_8_9`은 `incomes.refundExpenseSmsId`와 인덱스를 추가한다. 기존 행의 연결은 `NULL`로 유지한다. 원결제는 `expenses.smsId`로 식별하며 앱 알림이 문자로 바뀌면 같은 트랜잭션에서 연결 키도 바꾼다.
- `RefundPurchaseMatcher`는 사용처 전체 이름을 비교한다. 공백·대소문자·법인 표기와 확인된 쿠팡 결제명만 통일한다. 쿠팡이츠, 지점명, 공통 접두어나 문자 본문의 단순 포함은 일치로 보지 않는다. 금융사 또는 카드 끝자리가 양쪽에서 확인되고 다르면 제외한다. 상호를 찾지 못하면 사용자가 원결제 상호를 입력해야 한다. 입력값으로 저장된 출처를 덮어쓰지 않는다.
- `RefundLinkService`는 확정 환불 시점까지의 같은 사용처 결제 중 누적 환불을 뺀 잔액이 충분한 후보만 보여준다. 잔액이 환불액과 같은 결제를 먼저, 이어 최신순으로 제시한다. 저장 직전 한 트랜잭션에서 두 행과 조건을 다시 검사한다. 여러 달에 걸친 부분 환불 합계도 원금을 넘을 수 없다. 새 조건만으로 이미 확인한 연결을 해제하지 않는다.
- `type = 환불`은 일반 수입과 입금 합계에서 제외한다. `RefundLedger.adjustments()`는 차트·통계 전용이다. 음수 조정 행을 거래 테이블에 저장하거나 편집 대상으로 사용하지 않는다. 원결제를 지워도 환불 자체는 보존하고 다시 확인하도록 한다.
- 재수집 시 `IncomeDao.reconcileIngested`가 최신 메모와 연결/해제 상태를 확인한다. `VisibleTransactions`가 키워드와 보유 카드 제외 기준을 원결제에도 적용한다.

## 내 계좌 이체와 Room v10

- `MIGRATION_9_10`은 지출과 수입에 상대방 `smsId`를 참조하는 `transferPeerSmsId`와 고유 인덱스를 추가한다. 기존 행은 모두 미연결이다. `dismissed_transfers`는 사용자가 거절한 두 문자 키 조합만 보관한다.
- `core/transfer/OwnTransferMatcher`는 [문자 시각 기준](../project-context/02-threshold-registry.md)에 따라 후보를 계산한다. `OwnTransferService`는 수동 확인 시 두 행과 환불 연결을 다시 읽고 하나의 DB 트랜잭션에서 묶거나 해제한다. 먼저 처리한 조합을 다른 쌍에 재사용할 수 없다.
- 양쪽 원본과 사용자가 선택한 수동 제외 설정은 유지한다. 묶은 지출은 `isIncludedInExpenseStats()`와 `isIncludedInTransferIncomeStats()`에서, 입금은 `isEarnedIncome`에서 제외한다. 한쪽을 삭제하면 외래 키가 상대방의 연결만 비운다. 금액·거래 일시·유형·이체 방향 변경도 양쪽을 해제한다.
- 검증은 `OwnTransferMatcherTest`, `OwnTransferInstrumentedTest`, `OwnTransferInteractionTest`에서 시간 경계, 중복 후보, 동시 처리, 집계·검색, 수정·삭제, 환불 충돌, 백업 복원, 큰 글자 조작을 다룬다.

## 고정지출 추천의 저장 범위

기존 거래는 선택한 ID의 `is_fixed`만 변경한다. 고정지출 추천 동의, 숨김, 검토 예약·결과, 자동 문구는 `SettingsDataStore.recurring`에서 별도 관리한다. 장부 초기화 시 함께 지우며 Room 스키마와 버전을 변경하지 않는다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| [00-structure-map.md](00-structure-map.md) | DB, DAO, Repository 파일 구조를 정리한다. | 데이터 변경 파일을 분류할 때 본다. |
| [01-purpose-architecture.md](01-purpose-architecture.md) | Room DB와 repository 책임을 설명한다. | schema 또는 repository 책임 변경 전 본다. |
| [02-how-to-use.md](02-how-to-use.md) | 작업 유형별 참조 순서를 안내한다. | DB/DAO/Repository 수정 전 본다. |
| [03-extension-points.md](03-extension-points.md) | entity/DAO/repository 확장 지점을 정리한다. | 신규 데이터 필드나 저장소 추가 시 본다. |
| [04-files-checklist.md](04-files-checklist.md) | 수정 전후 체크리스트다. | migration, DI, refresh 누락 점검 시 본다. |
| [05-file-inventory.md](05-file-inventory.md) | 전체 파일 역할 인덱스다. | 파일 후보가 애매할 때 본다. |
| [change-log.md](change-log.md) | 서브모듈 KB 변경 로그다. | 문서 변경 이유를 확인할 때 본다. |

## 기준 패키지

- `app/src/main/java/com/sanha/moneytalk/core/database/`
- `app/src/main/java/com/sanha/moneytalk/feature/home/data/`
- `app/src/main/java/com/sanha/moneytalk/core/di/DatabaseModule.kt`
- `app/src/main/java/com/sanha/moneytalk/core/di/RepositoryModule.kt`
