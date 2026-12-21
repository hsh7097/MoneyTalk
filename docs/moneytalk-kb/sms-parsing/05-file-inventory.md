---
type: file-inventory
title: 문자 파싱 File Inventory
description: 문자 파싱 기능 관련 파일 역할과 참조 시점을 인덱싱한다.
tags: [moneytalk, sms-parsing, file-inventory]
resource: app/src/main/java/com/sanha/moneytalk/
timestamp: 2026-07-03T17:10:00+09:00
status: draft
---

# 문자 파싱 File Inventory

| 파일 | 역할 | 언제 보는가 | 분류 |
|---|---|---|---|
| `MainViewModel.kt` | sync trigger, 파싱 호출, 저장, refresh orchestration | 기능 전체 변경 | 핵심 |
| `SmsSyncMessageReader.kt` | 동기화 범위 원본 읽기 래퍼 | 원본 누락 | 핵심 |
| `SmsReaderV2.kt` | SMS/MMS/RCS provider read | channel/provider 문제 | 핵심 |
| `MmsProvider.kt` | MMS 메시지·발신자·본문과 첨부 텍스트 조회 | 읽기 실패와 정상 빈 결과 구분 | 핵심 |
| `TransactionMessagePolicy.kt` | 거래 상태와 송금 방향 판정 | 거절·예정, 입금계좌 라벨 | 핵심 |
| `DepositDedupe.kt` | 문자와 앱 알림의 일반 입금 중복 판정 | 수신 순서, 계좌·잔액, 삭제 이력 | 핵심 |
| `SmsSyncCoordinator.kt` | batch parsing 외부 진입점 | 파싱 단계 순서 | 핵심 |
| `SmsIngestionWriter.kt` | 화면/백그라운드 공통 저장 및 보정 | 중복, 환불/수입 정본, 저장 건수 | 핵심 |
| `SmsFallbackQueue/Scheduler/Processor.kt` | 미확정 후보 영속화와 백그라운드 후속 처리 | 화면을 열어야 반영되는 지연 | 핵심 |
| `SmsPipeline.kt` | Vector/LLM fallback | 미매칭 처리 | 핵심 |
| `CategoryClassifierService.kt` | 저장 전/후 카테고리 분류 | 분류 누락 | 핵심 |
| `ExpenseRepository.kt` | 지출 batch insert/query | 저장 결과 문제 | 핵심 |
| `IncomeRepository.kt` | 수입 batch insert/query | 수입 저장 문제 | 핵심 |
| `DataRefreshEvent.kt` | 화면 갱신 이벤트 | 저장 후 화면 미반영 | 핵심 후보 |
