---
type: feature-flow
title: Notification Display feature flow
description: MoneyTalk 자체 거래 알림의 채널 생성, 표시 조건, 스킵 조건, 정리 시점을 설명한다.
tags: [moneytalk, notification, display, feature-flow]
resource: app/src/main/java/com/sanha/moneytalk/core/notification/SmsNotificationManager.kt
timestamp: 2026-07-09T02:02:36+09:00
status: draft
---

# Notification Display feature flow

## 채널 생성

```text
MoneyTalkApplication.onCreate()
-> SmsNotificationManager.createNotificationChannel()
-> old channel sms_transaction 삭제
-> channel sms_transaction_v2 생성
```

`sms_transaction_v2`는 `NotificationManager.IMPORTANCE_HIGH`와 `NotificationCompat.PRIORITY_HIGH`를 사용한다. importance는 기존 채널에서 코드로 바꿀 수 없기 때문에 old channel을 삭제하고 v2 채널을 만든다.

## 지출 알림 표시

```text
SmsReceiver / NotificationTransactionService / RCS/MMS observer
-> SmsInstantProcessor.processAndSave() 또는 processAppNotificationAndSave()
-> ExpenseEntity 저장 성공
-> 중복 치환 여부 확인
-> notifyInsertedExpense() → SpendingAlertController.showIfEligible()
-> shouldShowExpenseNotification()
   -> SettingsDataStore.isNotificationEnabled()
   -> OwnedCardRepository.getExcludedCardNames()
   -> CardVisibilityFilter.shouldShowExpenseNotification()
-> SmsNotificationManager.showExpenseNotification()
```

지출 알림 title은 `storeName`, body는 `amount` 형식이다. `cardName`은 표시 문구에는 직접 쓰이지 않지만 제외 카드 판단에 쓰인다.

## 전면 소비 알림

설정 → 데이터 관리 → 전면 소비 알림 또는 앱 안의 체험에서 켠다. 초기값은 꺼짐·카테고리 기준·전체 대상이다. 설정에서 캐릭터 네 장면과 잠금 중 묶음 예시를 권한 없이 볼 수 있다.

- 온보딩·홈에서 여는 `SpendingAlertTrialActivity`는 카페, 배달, 쇼핑을 `SpendingExample.sample`과 기존 `SpendingAlertView`의 예시 모드로 보여준다. 장부 저장, 알림 발송, 대기열 변경, AI 호출이 없다.
- ‘다음 결제부터 알려줘요’를 누르면 필요한 경우에만 다른 앱 위에 표시 안내와 시스템 설정을 연다. 이미 허용됐거나 복귀 시 `Settings.canDrawOverlays`가 참일 때만 전면 알림을 켠다. 닫기·미루기·취소·거절 시 설정을 유지한다. 상단 알림, 앱 알림 접근, 기존 대상과 표시 조건은 바꾸지 않는다.

사용자가 허용한 `SYSTEM_ALERT_WINDOW` 권한을 확인한 뒤 일반 Activity인 `SpendingAlertActivity`에서 결제를 표시한다. 메인 화면과 별도인 `taskAffinity`를 지정하고 `singleTask`로 결제 화면을 재사용한다. 이 화면은 외부 앱에서 열 수 없고 최근 앱 목록에서도 제외한다. Android가 [백그라운드 화면 실행](https://developer.android.com/guide/components/activities/secure-bal)을 차단하면 대기 ID와 기존 상단 거래 알림 설정을 유지한다. 강제로 오버레이를 띄우거나 알람·전화용 전체 화면 인텐트를 사용하지 않는다.

- Android 13 이상에서 앱별 언어가 지정됐으면 전면 창에도 그 언어를 적용한다. 최근 앱에서 가계부를 닫은 상태에도 동일하다. 앱별 지정이 없으면 앱의 리소스 설정을 따른다.
- 실시간으로 새로 저장된 지출만 대상이다. 최초 수신 검사에서 수신 후 2분, 결제 후 3분이 지난 거래나 재검사·중복 치환·일괄 분류 결과는 표시하지 않는다. 방해 금지 중이면 건너뛴다.
- 미확인 건의 ID만 DataStore의 `spending_alert_waiting_expenses`에 보관한다. 전면 창이 떠 있는 동안 새 결제가 오면 표시 가능한 시점에 미확인 결제 전부를 합계와 결제별 목록으로 모아 표시한다. 화면이 꺼지면 결제 정보를 숨기고 ID는 유지한다. `ACTION_SCREEN_ON` 및 `ACTION_USER_PRESENT`를 받을 때 실제 잠금 해제 여부를 확인하고 장부·카드·제외 키워드·설정을 다시 읽는다. 직접 닫은 건, 삭제되거나 표시 대상에서 제외된 건은 다시 표시하지 않는다. 기능을 끄면 대기 ID를 비운다.
- 앱 프로세스가 사라지면 동적 수신도 멈춘다. `MoneyTalkApplication`이 시작될 때와 `MainActivity.onResume()`에서 대기 건을 재확인한다. Android 14 이상에서는 [캐시 상태의 앱에 화면 켜짐 신호 전달이 지연될 수 있다](https://developer.android.com/develop/background-work/background-tasks/broadcasts). 강제 종료 중에는 실시간 수신을 보장하지 않는다.
- 기존 앱 알림 접근 권한은 선택 사항이다. 전면 알림을 켜면 해당 권한 상태와 지연 가능성을 표시한다. 메시지 및 금융앱 알림을 수신하도록 허용하면 시스템이 `NotificationTransactionService`를 연결한다. 재연결에서 다시 읽은 이전 푸시는 장부만 보완한다. 실제 대기 건이 한 건이면 구분 표시와 결제 시각을 상세 화면에 포함한다.
- 전면 창에는 자동 종료 시간이 없다. 종료·확인·뒤로 가기·앱에서 보기를 누르면 해당 창에 포함된 지출만 확인 처리하고 장부는 유지한다. ‘앱에서 보기’는 단건 거래 상세 또는 선택된 결제들의 목록을 연다. 월 누적 내역 버튼은 팝업에 합산된 지출 ID와 기간·카테고리 또는 상호 조건을 목록에 전달한다. 두 버튼 모두 기존 앱 태스크의 홈을 먼저 선택하고 홈에서 대상 화면을 한 번 연다. 뒤로 한 번 가면 홈으로 돌아간다. 실제 창에는 `FLAG_SECURE`를 적용한다. 화면이 꺼지지 않도록 강제하지 않는다. 상단 거래 알림도 켜져 있으면 전면 창 표시·대기 건의 일반 알림은 무음으로 남기고 잠금화면에서 숨긴다.
- 수신 직후 미분류였던 지출의 단건 분류가 저장되면, 열린 전면 창은 같은 거래 ID여도 카테고리와 월별 집계를 다시 읽어 현재 창에서 갱신한다. 이미 확인한 결제는 다시 띄우지 않는다. 최초 카테고리 필터에서 제외된 결제만 원래 수신 시각으로 표시 조건을 다시 검사한다.
- 카테고리와 가게명 선택을 각각 보존한다. 카테고리는 저장된 분류를 사용한다. 식비 전체는 배달을 포함하며 배달만 선택할 수 있다. 가게명은 이전 분류와 관계없이 공백·대소문자와 확인된 별칭을 비교한다. 쿠팡, 쿠팡이츠, 구독 결제를 부분 문자열로 합치지 않는다.
- 월 시작일을 적용해 결제별 횟수와 실제 지출을 집계한다. 이전 달은 같은 경과 일수·시각까지 잘라서 해당 그룹 결제가 있을 때만 비교한다. 통계 제외·제외 카드·제외 문구·이체는 세지 않는다. 고정지출 제외는 집계에도 적용하고 최저 금액은 표시 여부에만 적용한다.
- `SpendingArtwork`는 Android 9 이상에서 배달·쇼핑·카페·기본 WebP를 한 번 재생한다. 직접 고른 움직이는 GIF는 내부 백업 제외 경로에 한 개만 저장하고 반복한다. 입력 한도는 6MiB, 변당 2,048px이다. 모션을 끄거나 지원하지 않는 환경에서는 정지 캐릭터를 쓴다. 이 기능에는 모델·서버 호출이 없다.

### 월 누적 표시와 내역 보기

단건은 상호와 이번 결제 금액을 먼저 보여주고 그 아래에 월 누적을 요약한다. 묶음은 미확인 건수와 합계 아래에 결제를 날짜별로 묶어 최신순으로 표시하며, 같은 카테고리나 가게가 반복돼도 각 행의 시각·상호·결제 금액 아래에는 해당 결제 시점까지의 월 누적을 표시한다.

설정의 ‘이번 달 누적 표시’에서는 횟수만, 금액만, 둘 다 중 하나를 선택한다. 기기의 `spending_alert_metrics` 값이 없거나 지원하지 않는 값이면 둘 다 표시한다. 이 설정은 단건, 묶음의 각 결제, 지난달 같은 기간, 미리 보기에 동일하게 적용한다. 이번 거래 금액과 미확인 묶음의 건수·합계는 월 누적 정보와 구별해 항상 보여준다. 새로 합산하거나 중복 표시하지 않고 `SpendingTally`의 횟수·순액을 사용한다.

전면 창과 미리 보기의 배경은 상태바와 내비게이션 바 뒤까지 채운다. 카메라와 시스템 바 영역의 여백은 내부 컨트롤에만 적용한다. 단건의 ‘가게명 또는 카테고리 내역 보기’와 묶음 각 항목의 누적 정보는 그 결제 시점까지 실제로 합산된 거래 ID로 [내역 목록](../transaction-list/package-reference/01-entry-screen.md)을 연다. 거래를 수정한 경우에는 해당 목록에서도 다시 필터링한다. 기존 ‘앱에서 보기’는 단건 편집 또는 해당 묶음만 연다. 미리 보기에서는 장부를 열지 않는다.

### 수신 전화와 통화 중 대기

이미 결제를 보고 있을 때 전화가 오면 시스템이 수신 화면을 그 위에 표시할 수 있도록 기존 결제 화면을 유지한다. 전화에 가려진 것만으로 결제를 확인 처리하거나 화면을 닫지 않는다. 새 결제가 없으면 통화 종료 시 결제 화면을 다시 띄우지 않는다.

수신·통화 중 들어온 결제는 미확인 거래 ID에 추가한다. 마지막 통화 신호가 사라지고 1.5초 동안 다시 들어오지 않으면 표시 조건을 재검사한다. 잠금이 풀려 있으면 기존 결제 화면에 새 건을 합치고, 열려 있는 화면이 없으면 미확인 건을 한 화면에 표시한다. 통화 중 화면이 잠겼다면 첫 잠금 해제까지 기다린다.

- `SpendingCallGuard`는 표시할 건이 있고 잠금이 풀렸을 때 [오디오 모드](https://developer.android.com/reference/android/media/AudioManager#getMode())를 검사한다. 수신 벨·통화·앱 음성 통신·통화 선별 및 리디렉션 중에는 새 창을 띄우지 않는다. Android 12 이상은 모드 변경 리스너를 사용한다. 이전 버전이나 리스너 등록 실패 시에만 대기 중 350ms마다 검사한다. 미확인 건이 없어지면 감시를 해제한다.
- 외부 앱 알림 접근이 허용된 경우 [통화 알림](../notification-ingestion/01-feature-flow.md)도 함께 본다. 두 신호가 모두 사라져야 새 결제를 표시한다. 전화 상태·통화 기록·마이크 권한은 추가하지 않는다. 오디오 모드와 통화 알림을 모두 사용하지 않는 전화 앱은 감지하지 못할 수 있다.

### 잠금 해제와 상단 알림 선택

다른 앱을 사용 중이고 통화 중이 아니면 대기 서비스 없이 전면 창을 바로 열도록 요청한다. 잠긴 상태에서는 창을 열지 않는다.

잠금 중이거나 열린 결제 화면 없이 통화 중일 때 미확인 건이 있으면 `SpendingUnlockService`가 무음으로 일반 대기 문구를 표시한다. 기존 결제 화면에 전화가 겹친 것만으로 서비스를 시작하지 않는다. 잠금과 통화가 모두 끝나거나 대기를 취소하면 종료한다. 서비스가 화면을 켜거나 장부를 주기적으로 조회하지 않는다. 잠금 해제 시 실제 잠금 여부를 다시 검사한다. 이후 대상 거래를 재조회하고 한 화면으로 표시한다. 대기 알림에서 이번 전면 알림을 건너뛰어도 장부의 거래는 그대로다.

앱 알림 접근이 허용된 삼성 단말에서도 결제 수신 후 앱이 일시 정지되고 거래 알림을 선택할 때까지 잠금 해제 처리가 밀리는 사례가 있었다. Android에서 백그라운드 서비스 시작이 거절되거나 사용자가 프로세스를 종료한 경우 첫 해제에 표시하지 못할 수 있다. 이때는 대기 ID와 기존 상단 알림 설정을 유지한다. 사용자가 상단 지출 알림을 선택하면 거래 편집 화면이 해당 지출만 확인 처리하여 같은 결제의 전면 창이 뒤늦게 겹치지 않게 한다.

Play 출시 전에는 [특수 용도 포그라운드 서비스 신고](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)와 실제 대기·종료 동작을 대조한다. 이 변경은 `FOREGROUND_SERVICE`와 `FOREGROUND_SERVICE_SPECIAL_USE`를 사용한다.

### 개인 설치본 검증

`src/personal`에만 있는 `PersonalAlertCheckSetup`은 셸 권한이 필요한 테스트 제어 수신기다. 활성화 후 30분간 발신번호와 일회용 테스트 문구를 결합한 해시 두 개를 각각 한 번만 인정한다. `PersonalAlertCheckSms`는 시스템이 전달한 문자만 받는다. 해당 문구를 수신하면 이미 저장된 최근 KB 결제 ID를 전면 표시 대기열에 넣는다. 정상적인 개인번호 필터는 변경하지 않으며 거래를 새로 저장하거나 은행 원문을 발송하지 않는다. 테스트 후 제어 수신기로 등록값을 지운다. Play 빌드에는 두 수신기가 없어야 한다.

2026-12-18 Z Fold7에서 기존 오버레이 방식의 개인용 버전을 검증했을 때 화면 사용 중 수신한 문구는 즉시 표시됐다. 예약 문구를 잠금 상태에서 수신했을 때는 대기 서비스만 실행됐고, 화면이 다시 켜져도 잠금 해제 전까지 전면 창은 없었다. 첫 잠금 해제 약 90ms 후 전면 창이 포커스를 받았으며, 알림 클릭과 앱 화면 실행 없이 실제 표시를 확인했다. 기존 KB 거래의 표시 시험이므로 신규 은행 문자 파싱은 별도로 검증한다. 같은 서명 APK의 Android 16 에뮬레이터에서 KB 형식의 합성 문자를 수신하고 185초 동안 잠근 뒤 첫 해제에 표시되는 것도 확인했다.

`SpendingAlertActivity`에서는 앱을 열지 않은 상태의 수신과 첫 잠금 해제 시 단건·묶음 표시를 다시 검증한다. 전화 수신 전후에 같은 결제 화면을 유지하는지, 통화 중 들어온 새 결제를 통화 종료 후 합산하는지, 다시 잠그면 잠금 해제 전에 결제 정보가 보이지 않는지도 확인한다.

## 수입 알림 표시

```text
SmsInstantProcessor.processIncomeEntity()
-> IncomeEntity 저장 성공
-> 복원 중복 여부 확인
-> SettingsDataStore.isNotificationEnabled()
-> SmsNotificationManager.showIncomeNotification()
```

수입 알림 title은 `source + incomeType`이며 source가 비어 있으면 `입금`으로 표시한다.

## 표시하지 않는 조건

| 조건 | 대상 | 이유 |
|---|---|---|
| `showUserNotification=false` | 지출/수입 | active notification 재검사, silent 보강 처리 |
| `SettingsDataStore.isNotificationEnabled() == false` | 상단 지출/수입 알림 | 일반 거래 알림 꺼짐. 전면 소비 알림은 별도 설정 |
| Android 13+에서 `POST_NOTIFICATIONS` 권한 없음 | 지출/수입 | 시스템 권한 미승인 |
| 제외 카드에 매칭 | 지출 | 사용자가 숨긴 카드 거래는 노티도 숨김 |
| 앱 알림 중복이 SMS 거래로 치환됨 | 지출 | 같은 거래를 두 번 알리지 않기 위함 |
| 복원 중복 | 수입 | 기존 거래 복구/치환 과정에서 중복 알림 방지 |
| parsing result가 `Skipped`/`Error` | 지출/수입 | 저장된 거래가 없으므로 표시하지 않음 |

## 알림 정리

`MainActivity.onResume()`에서 `clearTransactionNotifications()`로 상단 거래 알림만 정리하고 전면 알림의 미확인 ID는 유지한다. 일반 홈 진입에서는 홈 창이 포커스를 얻은 후 미확인 팝업을 한 번 복원한다. 팝업에서 상세를 여는 중에는 복원을 건너뛴다. 전면 창의 종료·확인만 누른 경우에는 상단 거래 알림을 그대로 둔다. 상단 알림 본문을 직접 눌러 열면 Android의 자동 취소가 적용되고 해당 지출만 전면 대기에서 제외한다. 잠금 해제 대기 서비스는 별도 채널을 쓴다.

## 변경 시 체크

1. 노티 표시 조건을 바꾸면 설정 toggle, Android 13 권한, 제외 카드, 중복 치환 케이스를 모두 확인했는가?
2. 외부 알림을 읽는 `NotificationTransactionService` 수정과 자체 노티 표시 수정이 섞이지 않았는가?
3. 신규 거래 저장 없이 노티만 표시하는 경로를 만들지 않았는가?
4. 홈에 들어가거나 돌아오면 상단 거래 알림이 정리되고 미확인 전면 창은 유지되는가? 전면 창만 확인하면 상단 알림은 남는가?

## 거래 상세로 이동 (2026-09-08)

- `ExpenseDao.insertIngested`는 신규/갱신 결과에 실제 저장 ID를 반환한다. `SmsInstantProcessor`는 새 거래에만 이 ID를 사용해 알림을 게시한다. 수입도 `IncomeRepository.insert` 반환 ID를 사용한다.
- `TransactionNotificationIntents`가 `TransactionEditActivity.createIntent`의 기존 지출/수입 extra 계약을 재사용한다. `moneytalk://transaction/expense/{Long ID}` / `income/{Long ID}` URI는 PendingIntent 식별용이며 공개 deep link가 아니다.
- extras만 다른 PendingIntent는 같은 객체가 될 수 있으므로 타입·ID URI로 구분한다. notification tag도 `expense:{ID}` / `income:{ID}`로 나누어 프로세스 재시작과 서로 다른 테이블의 동일 ID에 영향을 받지 않는다.
- `TaskStackBuilder`와 manifest의 `parentActivityName=.MainActivity`가 홈 → 거래 편집 스택을 만든다. 다른 거래의 편집 ViewModel을 재사용하지 않으며 닫기/저장/뒤로가기는 홈으로 돌아간다. 알림 진입은 새 back stack을 구성한다.
- 이미 삭제되거나 다른 유형으로 전환된 거래는 찾을 수 없다는 안내를 표시한다. 존재하지 않는 ID를 새 거래 입력으로 바꾸지 않고 저장도 차단한다.
- `clearTransactionNotifications`는 `(tag, id)`로 취소하여 새 알림과 기존 숫자 ID 알림을 모두 정리한다. 기존 설정·권한·카드 숨김·중복 알림 억제 조건은 유지한다.

검증 기준: `TransactionNotificationInstrumentedTest`(실제 앱 DB/Activity/PendingIntent, 테스트 AVD 전용), `ExpenseIngestionInstrumentedTest`(원자적 저장 ID), 실제 알림 창 cold/warm 탭. 실행 결과는 구조 감사의 통합 검증 기록을 참조한다.

알림 back stack 구성은 [Android 공식 안내](https://developer.android.com/develop/ui/views/notifications/navigation)를 따른다.

## 알림 삭제/통계 제외 액션 (2026-09-09)

- 지출 알림에는 `통계에서 제외`, `삭제` 순서로 액션을 제공한다. 수입 모델에는 통계 제외 필드가 없으므로 수입 알림은 `삭제`만 제공한다. 별도 수정 액션 없이 본문 클릭은 기존 `TaskStackBuilder` 편집 진입을 유지한다.
- 삭제는 Activity를 열지 않는 explicit immutable broadcast PendingIntent다. URI는 `moneytalk://transaction/expense/{Long ID}/delete` 또는 `income/{Long ID}/delete`이며, 본문/삭제 동작과 테이블별 동일 숫자 ID가 서로 섞이지 않는다.
- 통계 제외는 `moneytalk://transaction/expense/{Long ID}/exclude-from-stats` URI와 별도 action을 사용한다. 수입 URI는 거절한다. 기존 `TransactionQuickActionService.update`에 `isExcludedFromStats=true`만 전달하여 거래 내역과 다른 필드는 유지한다. 반복 요청은 포함 상태로 되돌리지 않으며 SMS 삭제 마킹이나 동일 거래처 규칙을 만들지 않는다. 되돌리기는 기존 편집 화면에서 가능하다.
- `TransactionNotificationActionReceiver`는 manifest에서 `exported=false`이고 action·scheme·authority·path·양수 Long ID를 검증한다. 잠금 화면에서는 지원 OS(Android 12 이상)의 알림 인증을 요구한다.
- `goAsync()` 동안 IO에서 `TransactionQuickActionService.delete`를 호출한다. 기존 단건 삭제와 SMS 삭제 마킹, 화면 갱신 이벤트를 재사용하며 원본 휴대폰 문자를 지우지 않는다.
- 삭제/통계 제외 성공 또는 이미 없는 거래이면 해당 `expense:{ID}`/`income:{ID}`의 알림 ID 0만 취소한다. 다른 거래/알림은 유지한다. 처리 예외 또는 지원하지 않는 변경이면 알림을 남겨 재시도할 수 있게 하며, 완료 여부와 무관하게 broadcast pending result를 종료한다.
- 알림을 쓸어 지우는 `deleteIntent`에는 연결하지 않는다. 거래 변경은 명시적으로 액션 버튼을 누른 경우만 수행한다.
- 기존 삭제 서비스의 DB 삭제 후 SMS 마킹 경계를 그대로 사용한다. 이번 변경이 이미 진행 중인 동기화와의 원자성까지 새로 보장하지는 않는다.

검증 기준: `TransactionNotificationActionInstrumentedTest`에서 삭제/통계 제외 액션 단건성, 동일 큰 Long ID의 테이블 구분, 삭제 시 SMS 마킹, 통계 제외 시 다른 필드/기록 유지, 없는/중복 요청, 비공개 receiver, 잘못된 URI를 확인한다. 기존 본문 편집은 `TransactionNotificationInstrumentedTest`로 유지 검증한다.

검증 결과 (2026-09-09):

- `assembleDebug`, `assembleDebugAndroidTest` 성공, JVM 테스트 424개 통과.
- `Codex_Fold_API_36` 에뮬레이터에서 신규 알림 액션 9개 + 기존 본문 편집 8개 통과. 수동 fixture 전용 1개는 자동 실행에서 건너뛰고 별도로 실행했다.
- 실제 알림 창에서 지출의 `통계에서 제외`/`삭제`, 수입의 `삭제` 표시를 확인했다. 지출 두 액션은 앱을 열지 않고 대상 알림만 정리했고, 남은 수입 본문 클릭은 해당 거래 편집으로 이동했다.
- 통계 제외한 합성 지출 12,340원은 가계부에 `통계 제외`로 남고 합계에 포함되지 않는 것을 화면으로 확인했다. 자동 검사에서도 정확히 해당 금액만 합계에서 줄고 다른 필드/거래/알림은 유지됐다.
- 화면 확인 후 이번 합성 거래 3건을 정리했고 에뮬레이터 해상도/밀도를 원래 값으로 복구했다. 실기기·잠금 인증 화면은 이번 검증 범위에 포함하지 않았다.
- 로컬 증적: `artifacts/notification-delete-20260909/`의 빌드/계측 로그, `notification-before.png`, `notification-income-remaining.png`, `notification-body-edit.png`, `excluded-in-history.png`.
