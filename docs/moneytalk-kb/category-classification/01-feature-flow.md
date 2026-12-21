---
type: feature-flow
title: 카테고리 분류 Feature Flow
description: 카테고리 자동/수동 분류와 학습 흐름을 설명한다.
tags: [moneytalk, category, flow]
resource: app/src/main/java/com/sanha/moneytalk/feature/home/data/CategoryClassifierServiceImpl.kt
timestamp: 2026-07-03T17:10:00+09:00
status: draft
---

# 01 Feature Flow

## 자동 분류 흐름

```text
storeName
→ StoreRule match
→ Room CategoryMapping
→ 개별 조회에서만 StoreEmbedding vector match
→ SmsParser/local keyword
→ StoreNameGrouper + 빌드별 원격 분류
→ CategoryRepository / StoreEmbeddingRepository 저장
```

수입은 유형·이체 판정과 출처·유형·설명별 과거 분류를 확인한 후 남은 항목만 요청한다. [거래처 재사용과 수입 분류 조건](06-classification-tiers.md)을 참조한다.

## 문자 수집과 분류 순서

```text
MainViewModel 또는 SmsFallbackProcessor
→ initCategoryCache() → SmsSyncCoordinator 처리
→ SmsIngestionWriter.write() → StoreRule, 기존 매핑, 키워드와 이체 판정
→ 지출과 환불·수입 저장 → 카드 등록 및 화면 갱신
```

앱 시작, 복귀, 새 문자 동기화와 수신 재시도에서는 `classifyStoreNamesInMemory(allowRemote = false)`를 호출한다. 가게 분류를 위해 서버 설정, 임베딩이나 Gemini를 기다리지 않는다. `MainViewModel`은 동기화 작업을 마치면 기존 `tryResumeClassification()`에서 남은 미분류를 정리한다. 수신 재시도 작업에서 남은 미분류도 이후 앱의 분류 재개 대상이다.

사용자가 직접 과거 월을 여는 `MANUAL_MONTH_UNLOCK`만 저장 전 원격 카테고리 분류를 허용한다. 활성 인터넷 경로가 없는 기기에서는 `GeminiConfigProvider.isAvailableForSync()`가 문자 보완 및 분류용 서버 설정 조회를 건너뛴다. 연결이 있고 원문 해석 자체에 원격 보완이 필요한 경우는 가게 카테고리 처리와 별개다.

## 사용자 수동 수정 학습

```text
History/Home action
→ CategoryClassifierService.updateExpenseCategory(...)
→ CategoryRepository mapping update
→ ExpenseEntity update
→ StoreEmbeddingRepository source=user 저장
→ 유사 가게명 전파
→ DataRefreshEvent.CATEGORY_UPDATED
```

## 수입 분류

```text
미분류 수입에서 환불과 연결된 내 계좌 이체 제외
→ 유형과 이체 판정
→ 출처·유형·설명별 같은 과거 분류 재사용
→ 남은 묶음만 GeminiCategoryRepository.classifyIncomeSources(...)
→ 수입 ID와 문맥, 미분류 상태를 다시 확인하고 반영
```
