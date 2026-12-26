---
type: reference
title: Screen Requirements Index
description: 화면별 핵심 요구사항과 담당 KB를 연결한다.
tags: [moneytalk, screen, requirements, ui]
resource: app/src/main/java/com/sanha/moneytalk/feature/
timestamp: 2026-09-09T00:00:00+09:00
status: draft
---

# Screen Requirements Index

> 기준: 흡수된 화면 요구사항 원문을 KB용으로 재구성

## 인트로/권한

| 화면 | 핵심 요구 | 담당 KB |
|---|---|---|
| Splash | 빠른 진입, 강제 업데이트/설정 cache 처리 | [onboarding](../onboarding/README.md) |
| Onboarding | 앱 가치 설명, SMS/알림 접근 안내 | [onboarding](../onboarding/README.md) |
| Permission | SMS 권한, 알림 접근 권한, 거부/재시도 처리 | [onboarding](../onboarding/README.md), [notification-ingestion](../notification-ingestion/README.md) |

## 하단 탭 4개

| 화면 | 핵심 요구 | 담당 KB |
|---|---|---|
| Home | 월 이동과 지출·수입 → 월 누적 추이와 비교 → 카테고리 3개와 전체 보기 → 고정지출 현황과 예정 최대 3건 → 오늘 합계·전체 내역. 필요 시 월 수집 | [home](../home/README.md), [home surface map](../home/package-reference/05-surface-map.md) |
| History | 월·날짜별 지출, 목록·달력/필터·정렬, 전체 기간 상호·금액·은행 검색, 직접 추가와 롱클릭 수정·삭제. `선택`에서 표시 거래 전체 선택·해제, 카테고리·고정·통계 일괄 변경 및 삭제 확인, 적격 지출의 인원별 내 지출 확인과 직접 반영, 선택적 공유 미리보기 | [history](../history/README.md), [filtering](../filtering/README.md) |
| Chat | 소비 분석 먼저 표시. 같은 카테고리의 기간별 증감, 미분류·중복·내 계좌 이체 후보, 선택형 질문과 지난 대화, 무료 기기 조회, AI 전송 확인·변경 미리보기, 광고와 크레딧 | [chat](../chat/README.md), [chat contract](../chat/05-system-contract.md) |
| Settings | 화면 설정, 월 시작일/예산, AI 크레딧, 데이터 관리, 카테고리/거래처/SMS 설정, 백업/복원, 앱 정보 | [settings](../settings/README.md), [settings menu map](../settings/package-reference/05-menu-map.md) |

## 상세/편집 화면

| 화면 | 핵심 요구 | 담당 KB |
|---|---|---|
| Category Detail | 홈 카테고리 행에서 진입, 월간 추이, 해당 카테고리 목록, 클릭 상세 편집·롱클릭 단건 수정/삭제 | [category-detail](../category-detail/README.md) |
| Transaction Edit | 신규/기존 지출/수입 편집, 금액/가게/카테고리/메모/고정/통계 제외, 동일 거래처 적용. 저장된 적격 지출의 상세 본문 하단 `1/N 정산`은 미저장 수정이 없는 경우 한 건 정산으로 진입한다. 인원 선택 후 부분 정산 잔여액을 포함한 내 지출을 확인하고 공유 없이 반영할 수 있다. 반영 후 내 지출과 원결제액·인원을 함께 표시하고 하단에서 재정산·정산 취소를 제공한다. 기존 false 규칙도 보존·해제 가능하며 전체 적용 상태의 스위치 OFF는 false 값 적용 | [transaction-edit](../transaction-edit/README.md), [transaction-mutation](../transaction-mutation/README.md) |
| Transaction Detail List | 날짜별 거래, 전면 알림의 미확인 결제 묶음 또는 카테고리·가게별 월 누적 내역. 지출/수입 카드, 상세 편집·롱클릭 단건 수정/삭제 | [transaction-list](../transaction-list/README.md) |
| SMS Settings | 제외 키워드, 차단 발신자, 신규 파싱 입력 제외 | [sms-settings](../sms-settings/README.md), [filtering](../filtering/README.md) |
| AI Credit | 잔액, 최근 원장, 광고 충전 진입, feature gate | [ai-credit-screen](../ai-credit-screen/README.md), [budget-credit-monetization](../budget-credit-monetization/README.md) |
| Weekly Evidence | 브리핑과 같은 두 7일·기준 시각·시간대·고정 제외, 전체/category 범위, 초기 기간 탭, 날짜별 거래·합계와 기존 편집·롱클릭 | [home](../home/package-reference/03-rendering-action.md) |
| Category Review | 설정에서 전체 기간 미분류 직접 확인, 같은 노출 기준의 건수, 기존 거래 편집과 동일 거래처 적용, 로딩/실패/빈 상태와 복귀 갱신. 자동 분류는 별도 실행 | [settings](../settings/package-reference/03-rendering-action.md), [transaction-edit](../transaction-edit/README.md) |
| Category Settings | custom category 추가/수정/삭제/재정렬 | [category-settings](../category-settings/README.md), [category-classification](../category-classification/README.md) |
| Store Rule Settings | 거래처 규칙 추가/편집/삭제, 카테고리/고정/통계 제외 소급 적용 | [store-rule-settings](../store-rule-settings/README.md) |

## 글로벌 요구

- 시스템 시작 화면, 앱 인트로와 첫 안내는 진녹색 배경에 지갑·영수증·체크를 사용한다. 상태바 알림과 작은 지갑 아이콘은 체크 없이 단색으로 구분한다.

| 영역 | 핵심 요구 | 담당 KB |
|---|---|---|
| 디자인 시스템 | 기존 팔레트의 Material 3 배경/표면, 의미 색상과 금액 위계, 공통 카드/탭/설정 row, 큰 글자 대응 | [ui-map](../ui-map/README.md), [금융 UI 기준](../project-context/05-finance-ui-design-system-20260908.md), [사용성 감사](../project-context/06-finance-ux-plan-20260908.md), [통합 검증](../project-context/07-finance-ui-validation-20260908.md) |
| 데이터 새로고침 | 거래/카테고리/설정 변경 후 화면 refresh event | [data-refresh](../data-refresh/README.md) |
| 전역 스낵바 | 장기 작업/실패/성공 피드백 | [app-shell](../app-shell/README.md) |
| SMS 즉시 저장 + 앱 노티 표시 | 실시간 저장 후 거래 알림 표시/숨김, 본문 클릭 편집 진입, 지출은 통계 제외/삭제·수입은 삭제 액션으로 단건 처리 | [notification-display](../notification-display/README.md), [filtering](../filtering/README.md) |
| 설정 → 데이터 관리 → 전면 소비 알림 | 기본 꺼짐, 켰을 때 전체 지출 기본. 카테고리/가게명 기준과 대상 선택, 이달 횟수만·금액만·둘 다(기본), 해당 월 누적 내역 보기, 배경과 미리 보기. 직접 닫을 때까지 유지한다. 수신 전화 화면이 기존 결제 화면을 덮어도 닫거나 다시 열지 않는다. 통화 중 새 결제는 통화 종료 후 같은 화면에 합친다. 잠금 중에는 결제 정보를 숨긴다. 잠금을 풀면 통화 여부를 확인한 뒤 미확인 건을 단건 상세 또는 합계·목록으로 표시한다. 팝업에서 연 단건 상세·묶음 목록·월 누적 내역은 뒤로 한 번 가면 홈 탭을 표시한다. 대기를 건너뛰어도 거래는 유지한다. 배경은 시스템 바 뒤까지 채우고 조작부는 안전 영역 안에 둔다. 다른 앱 위에 표시 권한 필요. 앱 알림 접근은 선택 | [notification-display](../notification-display/01-feature-flow.md), [settings](../settings/package-reference/05-menu-map.md) |
| SMS 파싱 파이프라인 | batch/instant SMS, regex/vector/LLM, coverage | [sms-parsing](../sms-parsing/README.md), [sms-pipeline](../sms-pipeline/README.md) |
| 카테고리 분류 | 4-tier 자동 분류, 사용자 수정 학습 | [category-classification](../category-classification/README.md) |
| Room DB | schema/migration, finance data repository | [finance-data](../finance-data/README.md) |

## 로컬 기능의 표시·저장 계약

- 홈에서 이미 고정 표시한 거래는 최근 두 달 연속 기록을 우선해 예상한다. 변동 관리비와 통신비는 마지막 납부액으로 추정해 정액과 구분한다. 고정지출 현황 본문은 목록만 스크롤하며, 상단 손잡이로 창을 끌어내린다. 보험료 펼침 상태는 창이 열린 동안 기간·보험사·결제수단별로 유지한다.
- 현재 월 홈의 고정지출 추천은 최소 3개월 연속의 반복을 근거로 제시한다. 같은 보험사라도 금액별로 검사하고 회선 번호가 다른 통신비는 합치지 않는다. 전체 보기에서는 같은 보험사와 카드의 여러 건을 묶어 합계와 전월 동일 금액 건수를 표시하고 원거래별로 펼친다.
- 추천 확인 시 개별 거래와 향후 자동 적용은 기본 미선택이다. 자동 문구 적용은 선택한 거래처·카드·일자·유형과 필요한 금액 조건 안에서만 허용한다. 모호한 가게의 AI 검토는 별도 동의 후 가게별 한 번이며 자동 등록과 독립적이다.

- 소비 분석은 지난달 같은 기간과 현재 기간의 금액을 날짜·색·도형으로 구별한다. 증가와 감소, 지난달에만 있던 항목를 보여준다. 비교 자료가 부족하면 차액을 단정하지 않는다. 큰 글자는 기간을 세로로 표시한다.
- 지출은 원결제에서 더치페이 타인 몫만 뺀 금액이다. 모든 탭에서 과거 환불 행을 목록과 집계에서 제외하고 원결제 금액은 그대로 유지한다.

- 기존 녹색 카드와 `displayMedium` 흰 지출액, 수입 보조 줄을 유지한다. 화면 좌우 및 목록 간격 16dp, 시스템 영역 아래 6dp, 월 선택기 아래 10dp다. 그래프·카테고리·고정지출은 카드로 구분하고 오늘 거래마다 원래 테두리 카드를 쓴다. 문자 확인과 주간 비교는 홈에서 제외한다. 설정 → 문자 설정 → 문자 분석에서 문자·이체 확인으로 들어간다.
- 문자 관리와 분석에서 내 계좌 이체 후보를 연다. 문자 시각과 양쪽 금액·상대를 확인하고 사용자가 묶은 두 내역만 합계에서 제외한다. 중복 후보는 추가 확인하며 거절·해제를 되돌릴 수 있다. 가계부에서는 두 행을 이체 필터로 보고 검색할 수 있다.
- 월 누적 그래프는 월 합계 바로 아래다. 전월 같은 시점 대비 차액을 먼저 보여준다. 당월은 오늘까지만, 전월은 같은 날 이후에도 흐리게 끝까지 그린다. 흐린 구간은 전월 실적이다. 전월이 더 짧으면 전월 전체 기준임을 밝히고 차트 끝을 연장하지 않는다. 범례를 눌러 전월·3/6개월 평균·예산 선을 선택한다.
- 차트 비교는 당월 오늘까지 같은 경과일, 과거 월 각 월 전체 기준이다. 미래 날짜 거래는 당월 차트 금액·주 곡선에서 제외하지만 Hero·예산·카테고리는 월 전체 기록을 사용하므로 값이 다를 수 있다. 현재/전월 수집 미완료나 배열 부재는 많음/적음 평가 대신 안내하고 미완료 전월 선은 숨긴다. 실제 전월 0원은 금액 차이로 비교하며 앱의 수집 완료를 실제 금융 기록의 완전성으로 단정하지 않는다.
- 차트 날짜 선택은 회계 시작일을 전달하는 활성 Home 페이지에서만 사용한다. index 1은 실제 회계 시작일이며 `M월 d일 · 기간 N일차 누적`을 표시한다. 시작 0원인 index 0은 날짜로 선택하지 않는다. CategoryDetail의 기본 null과 기존 Canvas 오버로드는 유지한다.
- 선택 금액은 켜진 전월·3/6개월 평균·예산선과 주 곡선의 원본 `Long`이다. 꺼진 선·애니메이션용 값은 생략하고 실제 0원은 보존한다. 당월 오늘 이후 금액은 생략하고 오늘까지만 표시한다는 안내를 두되, 같은 경과일의 전월·평균·예산 지점이 있으면 조회한다. 짧은 전월은 실제 마지막 지점 뒤로 연장하지 않는다. 이 날짜별 조회는 기존 요약 비교의 짧은 전월 마지막 값 제한과 구분한다.
- 홈 차트의 모든 선은 끝점과 비교일에 별도 도형을 덧그리지 않는다. 탭하거나 길게 눌러 좌우로 움직이면 선 뒤의 세로 가이드와 아래 금액을 갱신한다. 롱프레스 전에는 부모 세로 스크롤과 가로 월 pager를 보존한다. 금액 패널은 차트 아래에 표시해 차트 위치를 유지하고, 지출 금액 빨강과 곡선별 점 색상을 구분한다. 손을 떼어도 선택을 유지하며 닫기·월/회계 시작일 변경·페이지 비활성화로 초기화한다. 조회만으로 DB 저장·새 AI 호출을 만들지 않는다.
- 카테고리는 기본 3개, 전체 펼침과 카테고리 상세를 제공한다. 이번 회계월의 전체·납부 완료·남은 예상액 아래에 오늘부터 기간 말까지 예정된 첫 3건을 표시한다. 4건 이상이면 전체 예정 건수와 표시 건수를 함께 적는다. 카드와 전체 보기 버튼은 같은 상세 창을 연다.
- 오늘 내역은 현재 회계월에만 최신순으로 전부 표시한다. 제목 옆 지출 합계에는 통계 포함 거래만 반영한다. 누르면 상세 편집, 길게 누르면 빠른 작업을 연다.
- 기본 화면에서 스크롤 없이 월 지출과 전월 차이, 상위 카테고리를 확인할 수 있게 한다. 글씨를 키우면 줄바꿈과 스크롤을 허용한다.
- 고정지출 전체 보기의 세 금액을 누르면 각각 전체·납부 완료·남은 고정지출 목록을 표시한다. 납부액은 정산 반영 후 지출이며 남은 금액은 오늘부터 기간 말까지의 예상액이다. 기한이 지난 미확인 건은 합계에서 빼고 홈에는 건수만, 상세 전체 보기에는 해당 내역을 따로 표시한다. 다음 기간 예상은 구분하여 표시하고 이번 기간 합계에서 제외한다. 상세에서는 납부가 확인된 개별 건의 날짜와 상태만 녹색으로 강조한다.
- 실제 납부가 확인되면 이전 표기 때문에 중복 예상하지 않는다. 고정 미지정 거래를 자동 매칭한 경우 이전 거래처와 일치 근거를 보여주고 실제 납부 거래를 연다. 원장과 고정 설정은 바꾸지 않는다. 전체 보기의 지난달 비교는 수집 완료 시 같은 일수의 납부액만 날짜와 두 막대로 표시한다. 비교 구간에 결제 미확인 건이 있으면 확인된 금액만 표시하고 증감을 단정하지 않는다. 미래 거래 삽입·예산 차감·새 알림을 만들지 않는다.
- 홈 누적 지출의 당월·전월 곡선은 소비 분석과 고정비 비교의 청록·보라 계열을 따른다. 선택 지점과 범례도 해당 색으로 구분하며 금액의 지출색은 유지한다.
- 거래 롱클릭은 화면 중앙의 작은 작업 메뉴로 표시한다. 거래명·닫기 X 아래 구분선과 아이콘을 곁들인 세로형 `수정`·`삭제` 행을 두고, 행 전체를 누를 수 있게 한다. 삭제만 위험 색상으로 구분하며 수정은 유형과 ID를 보존해 기존 편집 화면을 연다. 삭제는 별도 확인에서 거래명·금액을 보여준다. 메뉴 닫기의 데이터 불변, 수입·지출 ID 구분, 삭제 중 닫기와 중복 동작 차단, 삭제 원문 재수집 방지를 확인한다.
- 새 브리핑/예상 계산은 AI 요청·광고·크레딧 차감을 만들지 않는다. 사용성 효과와 운영 비용/광고 지급의 검증 범위는 [제품 개선 검토](../project-context/04-product-improvements-20260908.md)를 본다.
- 내역의 필터 진입은 활성 필터가 있어도 유지한다. 상태 문구를 눌러 초기화하지 않으며 별도 X만 초기화한다. 시트에서 닫기는 임시 변경을 버리고 적용은 기존 조건과 선택 결과를 전달한다.
- 공용 거래 카드는 거래명·금액을 우선 표시하고 일반 지출은 빨강, 일반 수입은 라이트 파랑·다크 초록과 부호를 사용한다. 통계 제외 금액은 보조색으로 표시한다. 큰 글자·좁은 화면·긴 금액은 세로로 배치하고 고정/통계 제외는 별도 상태줄로 보존한다. 홈 전용 카드는 원래 지출 색상·카테고리 칩과 메타데이터 줄바꿈을 사용하면서 금액 세로 배치와 수정/삭제 계약을 유지한다. 달력은 글자에 맞게 셀 높이를 늘리고 세로 스크롤을 허용한다.
- 하단 탭은 표준 아이콘과 label로 구성하며 기존 route/재클릭/키보드 표시 정책을 보존한다. 카테고리 관리의 유형 선택은 공통 세그먼트 탭을 사용한다. 채팅의 질문·서비스 상태·답변 한계, 설정의 권한 안내와 삭제 확인을 UI 정돈 과정에서 숨기지 않는다.

## 변경 시 체크

1. 화면 요구사항을 수정하면 담당 화면 KB의 `package-reference/**`도 같이 업데이트했는가?
2. 화면 진입점, intent extra, Activity open 계약이 실제 코드와 맞는가?
3. 필터/통계 제외/카드 숨김 정책이 화면별 합계와 노티 표시까지 일관되게 적용되는가?
4. Composable 이름이나 계층이 바뀌면 [../ui-map/01-screen-composable-index.md](../ui-map/01-screen-composable-index.md)를 같이 갱신했는가?

## 개발 가능성 감사

- 전체 화면 KB가 실제 수정 진입에 충분한지 확인하려면 [02-screen-development-audit-plan.md](02-screen-development-audit-plan.md)를 먼저 본다.
- 현재 화면별 판정은 [03-screen-development-readiness-audit.md](03-screen-development-readiness-audit.md)에 둔다.

- 현재 회계월 카테고리와 오늘 내역 사이에 고정지출 카드를 둔다. 예정이 없어도 납부·미확인 또는 다음 기간 예상이 있으면 상세 진입을 유지한다. 모두 없거나 과거 월이면 숨긴다. 전체 보기에서 근거 거래를 열며 홈 하단 여백은 80dp다.

- 주요 금액은 기존 의미 색상을 따르고, 보조 글자는 다크 모드 대비를 높인다. 공통 수입은 라이트 `#137FEC`·다크 `#3AC977`, 지출은 공통 `#EF4444`다. 홈 그라데이션의 큰 금액은 흰색, 수입은 흰색 80%, 점은 흰색 50%다. 통계 제외 금액은 보조색과 태그로 구분하고 고정 태그는 Coral을 사용한다. 편집은 지출 `FriendlyMoneyColors.Coral`, 수입 `FriendlyMoneyColors.Mint`, 이체 `FriendlyMoneyColors.Sky`를 사용한다. 기능·배치·차트 비교선은 유지한다. 이번 색상 복원의 실행 결과는 [후속 통합 검증 기록](../project-context/08-home-ledger-ux-validation-20260909.md)의 색상 복원 절을 따른다.

- 가계부의 제목·월 요약은 내역 스크롤에 따라 접히고 목록·달력·필터는 한 줄에 남는다. 좁은 화면/큰 글자는 도구 행을 가로로 스크롤할 수 있으며 터치 영역을 줄이지 않는다. 활성 필터의 짧은 조건명과 전체 접근성 설명, 별도 초기화 X를 유지한다. 월 변경·검색 전환·탭 재클릭·맨 위로 이동하면 요약도 복원한다. 검색 중에는 목록을 표시하고 종료하면 기존 보기 모드로 돌아간다.
