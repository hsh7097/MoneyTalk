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
- 미분류 거래의 자동 이체 분류는 정산한 지출의 유형과 내 몫을 보존하며, 이체로 판별한 상호는 원격 분류에서 제외한다.
- 결제 원금과 문자 대조는 `amount`, 지출 합계는 `spendingAmount`를 사용한다. [내 몫 반영과 취소](03-extension-points.md#1n-정산-확정과-내-소비-반영)에서 부분 정산, 저장과 복원 조건을 확인한다.

## 이전 형식의 보존

- `MIGRATION_8_9`의 `refundExpenseSmsId`와 `MIGRATION_10_11`의 `refundReviewDismissed`는 DB·JSON 호환용으로 유지한다. 스키마는 v12다. 행 삭제나 소득 전환은 하지 않는다.
- `IncomeEntity.isArchivedIncome`은 이전 환불 유형, 원결제 참조, 검토 제외 중 하나라도 있는 행을 걸러낸다. `IncomeDao`의 일반 조회·분류·통계·이체 후보도 같은 조건을 적용한다. JSON 내보내기에서만 `getIncomesForBackup`으로 원본을 포함한다.
- 연결·검토·차감은 실행하지 않는다. 과거 연결 대상은 자동 중복 정리와 재수집 대체에서 보호한다. 12만 원 중 9만 원을 3명이 정산한 기록은 내 몫 3만 원과 미정산 3만 원을 더해 지출 6만 원이다. 검증은 `ArchivedIncomeCompatibilityTest`에서 한다.

## 내 계좌 이체와 Room v10

- `MIGRATION_9_10`은 지출과 수입에 상대방 `smsId`를 참조하는 `transferPeerSmsId`와 고유 인덱스를 추가한다. 기존 행은 모두 미연결이다. `dismissed_transfers`는 사용자가 거절한 두 문자 키 조합만 보관한다.
- `core/transfer/OwnTransferMatcher`는 [문자 시각 기준](../project-context/02-threshold-registry.md)에 따라 후보를 계산한다. `OwnTransferService`는 수동 확인 시 두 행을 다시 읽고 하나의 DB 트랜잭션에서 묶거나 해제한다. 먼저 처리한 조합을 다른 쌍에 재사용할 수 없다.
- 양쪽 원본과 사용자가 선택한 수동 제외 설정은 유지한다. 묶은 지출은 `isIncludedInExpenseStats()`와 `isIncludedInTransferIncomeStats()`에서, 입금은 `isEarnedIncome`에서 제외한다. 한쪽을 삭제하면 외래 키가 상대방의 연결만 비운다. 금액·거래 일시·유형·이체 방향 변경도 양쪽을 해제한다.
- 검증은 `OwnTransferMatcherTest`, `OwnTransferInstrumentedTest`, `OwnTransferInteractionTest`에서 시간 경계, 중복 후보, 동시 처리, 집계·검색, 수정·삭제, 과거 행 제외, 백업 복원, 큰 글자 조작을 다룬다.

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
