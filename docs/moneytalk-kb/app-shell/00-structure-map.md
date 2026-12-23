---
type: structure-map
title: App Shell 구조 지도
description: MoneyTalk 앱 진입, 하단 탭, NavGraph, Activity-scoped 상태 파일의 역할을 정리한다.
tags: [moneytalk, app-shell, structure-map]
resource: app/src/main/java/com/sanha/moneytalk/
timestamp: 2026-07-08T00:00:00+09:00
status: draft
---

# App Shell 구조 지도

## 진입 흐름

전면 소비 알림에서 ‘앱에서 보기’나 월 누적 내역을 누르면 `MainActivity`가 요청을 받는다. `MoneyTalkApp`이 홈 탭을 선택하면 메인 화면에서 단건 거래 상세, 묶음 거래 목록 또는 누적 내역을 연다. 기존 앱 태스크가 있으면 메인 화면을 재사용한다. 뒤로 한 번 가면 홈이 보인다.

메인 화면이 다시 활성화되면 `MainActivity.onResume()`에서 상단 거래 알림을 정리한다. 미확인 전면 소비 알림은 별도로 복구하고 사용자가 닫은 건은 다시 열지 않는다. [전면 소비 알림](../notification-display/01-feature-flow.md)

```text
MainActivity.onCreate()
-> MoneyTalkTheme
-> MoneyTalkApp()
   -> rememberNavController()
   -> MainViewModel.dialogUiState
   -> AppSnackbarBus events
   -> screen view analytics
   -> Activity-level dialogs
   -> Scaffold(bottomBar = NavigationBar)
   -> NavGraph()
      -> HomeScreen
      -> HistoryScreen
      -> ChatScreen
      -> SettingsScreen
```

## 파일 역할

| 파일 | 분류 | 역할 | 함께 볼 파일 |
|---|---|---|---|
| `MainActivity.kt` | entry/rendering/action | root Compose, 권한 요청, 전역 snackbar, 하단 탭, sync/credit/update dialog, back press | `MainViewModel.kt`, `navigation/NavGraph.kt`, `core/ad/RewardAdManager.kt` |
| `MainViewModel.kt` | data/action | SMS sync orchestration, permission gate, previous-month credit gate, `DataRefreshEvent` 발행 | `MainUiState.kt`, `core/ad/RewardAdManager.kt`, `core/sms/**`, `feature/home/data/**` |
| `MainUiState.kt` | state | sync progress, dialog flags, engine summary, full sync credit dialog state | `MainViewModel.kt`, `MainActivity.kt` |
| `navigation/Screen.kt` | routing | route 문자열과 History category argument 생성 | `NavGraph.kt`, `BottomNavItem.kt` |
| `navigation/BottomNavItem.kt` | routing/rendering | 4개 bottom tab label/icon 정의 | `strings.xml`, `MainActivity.kt` |
| `navigation/NavGraph.kt` | routing | route별 screen Composable 연결과 Home/History tab event 전달 | 각 screen KB |

## AI 참조 순서

| 작업 | 참조 순서 |
|---|---|
| 하단 탭 추가/변경 | `app-shell/README.md` -> `Screen.kt` -> `BottomNavItem.kt` -> `NavGraph.kt` -> `MainActivity.kt` |
| 앱 시작/권한/강제 업데이트 | `MainActivity.kt` -> `ForceUpdateChecker`/`ForceUpdateDialog` -> `MainViewModel.kt` |
| 이전 월 문자 가져오기 크레딧 충전 | `MainActivity.kt` -> `MainViewModel.requestMonthSync()` -> `RewardAdManager.consumeMonthSyncCredit()` -> `sms-parsing` KB |
| 탭별 화면 세부 수정 | `app-shell/README.md` -> 해당 화면 KB (`home`, `history`, `chat`, `settings`) |

## 주의 경계

- `MainViewModel`은 Activity-scoped 공유 상태를 담당한다. 홈/내역 화면 내부 state를 직접 넣지 않는다.
- `NavGraph`는 하단 탭 route 연결만 담당한다. 개별 화면의 dialog/action 세부 구현은 각 화면 파일에 둔다.
- Bottom tab title은 `strings.xml`의 `nav_*` resource를 사용한다.

## 2026-09-08 책임 정리

| 파일 | 현재 책임 |
|---|---|
| `MainActivity.kt` | Android 진입/권한/테마/강제 업데이트, onResume 수집 및 알림 정리 |
| `MoneyTalkApp.kt` | 탭과 NavGraph, 전역 snackbar/화면 추적, 광고 표시 플랫폼 콜백과 BackHandler |
| `SmsSyncDialogs.kt` | 동기화 진행 표시와 신규 거래 요약. 초기 다이얼로그와 이후 스낵바는 같은 지출·환불·수입 건수를 사용 |
| `MainViewModel.kt` | 수집·분류·크레딧 orchestration과 취소/세대/진행 상태 소유 |
| `core/sms/SmsSyncResultFilter.kt` | 파싱 거래 시각으로 요청한 월의 저장 범위 필터 |
| `core/sms/StoredIncomeSourceRepairer.kt` | 원문 기반 기존 수입 출처 보정 |

알림 상세는 홈을 parent로 갖는 별도 편집 Activity다. 기존 MVVM·Hilt 구조와 수집 실행 세대/취소 책임은 유지한다. 수입 보정 전 진행 상태와 실행 여부는 MainViewModel에서 판단하고 서비스는 전달된 범위만 처리한다.
