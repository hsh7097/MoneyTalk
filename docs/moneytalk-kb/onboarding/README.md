---
type: domain
title: Onboarding 도메인
description: Splash, Intro, Permission 화면과 초기 권한/온보딩 진입을 설명한다.
tags: [moneytalk, onboarding, splash, permission]
resource: app/src/main/java/com/sanha/moneytalk/feature/intro/
timestamp: 2026-07-09T03:15:00+09:00
status: draft
---

# Onboarding 도메인

> 상태: draft
> 기준: 2026-07-08 현재 `feature/splash/**`, `feature/intro/**`, `MainActivity` 권한 요청 흐름 확인

Onboarding은 앱 최초 진입, 소개 화면, SMS 권한 안내, Splash 화면을 포함한다.

## 먼저 볼 파일

| 문서 | 역할 | 언제 보는가 |
|---|---|---|
| 이 문서 | Splash/Intro/Permission 화면과 권한 진입 흐름을 정리한다. | 초기 진입/권한/온보딩 작업 |
| [01-sms-permission-policy.md](01-sms-permission-policy.md) | SMS 권한 요청 사유, 데이터 고지, Play Console release gate를 정리한다. | 권한 문구, 개인정보 고지, SMS permission release 작업 |
| [change-log.md](change-log.md) | KB 변경 로그다. | 문서 변경 이유 확인 |
| [../app-shell/README.md](../app-shell/README.md) | 앱 진입과 Activity 권한 요청 KB다. | 권한 요청 launcher 또는 root flow 변경 |
| [../coachmark/README.md](../coachmark/README.md) | 화면별 coachmark 기능 KB다. | 진입 이후 screen onboarding 변경 |

## 핵심 파일

| 파일 | 역할 |
|---|---|
| `feature/splash/ui/SplashScreen.kt` | Splash UI |
| `feature/intro/ui/IntroActivity.kt` | Intro/permission flow Activity |
| `feature/intro/ui/OnboardingScreen.kt` | 앱 소개/onboarding UI |
| `feature/intro/ui/PermissionScreen.kt` | SMS 권한 안내 UI |
| `MainActivity.kt` | 실제 권한 요청 launcher와 앱 root |

## 시작 화면과 아이콘

- `Theme.MoneyTalk.Intro`는 런처와 앱 안의 전면 소비 알림 체험에 적용한다. 시스템 시작 화면은 앱의 적응형 아이콘과 진녹색 배경을 사용한다.
- `IntroActivity`는 권한 안내까지 진녹색 배경 위에 밝은 시스템 아이콘을 유지한다. 이 Activity에서만 `MoneyTalkTheme`에 `manageStatusBar = false`를 전달한다. 권한 카드와 강제 업데이트 대화상자는 기존 테마를 따르고 홈에서는 일반 상태 표시줄 정책을 쓴다.
- `drawable/ic_moneytalk_wallet.xml`에 지갑·영수증·체크 원본을 둔다. `ic_launcher_foreground`는 런처용 여백을 추가한다. 일반형과 원형, 밀도별 WebP도 같은 그림이다.
- `SplashScreen`과 첫 `OnboardingPageContent`는 여백이 없는 같은 벡터를 색조 변경 없이 사용한다. `ic_launcher_background`를 홈 전환 직전까지 공유한다.
- 스플래시의 ‘결제할 때마다 이번 달 소비가 보여요’ 문구는 기존 애니메이션 500ms와 대기 700ms를 유지한다.
- 신규 설치에서는 자동 기록 → AI 분류·분석 → 결제 알림 → 개인정보 안내 순으로 소개한다. 결제 알림 페이지의 본문이나 체험 버튼을 누르면 [예시 결제 화면](../notification-display/01-feature-flow.md#전면-소비-알림)이 열린다. 닫기·나중에·설정 복귀 후 기존 페이지에서 넘기거나 건너뛸 수 있다.
- 위쪽 건너뛰기와 아래쪽 페이지 표시·시작하기의 영역을 비워 둔다. 작은 화면에서는 설명 본문만 위아래로 스크롤할 수 있다.
- 권한 흐름이 끝나면 인트로 완료와 기존 결제 알림 안내 완료를 한 번에 저장한다. 건너뛰어도 알림을 자동으로 켜거나 [홈 체험 카드](../coachmark/01-feature-flow.md#결제-알림-안내)를 숨기지 않는다.
- 작은 아이콘에는 단색 `ic_notification`을 쓴다. 거래 알림, AI 크레딧 잔액과 설정의 크레딧·제외 카드 메뉴가 같은 모양을 사용한다.

## 홍보 페이지 진입

- `https://cheokcheok.sanhasan.chatgpt.site/open`만 App Link로 연결한다. 홈페이지와 개인정보처리방침은 브라우저에서 열린다.
- 기존 설치본이 이 경로를 처리하면 `IntroActivity`가 기존 권한·온보딩·업데이트 검사를 그대로 거친다. `promo_open`에는 허용된 `promo_source`, `promo_via` 코드만 기록한다. 화면 복구나 최근 앱 진입에서는 기록하지 않는다.
- 설치 전이거나 앱 링크를 처리하지 못하면 웹에서 Google Play로 연결한다. `referrer`의 캠페인은 `moneytalk_landing`이다. 웹의 이동 횟수, 앱 진입, Firebase의 `first_open`은 별도 지표다.

## 주의 경계

- 시스템 권한 요청은 Activity 경계에서 처리한다.
- `PermissionScreen`은 작은 화면에서도 SMS 접근 설명과 선택 버튼까지 스크롤할 수 있다. SMS 권한 설명 확인이나 온보딩 완료는 OpenAI 동의 상태를 변경하지 않는다. Play 사용자는 [카테고리 관리](../settings/package-reference/05-menu-map.md)에서 별도로 동의하거나 철회할 수 있다.
- Play에서 선택 이력이 없는 경우에만 강제 업데이트 검사 후 홈 진입 전에 `LunaClassificationOffer`가 루나를 먼저 제안한다. ‘동의하고 루나 사용’을 누르면 첫 분류 전 동의를 저장한다. ‘Gemini 사용’과 기존 동의·철회 기록은 재시작 후에도 유지한다. 뒤로 가기는 선택을 저장하지 않으며 OpenAI 전송을 허용하지 않는다. 개인용과 디버그에서는 안내를 띄우지 않는다.
- 화면별 기능 코치마크는 이 도메인이 아니라 `coachmark` 기능 KB와 각 화면 KB에서 관리한다.
- SMS 권한 고지와 Play Console 선언은 [01-sms-permission-policy.md](01-sms-permission-policy.md)를 기준으로 실제 데이터 흐름과 동기화한다.
