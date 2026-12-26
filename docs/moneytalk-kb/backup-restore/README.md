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

## 이전 거래의 호환성

JSON은 이전 수입 행과 `refundExpenseSmsId`, `refundReviewDismissed`를 그대로 보관한다. 선택 필드가 없으면 각각 null, false로 읽는다. 복원 후에도 [보존 전용 행](../finance-data/README.md#이전-형식의-보존)은 가계부·집계·이체 후보·CSV에서 제외한다. 과거 연결·검토·차감은 재개하지 않는다. 이전 원금과 정산 기록은 분리해 복원한다.

자동 중복 정리에서 보존 참조가 있는 원결제를 삭제하지 않는다. 문자별 구분은 [문자 수집 계약](../sms-parsing/06-ingestion-contract.md)을 참조한다.

## 내 계좌 이체의 호환성

JSON 백업에서 양쪽 거래가 포함된 경우에만 `ExpenseBackup`에 입금 문자 키 `transferPeerSmsId`와 거절한 조합의 `dismissedTransferKeys`를 기록한다. 이전 형식은 두 필드 없이 읽는다. `OwnTransferService.restoreTransactions`는 행 번호 대신 원본 문자 키로 양쪽을 찾고 금액·시간·종류·통계 대상 여부을 다시 확인한다. 한쪽만 있는 백업이나 충돌하는 조합에서 임의로 새 연결을 만들지 않는다. 부분 덮어쓰기 때 기존의 유효한 연결을 보존한다.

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
