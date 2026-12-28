---
type: feature-flow
title: Coachmark 기능 흐름
description: 화면별 target 등록, step 필터링, overlay 표시, 완료 저장 흐름을 설명한다.
tags: [moneytalk, coachmark, feature-flow]
resource: app/src/main/java/com/sanha/moneytalk/core/ui/coachmark/
timestamp: 2026-07-08T00:00:00+09:00
status: draft
---

# Coachmark 기능 흐름

## 표시 흐름

1. 화면 Composable에서 `CoachMarkTargetRegistry`와 `CoachMarkState`를 `remember`한다.
2. 안내 대상 Composable에 target key를 등록한다.
3. 화면 데이터 로딩이 끝나고 필요한 target이 등록되면 visible step만 골라 `state.show()`를 호출한다.
4. `CoachMarkOverlay`가 target 좌표 기준으로 spotlight와 tooltip을 표시한다.
5. 완료/skip 시 screen onboarding seen 상태를 저장한다.

## 결제 알림 안내

- 예전 인트로를 마친 사용자는 런처를 통해 홈에 들어올 때 `PaymentAlertGuide`에서 상단 알림과 전면 알림을 함께 비교한다. 예시는 실제 거래를 조회하지 않는다. App Link나 거래 알림에서 바로 들어올 때는 안내하지 않는다.
- 홈 기본 코치마크가 있으면 그 안내를 먼저 끝내고 다음 일반 실행으로 넘긴다. 문자 동기화와 분류 대화상자가 끝날 때까지 기다린다. 강제 업데이트, 잠금, 대기 중이거나 이미 표시 중인 전면 결제를 우선한다.
- 이전 사용자 비교 안내와 홈 카드의 강조를 한 번에 보여주지 않는다. 비교 안내를 표시했거나 체험을 직접 열었으면 `has_seen_payment_alerts_v1`과 `has_seen_spending_alert_hint_v1`을 함께 저장한다. 두 알림을 이미 켜서 사용할 수 있으면 안내를 생략한다.
- 온보딩을 건너뛰면 기존 안내만 완료된다. 현재 월의 체험 카드가 보이는 일반 실행에서 카드 안에 한 번만 코치마크를 표시한다. ‘나중에’는 다시 열 수 있는 작은 카드를 남기고 카드의 닫기는 `spending_alert_card_dismissed`로 저장한다. 가이드 초기화는 두 안내 기록만 지우고 카드 닫기는 유지한다.
- 상단 알림은 시스템에서 허용된 상태에서 사용자가 명시적으로 켤 때만 저장한다. 전면 알림은 별도 설정과 예시 화면으로 연결한다. 미리 보기와 닫기는 알림 설정을 바꾸지 않는다.

## 검증 질문

1. step의 `targetKey`와 실제 Modifier target key가 같은가?
2. 데이터가 없는 화면에서도 존재하지 않는 target step을 표시하려 하지 않는가?
3. overlay가 system bar/bottom navigation과 겹치지 않는가?
4. 완료 후 `hasSeenScreenOnboardingFlow(screenId)`가 true로 바뀌는가?
5. Settings의 reset onboarding 기능이 화면별 seen 상태를 초기화하는가?
