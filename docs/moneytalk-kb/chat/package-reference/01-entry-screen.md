---
type: package-reference
title: Chat entry/screen
description: 분석 탭 진입, 지난 대화와 질문 화면 전환 흐름을 설명한다.
tags: [moneytalk, chat, entry]
resource: app/src/main/java/com/sanha/moneytalk/feature/chat/ui/ChatScreen.kt
timestamp: 2026-09-07T00:00:00+09:00
status: draft
---

# Chat entry/screen

## 진입

```text
MainActivity.MoneyTalkApp
-> NavGraph(Screen.Chat.route)
-> ChatScreen() -> AnalysisDashboard()
```

## 화면 상태

- 분석 탭은 기본적으로 `AnalysisDashboard`에서 기기 내역을 보여준다. 질문하기와 지난 대화를 선택해야 대화 기능이 열린다. 방을 열기만 하면 새 대화가 저장되지 않는다.
- 채팅방 목록 UI는 `ChatRoomListView.kt`가 담당한다.
- 채팅방 내부 메시지/입력/가이드 질문은 `ChatRoomView.kt`와 기능별 `Chat*.kt`가 담당한다.
- 채팅방 내부의 시스템 뒤로가기는 `ChatScreen`의 `BackHandler`에서 상단 뒤로가기와 같은 `ChatViewModel.exitChatRoom()`을 호출해 진입했던 목록 또는 분석 화면으로 돌아간다. 목록에서는 분석으로 돌아가며, 분석 첫 화면에서 이 handler가 비활성화된다.

## 코치마크

- `ChatCoachMark.kt`의 기존 안내는 지난 대화 화면을 열 때만 해당 화면에서 보이는 대상에 표시한다.
- 공통 overlay와 screen seen 저장은 [coachmark/README.md](../../coachmark/README.md)를 본다.
