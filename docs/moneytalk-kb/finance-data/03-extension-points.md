---
type: extension-points
title: Finance Data Extension Points
description: Finance Data의 확장 지점과 변경 시 주의할 계약을 정리한다.
tags: [moneytalk, finance-data, extension]
resource: app/src/main/java/com/sanha/moneytalk/core/database/
timestamp: 2026-07-03T16:30:00+09:00
status: draft
---

# 03 Extension Points

| 확장 지점 | 파일 | 주의 |
|---|---|---|
| 신규 저장 모델 | `core/database/entity/*`, `AppDatabase.kt` | DB version과 migration 필요 여부를 먼저 판단한다. |
| 신규 DAO query | `core/database/dao/*Dao.kt` | Repository와 ViewModel 사용처를 함께 갱신한다. |
| Repository API | `feature/home/data/*Repository.kt`, `core/database/*Repository.kt` | UI refresh event 또는 기존 도메인 state 영향 확인 |
| AI 크레딧 | `AiCreditRepository.kt`, `AiCreditDao.kt` | 원장과 잔액 일관성 확인 |
| 카테고리/거래처 분류 | `CategoryClassifierServiceImpl.kt`, `StoreRuleRepository.kt` | 기존 거래 소급 적용 여부 확인 |

## 1/N 정산 확정과 내 소비 반영

[상세 단건 정산](../transaction-edit/package-reference/03-rendering-action.md)과 [내역에서 다중 선택](../history/package-reference/03-rendering-action.md)은 같은 정산 편집 화면을 사용한다. 공유·복사·편집·뒤로 가기는 정산을 기록하지 않는다. 사용자가 **가계부에 내 몫 반영 → 반영하기**를 선택한 경우에만 가계부의 지출이 바뀐다.

### 한 거래에서 구분할 금액

| 값 | 의미 |
|---|---|
| 원결제액 P | `ExpenseEntity.amount`. 카드 승인·원거래 확인에 쓰는 금액 |
| 정산 가능액 N | P에서 이미 연결되어 확정된 환불을 뺀 잔여액 |
| 정산 대상액 E | 사용자가 함께 나누기로 한 금액. 확정 조건은 `0 < E ≤ N` |
| 내 분담 M | E 중 나에게 배정된 원 단위 금액. 미참여 시 0원 |
| 내 소비 C | `(N − E) + M`. 나누지 않은 금액은 내가 부담한다. |
| 받을 금액 T | `E − M`. 모든 친구의 분담 합계이며, 입금되기 전에도 `C + T = N`이다. |

예를 들어 80,000원을 카드로 결제하고 환불 없이 60,000원만 나 포함 3명이 나누면, 나누지 않은 20,000원과 내 분담 20,000원을 합쳐 **내 소비는 40,000원**, 받을 돈은 40,000원이다. 거래 상세는 내 지출과 원결제액을 모두 표시한다.

### 저장과 복원

- `SplitBillLedger.apply`는 정산 편집 화면에서 확인한 거래 ID, 원본 행 전체, 표시 조건과 연결 환불을 Room 쓰기 트랜잭션에서 다시 대조한다. 한 건이라도 달라지면 전체 작업을 취소한다. 대상액이 환불 차감 잔액을 초과하면 텍스트 공유만 가능하다.
- Room v12의 `expenses`에 `split_target`(E), `split_mine`(M), `split_people`(해당 거래 참여 인원)을 저장한다. 세 열이 모두 NULL이면 정산이 없다. `ExpenseEntity.amount`와 거래 키는 그대로 둔다. 별명과 공유 문구는 저장하지 않는다.
- 다시 정산할 때도 원금과 연결 환불을 기준으로 계산한다. 반영하면 같은 행의 기존 정산을 교체한다. 상세의 **정산 취소 → 되돌리기**는 그 거래의 정산만 없앤다. 원금이나 거래 유형을 바꾸려면 먼저 정산을 취소한다.
- `ExpenseDao.insertIngested`와 중복 정리는 정산 행을 보호한다. JSON 백업에 정산 정보를 포함하고 잘못된 금액은 복원에서 무시한다. 기존 CSV의 결제 금액 열은 원금이다.

### 집계와 환불

- 결제일의 지출은 `ExpenseEntity.spendingAmount = P − (E − M)`이다. `ExpenseDao`의 기간·일·월·카테고리 합계도 같은 식을 쓴다. 홈의 총결제는 원금이며 지출 요약에 정산 차감을 구분해 표시한다. 내역·달력·카테고리·예산·분석은 조정된 지출을 사용한다. 숨김 카드와 통계 제외 조건을 유지한다.
- 환불일에는 `RefundLedger.adjustments()`가 음수 조정 한 건을 만든다. 조정 복사본의 정산을 지워 두 번 차감되지 않도록 한다. 원금 20,000원, 연결 환불 2,000원, 2인 균등 분담이면 결제일 11,000원과 환불일 −2,000원으로 순지출은 9,000원이다. 정산 후의 잔액을 넘는 환불은 먼저 해당 거래의 정산을 취소하고 연결한다.
- 정산 반영·취소 시 `DataRefreshEvent`로 집계를 갱신한다. 입금 예정 수입은 자동으로 만들지 않는다. 이후 실제 입금 문자는 기존 수입 분류를 따르며 정산과 자동 연결되지 않는다. 수입 중복을 피하기 위한 입금 연결은 별도 과제다.
