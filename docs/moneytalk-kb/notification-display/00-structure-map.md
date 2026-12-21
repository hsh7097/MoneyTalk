---
type: structure-map
title: Notification Display 구조 지도
description: MoneyTalk 자체 거래 알림 표시 관련 파일과 책임 경계를 정리한다.
tags: [moneytalk, notification, display, structure-map]
resource: app/src/main/java/com/sanha/moneytalk/core/notification/SmsNotificationManager.kt
timestamp: 2026-07-09T02:02:36+09:00
status: draft
---

# Notification Display 구조 지도

```text
MoneyTalkApplication
-> SmsNotificationManager.createNotificationChannel()

SmsReceiver / NotificationTransactionService / MmsContentObserver / RcsContentObserver
-> SmsInstantProcessor
-> ExpenseEntity or IncomeEntity 저장
-> SettingsDataStore notification toggle 확인
-> CardVisibilityFilter / 중복 치환 조건 확인
-> SmsNotificationManager.show*Notification()
-> 홈 진입·복귀 시 거래 채널만 정리하고 전면 알림 미확인 건은 따로 복구
```

## 파일 책임

| 파일 | 분류 | 책임 |
|---|---|---|
| `core/notification/SmsNotificationManager.kt` | display manager | 채널 생성, 지출/수입 알림 생성, active transaction notification 정리 |
| `core/notification/TransactionNotificationIntents.kt` | intent factory | 본문 편집과 삭제/통계 제외 액션의 타입·Long ID별 식별, 액션 URI 검증 |
| `core/notification/TransactionNotificationActionReceiver.kt` | private action receiver | 삭제/통계 제외 액션을 기존 단건 서비스와 알림 단건 취소에 연결 |
| `core/sms/SmsInstantProcessor.kt` | decision point | 저장 성공 여부, 설정 toggle, 제외 카드, 중복 치환에 따라 알림 표시 호출 |
| `MoneyTalkApplication.kt` | app startup | 앱 시작 시 알림 채널 생성 |
| `MainActivity.kt` | app foreground | 앱 진입 시 상단 거래 알림 정리, 미확인 전면 알림 복구 |
| `feature/spendingalert/SpendingTallyText.kt` | 월 누적 문구 | 단건·묶음·미리 보기와 지난달 비교에 횟수·금액 표시 선택 반영 |
| `feature/spendingalert/SpendingAlertActivity.kt` | 전면 소비 알림 | 별도 태스크에서 결제 내역을 표시하고 수신 전화 화면이 위에 뜨면 기존 화면을 유지 |
| `feature/spendingalert/SpendingCallGuard.kt` | 통화 우선 처리 | 오디오 모드와 선택적 통화 알림으로 새 결제 표시를 보류하고 마지막 통화 종료 후 대기 건 재검사 |
| `feature/spendingalert/SpendingUnlockService.kt` | foreground service | 잠금·통화 중 전면 알림 대기 안내, 표시 가능·건너뛰기 시 종료 |
| `feature/transactionedit/ui/TransactionEditActivity.kt` | expense notification | 상단 알림으로 연 지출 ID의 전면 알림만 정리 |
| `feature/settings/ui/SettingsScreen.kt` | user setting | 거래 알림 toggle과 알림 접근 권한 row 표시 |
| `feature/settings/ui/SettingsViewModel.kt` | setting state | 거래 알림 enabled 상태 저장, notification listener 상태 로드 |
| `core/util/CardVisibilityFilter.kt` | filter | 제외 카드 거래의 지출 알림 표시 차단 |

## 책임 경계

| 책임 | 담당 KB |
|---|---|
| 외부 알림을 읽고 거래 후보를 찾음 | [../notification-ingestion/README.md](../notification-ingestion/README.md) |
| 저장 후 MoneyTalk 자체 거래 알림을 띄움 | 이 KB |
| 제외 카드/통계 제외/SMS 제외 정책 | [../filtering/README.md](../filtering/README.md) |
| 실시간 SMS/MMS/RCS 파싱 저장 | [../sms-pipeline/README.md](../sms-pipeline/README.md) |
