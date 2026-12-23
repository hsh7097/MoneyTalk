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

현재 1/N 정산은 선택한 거래의 사본으로 계산·미리보기·공유를 제공한다. 공유 창을 열거나 닫아도 정산 내역과 입금은 기록하지 않는다. 아래는 내가 전액 결제한 거래에서 사용자가 **정산 확정**을 선택한 뒤 내 소비에 반영하는 후속 제안이다. 기존 흐름은 [거래 상세](../transaction-edit/package-reference/03-rendering-action.md)와 [내역에서 다중 선택](../history/package-reference/03-rendering-action.md)에 정리돼 있다.

### 한 거래에서 구분할 금액

| 값 | 의미 |
|---|---|
| 원결제액 P | `ExpenseEntity.amount`. 카드 승인·원거래 확인에 쓰는 금액 |
| 정산 가능액 N | P에서 이미 연결되어 확정된 환불을 뺀 잔여액 |
| 정산 대상액 E | 사용자가 함께 나누기로 한 금액. 확정 조건은 `0 < E ≤ N` |
| 내 분담 M | E 중 나에게 배정된 원 단위 금액. 미참여 시 0원 |
| 내 소비 C | `(N − E) + M`. 나누지 않은 금액은 내가 부담한다. |
| 받을 금액 T | `E − M`. 모든 친구의 분담 합계이며, 입금되기 전에도 `C + T = N`이다. |

예를 들어 80,000원을 카드로 결제하고 환불 없이 60,000원만 나 포함 3명이 나누면, 나누지 않은 20,000원과 내 분담 20,000원을 합쳐 **내 소비는 40,000원**, 받을 돈은 40,000원이다. 거래 상세의 원결제액은 80,000원이다. 카드 사용액·승인 내역은 실결제와 카드 취소를 따르며 친구의 분담이나 송금으로 줄이지 않는다. 카드사별 혜택 인정 실적은 상품별 정책이 별도로 필요하다.

### 확정·변경과 저장

- 정산 편집과 미리보기는 초안이다. **정산 확정**에서 각 결제의 원본·환불·표시 자격과 현재 정산 버전을 다시 읽고 한 트랜잭션으로 반영한다. **카카오톡 공유**와 **복사**는 독립 동작이다. 이 제안에서 확정은 입금 완료를 의미하지 않는다.
- 정산 그룹에는 UUID·버전·상태·확정 시각, 멤버에는 그룹 내 고정 ID·별명·배분 순서를 둔다. 각 정산 거래에는 그룹 ID·원거래 ID·확정 당시 P/N·E, 분담에는 거래별 참여자 ID·배정액을 저장한다. 기존 `calculateSplitBill`과 같은 순서로 나머지 1원을 배분하고, 확정 결과를 거래별로 재현할 수 있게 한다. 별명이 같거나 바뀌어도 ID로 구분한다.
- 같은 원거래에 활성 정산은 한 건만 허용한다. 같은 상호·금액의 다른 결제는 별개다. 중복 확정·재시도는 기존 건을 반환하고, 다른 화면이 먼저 수정했으면 재확인한다. **정산 변경**은 버전을 올려 기존 조정을 교체한다. **정산 취소**는 조정을 해제하고 해당 거래의 소비를 일반 순지출로 되돌린다.
- 상세는 원결제액을 주 금액으로 유지하고 그 아래에 `정산 대상 60,000원 · 3명 / 내 분담 20,000원 / 나누지 않은 금액 20,000원 / 내 소비 40,000원 / 받을 금액 40,000원`을 표시한다. **원거래 수정**과 **정산 변경·취소**를 구별한다.

### 집계별 반영 지점

아래 경로는 `app/src/main/java/com/sanha/moneytalk/` 기준이다. 소비 통계는 동일한 원거래에 대한 확정 T를 원결제일에 **한 번만** 차감하는 공통 계산을 사용한다. 현재의 취소·환불 조정은 환불일 기준으로 유지한다. N으로 줄인 금액을 기간 합계에 넣고 환불 조정을 또 차감하면 환불이 두 번 반영된다.

| 대상 | 현재 코드와 후속 적용 |
|---|---|
| 홈·예산·누적 차트 | `feature/home/ui/HomeViewModel.kt`의 `loadPageData`가 총결제와 환불 반영 통계를 구분한다. 월·오늘·지난달 비교·카테고리·예산 사용액에는 같은 소비 계산을 쓴다. |
| 내역·달력·카테고리 상세 | `feature/history/ui/HistoryViewModel.kt`의 월·일 합계, `feature/categorydetail/ui/CategoryDetailViewModel.kt`의 월합·누적 차트에 적용한다. 원거래 행은 원결제액, 정산된 행은 내 소비를 별도 표기한다. 숨김 카드·통계 제외·기간 필터는 원거래 기준으로 유지한다. |
| 카드·결제 알림 | `core/appfunctions/MoneyTalkChatAppFunctionReader.kt`의 `getExpensesByCard`는 개별 결제 조회다. `feature/spendingalert/SpendingAlertPolicy.kt`의 결제 건수·금액도 기존 승인/환불 기준을 사용한다. 친구 몫을 차감하면 카드 사용 합계와 승인 알림 의미가 달라진다. |
| AI·조회 API | `core/appfunctions/MoneyTalkFinanceSummaryReader.kt`, `MoneyTalkChatAppFunctionReader.netSpending`, `feature/chat/data/ChatAnalyticsCalculator.kt` 및 `core/database/dao/ExpenseDao.kt`의 기간·카테고리·보유카드 합계 호출자를 구분한다. ‘내 소비’ 질문은 조정 후, ‘얼마를 결제했나’는 원거래 기준으로 응답한다. |
| 화면 갱신 | 확정·변경·취소 후 Room 변경 통지와 `core/util/DataRefreshEvent.kt`로 홈·내역의 이전 월 캐시와 상세를 함께 갱신한다. 친구의 입금 예정액은 홈 수입과 잔액에 가산하지 않는다. |

### 원거래 변경·입금·복원

- 원결제 금액·유형 또는 연결 환불액이 변하면, 해당 정산 행을 **재확인 필요**로 표시한다. 제안 기본값은 그 행의 소비 조정을 일단 해제하고 새 N/E·분담을 보여 준 뒤 재확정하는 것이다. 미연결 환불이나 환불 예정 알림으로 N을 바꾸지 않는다. 전액 환불·삭제된 행은 집계에서 제외하고 같은 그룹의 나머지 유효 거래만 합산한다. 확정 월과 환불 월이 다르면 두 기간을 모두 다시 계산한다. [환불 계약](../../../app/src/main/java/com/sanha/moneytalk/core/refund/RefundLedger.kt)
- 앱 알림이 SMS 정본으로 바뀌는 경우에도 원결제 **행 ID**를 기준으로 연결을 유지한다. 명시적 원거래 삭제에서는 같은 트랜잭션에서 정산 연결을 해제한다. `ExpenseDao.insertIngested`의 정본 교체에는 SQLite `REPLACE` 경로가 있으므로 삭제 연쇄로 정산 연결까지 사라지지 않도록 갱신 방식과 FK를 함께 검증한다.
- 실제 송금은 기존 입금 거래로 한 번 기록한다. 향후 입금 확인을 지원한다면 사용자가 기존 입금을 직접 선택해 정산과 연결하고, 해당 배분액을 소득 통계에서 제외해 정산금 회수로 구분한다. 예시에서 친구가 보낸 40,000원은 수취 현금 40,000원이며 이미 계산한 내 소비 40,000원을 더 줄이지 않는다. 일부·여러 번 입금은 연결액만 미수에서 차감하고 동일 입금액을 중복 배정하지 않는다. 미연결 입금의 성격은 자동 판정하지 않는다.
- 후속 Room 마이그레이션은 정산이 없는 기존 거래에 현재 계산값을 보존해야 한다. `DataBackupManager`와 `SettingsBackupService.restore`는 복원 시 거래 행 ID를 새로 부여한다. 백업에는 그룹 UUID와 원거래 참조(백업 내 거래 키)를 포함하고, 거래 복원 후 새 행 ID로 변환한다. 참조가 없거나 모호하면 소비에 반영하지 않고 재연결 대상으로 둔다. 구버전 백업은 정산 0건으로 읽으며, 같은 백업을 두 번 적용해도 조정은 한 번뿐이어야 한다. [백업·복원 동작](../backup-restore/01-feature-flow.md)

상세 화면 배치는 두 가지를 검토한다. 원결제액 아래에 모든 정산 정보를 펼쳐 두면 부분 정산의 나머지 금액까지 한눈에 확인할 수 있다. 요약형은 같은 자리에 내 소비·받을 금액·참여 인원만 표시하고 눌렀을 때 대상액·내 분담·변경·취소를 보여 준다. 두 안 모두 원결제 금액을 가장 먼저 보여 주며 배치는 사용자가 선택한다.

**구현 전 사용자 결정**은 정산을 확정하면 바로 소비에 반영할지 또는 기록만 저장할 수도 있게 할지, 반영할 회계 기간을 정산 확정일과 원결제일 중 어디에 둘지(제안은 원결제일), 환불·원거래 수정 후 재확인 중 표시할 값(제안은 일반 순지출), 기존 입금과의 수동 연결을 같은 릴리스에 포함할지다. 승인 후에는 부분 정산·1원 나머지·나 미참여, 정산 수정과 취소, 월을 넘는 환불, 재수집·삭제·중복 복원에서 수식과 카드 사용액을 각각 검증한다.
