---
type: feature
title: Backup Restore 기능
description: 로컬 export/import, Google Drive 백업/복원, 전체 데이터 삭제 흐름을 설명한다.
tags: [moneytalk, backup, restore, google-drive, feature]
resource: app/src/main/java/com/sanha/moneytalk/core/util/DataBackupManager.kt
timestamp: 2026-07-08T00:00:00+09:00
status: draft
---

# Backup Restore 기능

> 상태: draft
> 기준: 2026-07-08 현재 `DataBackupManager`, `SettingsDataDialogs`, `SettingsViewModel`, `GoogleDriveHelper` 확인

Backup Restore 기능은 앱 데이터를 JSON/CSV로 내보내거나 가져오고, Google Drive에 백업 파일을 저장/복원/삭제하는 흐름이다.

## 환불 연결의 호환성

`IncomeBackup`의 선택 필드 `refundExpenseSmsId`는 원결제의 `smsId`를 보존한다. 이전 백업에는 필드가 없으므로 미연결로 읽는다. 행 번호가 달라져도 같은 결제 키로 다시 검증하며 원결제가 없거나 초과 환불이면 차감하지 않는다. 기존 백업 형식 번호와 계정·복원 흐름은 유지한다.

복원 직후 중복 정리도 원결제의 환불 연결을 보존한다. 표준 문자 키가 서로 다른 두 결제나 환불은 같은 시각·금액·본문이라는 이유만으로 제거하지 않는다. 재전달 여부를 확인하고 명백히 같은 출처만 정리한다. 금융사별 원문 중복과 연결된 결제의 회귀 조건은 [문자 수집 계약](../sms-parsing/06-ingestion-contract.md)을 참조한다.

`IncomeBackup.refundReviewDismissed`는 연결 전 환불의 확인 제외 상태다. 키가 없는 이전 JSON은 false로 읽는다. 환불 외 수입이나 원결제 연결이 있는 행에는 이 값을 적용하지 않는다. 분석의 환불 반영 체크는 기기 설정이므로 거래별 상태와 분리한다.

## 내 계좌 이체의 호환성

JSON 백업에서 양쪽 거래가 포함된 경우에만 `ExpenseBackup`에 입금 문자 키 `transferPeerSmsId`와 거절한 조합의 `dismissedTransferKeys`를 기록한다. 이전 형식은 두 필드 없이 읽는다. `OwnTransferService.restoreTransactions`는 행 번호 대신 원본 문자 키로 양쪽을 찾고 금액·시간·종류·환불 연결을 다시 확인한다. 한쪽만 있는 백업이나 충돌하는 조합에서 임의로 새 연결을 만들지 않는다. 부분 덮어쓰기 때 기존의 유효한 연결을 보존한다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| [01-feature-flow.md](01-feature-flow.md) | export/import/Drive 흐름을 설명한다. | 백업, 복원, Drive 작업 |
| [change-log.md](change-log.md) | Backup Restore KB 변경 로그다. | 문서 변경 이유 확인 |
| [../settings/README.md](../settings/README.md) | 설정 화면 KB다. | UI dialog와 action 연결 확인 |
| [../finance-data/README.md](../finance-data/README.md) | DB/Entity KB다. | 백업 대상 entity 변경 |

## 핵심 파일

| 파일 | 역할 |
|---|---|
| `core/util/DataBackupManager.kt` | backup data model, export/import 변환 |
| `core/util/GoogleDriveHelper.kt` | Drive 파일 업로드/다운로드/삭제 |
| `feature/settings/ui/SettingsDataDialogs.kt` | export/import/Drive dialog UI |
| `feature/settings/ui/SettingsViewModel.kt` | backup orchestration, restoreData, deleteAllData |
| `core/database/AppDatabase.kt` | 백업 대상 DAO/entity 확인 |
