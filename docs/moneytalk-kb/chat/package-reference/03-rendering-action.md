---
type: package-reference
title: Chat rendering/action
description: ChatScreen, ChatRoomView 및 기능별 채팅 UI와 사용자 액션 연결을 설명한다.
tags: [moneytalk, chat, compose, action]
resource: app/src/main/java/com/sanha/moneytalk/feature/chat/ui/ChatScreen.kt
timestamp: 2026-09-07T00:00:00+09:00
status: draft
---

# Chat rendering/action

## 주요 Composable

| Composable | 역할 |
|---|---|
| `ChatScreen` | 분석 탭에서 기기 분석, 지난 대화, 질문 화면 사이를 이동하고 전송·변경을 확인 |
| `ChatRoomView` | 메시지 목록, 입력창, 전송/retry 처리 |
| `ChatRoomListView` | 세션 목록, 세션 선택/삭제/제목 표시 |
| `GuideQuestionsOverlay` | 추천/가이드 질문 overlay |
| `ChatBubble` | 사용자/AI 메시지 bubble |
| `TypingIndicator` | 응답 생성 중 표시 |
| `RewardAdDialog` | AI 크레딧 부족 시 보상형 광고 안내 |
| AI 오류/Retry 상태 | App Check, service disabled, 모델 호출 실패를 메시지와 재시도로 안내 |

## 액션 연결

- `AnalysisDashboard`에서 요약을 누르면 근거 행을 확인한다. 원결제와 환불은 각 거래의 상세 화면으로 연결한다.
- `ChatViewModel.sendMessage()`가 기기 조회와 온라인 전송을 구분한다. `confirmOnlineRequest()`까지 원격 요청을 보류한다. `ChatChangeDialog`는 각 변경을 기본 미선택으로 표시한다.
- retry는 마지막 실패 질문과 `RetryButton` action을 확인한다.
- 세션 삭제/선택은 `ChatRoomListView`와 `ChatRepository`를 같이 본다.
- 채팅방의 상단 뒤로가기와 시스템 뒤로가기는 모두 `ChatViewModel.exitChatRoom()`으로 연결한다. 시스템 뒤로가기 handler는 `uiState.isInChatRoom`일 때만 활성화한다.
- reward ad dialog는 [budget-credit-monetization/README.md](../../budget-credit-monetization/README.md)를 같이 본다.
- 사용자 API key 입력 dialog는 제거됐다. AI 사용 가능 여부는 `GeminiConfigProvider`와 Firebase AI Logic 호출 결과가 결정한다.
- App Check 인증 실패는 `chat_app_verification_failed`의 한국어 안내를 표시하고 기존 retry 상태를 유지한다. query analyzer 인증 실패 뒤 같은 질문에서 final answer를 다시 호출하지 않으며, 일반 분석 오류의 fallback은 유지한다.

## 기능별 파일 경계

- `ChatScreen.kt`는 ViewModel을 구독하는 화면 진입점이고, `ChatRoomView.kt`는 값과 콜백만 받는 채팅방 렌더링이다.
- `GuideQuestionsOverlay` → `ChatGuideQuestions.kt`, `ChatBubble` → `ChatMessageBubble.kt`, `TypingIndicator` → `ChatTypingIndicator.kt`, `RetryButton` → `ChatRetryButton.kt`.
- `RewardAdDialog` → `ChatRewardAdDialog.kt`, `AiServiceUnavailableDialog` → `ChatServiceUnavailableDialog.kt`.
- 공개 Composable 이름·인자·실행 콜백은 유지한다. `ChatRoomListView.kt`의 `SessionItem`은 해당 목록의 단일 행 책임으로 같은 파일에 유지한다.

## 금융 UI 정리 (2026-09-08)

- 세션 목록 상단에는 텍스트가 있는 `새 대화` 버튼을 둔다. 기존 `chat_sessions`/`chat_start` 코치마크 target과 서비스 상태 확인 진입을 유지한다.
- 빈 목록은 소비 질문을 시작하는 목적을 짧게 설명하며, 세션 목록은 장식 테두리/그림자 없이 제목·갱신 시각·48dp 삭제 버튼으로 구성한다.
- 가이드 질문은 도입부와 카테고리별 목록으로 구분한다. 기존 11개 질문과 클릭 즉시 실행/서비스 불가 시 비활성 조건을 유지하며, 장식 이모지를 제거한다.
- 사용자 메시지는 약한 강조 배경, 응답은 기본 표면 배경으로 구분한다. 입력창/전송 버튼/AI 안내는 대비를 높이며, 선택 복사·굵은 글자 파싱·재시도·크레딧 및 광고 실행 경로는 그대로 유지한다.
- 확인 항목: 새 대화·기존 세션·앱/시스템 뒤로가기, 질문 목록 스크롤, 키보드 입력과 지우기, 큰 글자/어두운 화면, 서비스 불가 및 광고 안내 조건. 화면 탐색만으로 Gemini 요청을 만들지 않는다.
