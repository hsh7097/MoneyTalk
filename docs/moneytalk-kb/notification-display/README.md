---
type: feature
title: Notification Display 기능
description: MoneyTalk이 거래 저장 후 사용자에게 표시하는 자체 앱 알림 채널, 표시 조건, 정리 흐름을 설명한다.
tags: [moneytalk, notification, display, sms]
resource: app/src/main/java/com/sanha/moneytalk/core/notification/SmsNotificationManager.kt
timestamp: 2026-07-09T02:02:36+09:00
status: draft
---

# Notification Display 기능

> 상태: draft
> 기준: 2026-07-09 현재 `SmsNotificationManager`, `SmsInstantProcessor`, `MoneyTalkApplication`, `MainActivity` 확인

Notification Display는 SMS/앱 알림/RCS 입력을 파싱해 거래를 저장한 뒤 MoneyTalk이 직접 띄우는 사용자 알림이다. 외부 알림을 읽어 거래 후보를 만드는 기능은 [notification-ingestion/README.md](../notification-ingestion/README.md)를 본다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| [00-structure-map.md](00-structure-map.md) | 자체 거래 알림 표시 관련 파일과 책임 경계를 정리한다. | 변경 후보 파일이 알림 수신인지 표시인지 구분할 때 |
| [01-feature-flow.md](01-feature-flow.md) | 저장 성공부터 알림 표시/정리까지 조건 흐름을 설명한다. | 노티가 뜨지 않거나 중복 노티가 뜰 때 |
| [05-file-inventory.md](05-file-inventory.md) | 관련 파일 역할 인덱스다. | 변경 후보 파일이 애매할 때 |
| [change-log.md](change-log.md) | Notification Display KB 변경 로그다. | 문서 변경 이유 확인 |
| [../notification-ingestion/README.md](../notification-ingestion/README.md) | 외부 알림 수신/후보 탐색 KB다. | 알림 접근 권한, 금융앱 알림 파싱 작업 |
| [../filtering/README.md](../filtering/README.md) | 제외 카드/알림 표시 필터 KB다. | 제외 카드가 노티 표시를 막는지 확인 |

## 핵심 파일

| 파일 | 역할 |
|---|---|
| `core/notification/SmsNotificationManager.kt` | 알림 채널 생성, 지출/수입 알림 표시, 거래별 알림 정리 |
| `core/notification/TransactionNotificationIntents.kt` | 본문 편집/삭제/통계 제외 버튼의 거래 유형·Long ID별 PendingIntent |
| `core/notification/TransactionNotificationActionReceiver.kt` | 삭제/통계 제외 버튼에서 기존 단건 서비스 호출 후 해당 알림만 정리 |
| `core/sms/SmsInstantProcessor.kt` | 거래 저장 성공 후 사용자 알림 표시 여부 결정 |
| `MoneyTalkApplication.kt` | 앱 시작 시 알림 채널 생성 |
| `MainActivity.kt` | 앱 재진입 시 상단 거래 알림 정리와 미확인 전면 알림 복구 |
| `SettingsScreen.kt`, `SettingsViewModel.kt` | 거래 알림 사용 여부와 알림 접근 설정 row |

## 핵심 경계

- 지출·수입 모두 `R.drawable.ic_notification`을 작은 아이콘으로 지정한다. 체크 없이 영수증과 지갑을 분리한 흰색 벡터이며 투명 영역은 유지한다. 시스템이 상태바 색을 적용하므로 런처 배경이나 컬러 로고를 넣지 않는다. [시작 화면과 아이콘](../onboarding/README.md#시작-화면과-아이콘)을 참고한다.

- 알림 채널은 `sms_transaction_v2`이며 importance는 HIGH다.
- Android 13 이상은 `POST_NOTIFICATIONS` 권한이 없으면 표시하지 않는다.
- 인트로와 [홈 안내](../coachmark/01-feature-flow.md#결제-알림-안내)에서 두 알림을 소개한다. 상단 거래 알림과 전면 소비 알림은 각각 기본 해제다. 앱의 알림 허용 여부와 거래 채널 차단 여부를 `NotificationAccessHelper.canPostTransactions`로 확인하고, 차단돼 있으면 해당 시스템 설정을 연다. 외부 알림을 읽는 앱 알림 접근 권한과 별개다.
- 지출 알림은 설정의 거래 알림 toggle과 제외 카드 정책을 모두 통과해야 한다.
- 수입 알림은 신규 수입 저장과 설정의 거래 알림 toggle을 모두 통과해야 한다. 취소 통지는 저장·알림을 만들지 않는다.
- listener 재연결에서 active notification을 재처리할 때는 `showUserNotification=false`로 저장만 보강한다.
- 거래 알림 본문은 기존 편집 화면으로 이동한다. 지출 액션은 `통계에서 제외`, `삭제` 순서이며 수입은 `삭제`만 표시한다. 액션은 앱을 열지 않고 해당 거래 한 건에만 적용한다. 통계 제외는 기록을 유지하며, 알림을 쓸어 없애는 동작은 거래를 변경하지 않는다.
