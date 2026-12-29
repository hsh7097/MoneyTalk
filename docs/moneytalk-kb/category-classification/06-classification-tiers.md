---
type: reference
title: Category Classification Tiers
description: StoreRule, Room, Vector, Keyword, Gemini Batch로 이어지는 카테고리 자동 분류 계약을 설명한다.
tags: [moneytalk, category, classification, vector, gemini]
resource: app/src/main/java/com/sanha/moneytalk/feature/home/data/CategoryClassifierService.kt
timestamp: 2026-07-12T20:30:00+09:00
status: draft
---

# Category Classification Tiers

> 기준: 흡수된 카테고리 분류 원문과 project-context 카테고리 파트를 KB용으로 재작성

MoneyTalk의 지출 카테고리 분류는 가게명과 사용자 학습 데이터를 기준으로 점진적으로 비용이 낮은 경로부터 시도한다. 수동 수정 결과는 다음 자동 분류와 채팅 참조에도 반영된다.

## 개인 설치본과 OpenAI 분류에 동의한 Play 설치본의 처리 순서

1. 거래처 규칙, 정확 매핑과 키워드를 먼저 확인한다. 단건·증분 수집 시에는 가게명 임베딩 API를 기다리지 않는다.
2. OpenAI 경로는 기존 로컬 가게명 벡터 그룹핑과 일괄 전파를 건너뛴다. 배치에서 남은 가게만 [가게명 캐시](../embedding/02-data-contract.md)로 비교한다. 저장된 유효한 지출 카테고리를 참조하며 최신 수동 지정을 우선한다. 기타·미분류·자동 전파·벡터 추론 결과는 새 유사도 판단의 근거로 삼지 않는다.
3. 3-large 유사도 0.97 이상인 후보가 한 카테고리에 동의해야 한다. 한 이름이 다른 이름의 접두사인 경우 서비스가 다를 수 있어 전파하지 않는다. 결과를 `source=vector`로 저장한다. 0.97은 초기 보수적 기준이며 실사용 정확도를 측정한 수치가 아니다.
4. 남은 가게만 Luna High로 분류한다. 사용자 수정 시 이름 벡터는 재요청하지 않고 최신 매핑을 반영한다.

## 동의 전·철회 후의 Play 및 디버그 처리 순서

```text
storeName
-> Tier 0: StoreRule
-> Tier 1: Room exact mapping
-> Tier 1.5a: Vector best match
-> Tier 1.5b: Vector group majority
-> Tier 2: Local keyword
-> Tier 3: Gemini
-> CategoryMappingEntity / StoreEmbeddingEntity / ExpenseEntity 반영
```

## Tier별 계약

| Tier | 책임 | 비용 | 저장/학습 |
|---|---|---|---|
| 0 StoreRule | 사용자가 만든 거래처 규칙을 최우선 적용 | 무료 | 규칙에 category, fixed, stats 제외 값을 보존 |
| 1 Room exact mapping | 이미 확정된 `storeName -> category` 정확 매핑 조회 | 무료 | `CategoryMappingEntity` |
| 1.5a Vector best match | 개별 조회에서 가게명 임베딩 최고 매칭이 0.92 이상이면 자동 적용 | 기기 내 계산 | 성공 시 Room mapping으로 promotion |
| 1.5b Vector group majority | 0.88 이상 유사 가게 그룹의 다수결 카테고리 적용 | 1.5a 임베딩 재사용 | 분류 범위 확장, Room promotion |
| 2 Local keyword | `SmsParser.inferCategory()` 키워드 사전 매칭 | 무료 | `source=local` mapping 저장 |
| 3 원격 분류 | 미분류 가게를 그룹핑해 대표만 분류 | 제공자별 토큰 과금 | 정확 매핑 저장, 대량 그룹핑에서 계산한 벡터 저장 |

## 핵심 저장 모델

| 모델 | 역할 |
|---|---|
| `CategoryMappingEntity` | 가게명 정확 매핑. `source=local/gemini/luna/user/vector` |
| `StoreEmbeddingEntity` | 가게명 embedding, category, source, confidence, matchCount |
| `StoreRuleEntity` | 키워드 기반 category/fixed/stats 제외 규칙 |
| `CustomCategoryEntity` | 사용자 정의 카테고리 |

## 기기 내 모델의 유사도 기준

| 기준 | 값 | 의미 |
|---|---:|---|
| 자동 적용 | 0.92 | 유사 가게명 카테고리를 바로 적용 |
| 그룹 다수결 | 0.88 | 여러 유사 가게의 다수 카테고리로 분류 |
| 전파 | 0.90 | 사용자 수정 결과를 유사 가게에 전파 |
| 전파 confidence 하한 | 0.6 | 낮은 신뢰도 결과의 대량 전파 차단 |

숫자의 SSOT는 [../project-context/02-threshold-registry.md](../project-context/02-threshold-registry.md)와 `core/similarity/**` 구현체다.

## Local keyword 범위

`SmsParser.inferCategory()`는 식비/배달/카페/교통/쇼핑/구독/의료/운동/문화/교육/보험/생활/계좌이체 등 키워드 기반 분류를 담당한다. `배달`은 식비의 하위 leaf 카테고리이며, 카테고리별 화면/필터에서는 leaf로 분리하고 채팅에서 `식비`를 명시 조회할 때만 하위 포함 집계를 사용한다.

## 전면 결제 알림의 단건 분류

실시간 SMS와 금융 앱 알림은 `SmsInstantProcessor`에서 규칙에 맞는 지출을 저장한 뒤 전면 알림을 판단한다. 거래처 규칙과 Room의 정확 매핑을 우선하며, 규칙이나 매핑의 사용자 카테고리와 ‘기타’도 그대로 적용한다. 다음으로 파서·문자 키워드의 구체적인 분류를 사용한다. 이 단계가 비어 있으면 배치와 공유하는 `ExpenseMerchantRules`에서 구체적인 지출 업종이 있는 상호 키워드를 찾는다. 예를 들어 영문 NETFLIX는 추가 상호 규칙으로 ‘구독’이 된다.

마스킹된 이름이나 PG사명만으로 거래 유형이나 업종을 확정하지 않는다. 일반 앱 알림의 기본 ‘기타’와 사용자가 지정한 분류를 유지한다. 신규 지출만 전면 알림 후보가 된다. 상호 보강 결과로 앱 알림 행을 같은 결제의 SMS 정본으로 갱신하면 기존 분류·유형·이체 방향을 보존한다.

### 미분류 SMS 한 건의 원격 분류

- 단건 분류를 준비할 때 `prepareReceiptClassifier()`가 서버 운영 설정을 한 번 확인한다. 설정이 아직 수신되지 않았을 때의 최대 3초 대기는 한 시도에 한 번만 발생한다. 전송 직전에는 네트워크, 기기에 도착한 최신 설정과 티어, 원장의 변경 여부를 다시 검사한다. 확인 결과를 다음 거래에 재사용하지 않는다. 기기 인증, App Check, 사용 동의, 요청 제한은 각 제공자의 기존 검사를 유지한다.
- 신규 SMS 지출이 로컬 분류 후에도 미분류이면 저장과 최초 팝업 판정을 먼저 마친 뒤, 네트워크 연결이 필요한 기존 `SmsFallbackJobService`를 바로 예약한다. Android 12 이상은 신규 단건 분류 작업에 신속 실행(expedited)을 요청하며 할당량 거절 시 일반 지속 작업으로 한 번 다시 예약한다. 이전 Android와 파서 전용 요청은 일반 작업을 쓴다. 연결·OS 절전 및 실행 할당량·다른 분류 작업이 실제 실행 시각에 영향을 준다. 수신 콜백은 AI 응답을 기다리지 않는다. 파서가 미룬 단건을 재시도로 처음 저장한 경우도 같은 큐를 쓴다.
- 큐에는 원장 행 ID와 검증용 지문, 시도 횟수, 재표시가 필요한 경우의 수신 시각만 저장한다. 가맹점명이 안전하고 원장이 여전히 미분류인 지출만 처리한다. 차단 발신자·숨긴 카드·제외 키워드·이체·삭제 건은 건너뛴다. 지급액·문자 본문·카드·사용자 별칭·학습 예시는 전송하지 않는다. 모델 입력은 해당 상호와 기본 지출 카테고리 목록이다.
- 개인 설치 및 OpenAI 분류에 동의한 Play 설치는 등록/인증 확인을 거치는 기존 Luna 서버(`functions/classifier.js`의 `gpt-6-luna`, high)를 사용한다. OpenAI에 동의하지 않은 Play와 디버그는 운영 설정의 Firebase 카테고리 모델과 App Check 제한을 따른다. 분류 실패를 이유로 다른 제공자로 재전송하지 않는다.
- 전역 `ClassificationState`가 수집·분류·전체 삭제와의 동시 실행을 조정한다. 원격 요청 전과 응답 적용 시 원장·사용자 규칙·정확 매핑을 검사한다. 적용은 대상 ID 한 건과 해당 상호의 매핑에 한정한다. 일시적으로 분류를 시작할 수 없는 경우 OS 재시도 예산은 최대 3회다. 실제 단건 원격 호출 시도권은 호출 직전에 영구 큐에서 소비한다. 무응답·인증 거부·할당량 부족 또는 중간 프로세스 종료 후 같은 단건 요청을 반복하지 않는다. 미분류 데이터는 기존 앱 분류 재개 대상에 남는다.
- 최초 판정에서 선택한 카테고리와 미분류가 달라 팝업이 제외된 경우에만, 분류 적용 후 현재 설정 및 신선도 범위 안에서 전면 팝업을 한 번 재확인한다. 이미 띄운 결제나 기한이 지난 결제는 재표시하지 않으며 상단 알림도 다시 보내지 않는다.

## 학습 범위와 원격 요청

- 수신 즉시 저장, 증분·월별 가져오기, 미분류 재개에서 사용자 거래처 규칙과 저장한 매핑을 먼저 조회한다. 매핑은 공백과 대소문자만 다른 상호에서 재사용한다. 같은 이름의 후보가 여러 개면 사용자 수정, 최신 수정, 가장 큰 ID 순서로 우선한다. 자동 저장은 사용자가 지정한 매핑을 덮지 않는다.
- 거래처 규칙의 의도적인 부분 일치는 유지한다. 일반 키워드는 문자 본문보다 가게명에서 먼저 찾고 쿠팡이츠·쿠팡플레이·동물병원 등 구체적인 상호를 먼저 판정한다. 과거 장부의 한 건만 변경한 경우 모든 동명 거래에 전파하지 않는다.
- ‘스마트’ 안의 ‘마트’는 식비 근거로 쓰지 않는다. 스마트약국은 의료/건강, 스마트주유소는 자동차, 스마트세탁소는 생활로 추정한다. 이마트·동네마트처럼 실제 마트 키워드가 따로 있으면 기존 분류를 적용한다. 기존의 정확 매핑과 사용자 지정을 일괄 변경하지 않는다.
- 자동 지출이 일반 계좌이체로 분류되면 `ExpenseRepository`의 단건·일괄 저장에서 `TRANSFER`와 `WITHDRAWAL`을 함께 적용한다. 첫 분류와 이후 매핑 재사용 모두 동일하다. 명시된 방향·내 계좌 연결·사용자 통계 제외는 유지한다. 일반 출금 이체는 소비에 포함하며 통계 제외와 내 계좌 간 연결은 기존 집계 기준을 따른다.
- 수입은 유형·이체 규칙부터 적용한다. 출처·유형·설명이 같고 과거 분류가 한 가지로 일치할 때만 재사용한다. 기타수입, 유효하지 않은 출처, 삭제한 카테고리는 학습하지 않는다. 보존 전용 행·연결된 이체는 대상에서 빼고 응답 시 여전히 미분류이며 문맥이 같은 원래 행만 변경한다. 수입만 남아도 재개한다.
- `SmsEmbeddingService`는 가게 별칭과 문자 1~3개 단위의 특징을 768차원 벡터로 바꾸는 로컬 구현이다. 임베딩 API 호출은 없다. 대량 배치와 일반 단건 조회의 경로는 다르다. 캐시 동기화에서는 과거 벡터를 전수 검색하지 않는다.
- `personal`은 `LunaCategoryRepository`를 사용한다. 등록한 기기 서명이 확인되고 서버에 키가 연결된 경우에만 서울 리전의 `classifyMoneyTalk`를 통해 `gpt-6-luna`에 high 추론으로 요청한다. 미등록·인증 실패·크레딧 부족이면 15분간 쉬고 미분류로 둔다. Gemini로 같은 요청을 다시 보내지 않는다. Play는 첫 선택에서 루나를 먼저 제안한다. 별도 동의 전에는 Firebase AI Logic을 사용한다.
- 지출 최대 13개, 수입 최대 50개씩 보낸다. 순서가 바뀌어도 요청 내 행 번호로 결과를 연결한다. Gemini는 R1 등의 행 번호와 유효한 카테고리만 허용하고 중복 번호를 제외한다. Luna는 누락·중복·범위 밖 ID·잘못된 값이 있는 배치 전체를 보류한다.

- 미분류 가게명 전체를 그대로 보내지 않는다.
- 기기 내 가게명 벡터를 쓸 때 원격 요청 후보가 120개 이상이면 `StoreNameGrouper`가 로컬 벡터로 유사 가게를 묶는다. 더 적거나 OpenAI 경로이면 비교용 정규화 키를 사용한다.
- 그룹 대표만 전송하고 결과를 멤버에게 전파한다.
- 최대 10라운드 반복하고, 진전이 없으면 조기 종료한다.

## Play용 중계 서버 운영

- 첫 실행의 분류 안내 또는 설정 → 카테고리 관리 → OpenAI로 자동 분류에서 동의하면 기기 규칙과 매핑 이후 남은 지출·수입에 Luna High를 적용한다. 현재 보유한 가게명 중 조건을 통과한 이름은 3-large로 처리한다. SMS 임베딩은 기기에 유지한다. 광고는 별개의 운영 정책을 따른다.
- 신규 설치와 미선택자에게만 안내한다. 동의 전에는 OpenAI를 사용하지 않는다. 동의·Gemini 선택·철회 이력은 설치 단위로 유지하며 Android 백업·기기 이전에서 제외한다. 철회하면 진행 중인 묶음의 후속 요청도 차단한다. 이미 처리한 거래와 로컬 캐시는 유지하며 전체 데이터 삭제 시 캐시도 지운다.
- 서울 리전 함수 `classifyMoneyTalkPlay`만 배포할 때 `firebase deploy --only functions:moneytalk-category:classifyMoneyTalkPlay --project moneytalk-258e5`를 사용한다. 기존 개인 기기의 허용 목록과 독립적이다. GET과 POST마다 설치 서명 및 Firebase App Check의 머니톡 앱 ID를 모두 확인한다. 인증 실패 시 같은 요청을 Gemini로 다시 보내지 않는다.
- 분류·임베딩 각각 분당 기기 15·30회, 인스턴스 60·120회다. 한국 시간으로 일별 1,000·2,500회의 전체 호출을 서버 전용 RTDB `_server/moneytalkPlayQuota`의 카운터로 선예약한다. 카운터에는 원문, 거래, 기기 식별자를 보관하지 않는다. 접근이 실패하면 과금 요청을 보내지 않는다. 이 한도는 금액 제한과 다르다.
- 실제 출시 전 Play에서 설치한 앱으로 동의, 분류, 캐시 이전, 재시작 시 재사용, 철회와 운영 광고를 확인한다. 에뮬레이터와 인증 없는 403 확인만으로 Play 정상 인증을 판정하지 않는다.

## 개인용 중계 서버 운영

1. 개인용 앱은 AndroidKeyStore에서 서명 키를 기기 안에 생성한다. 인증용 공개 키의 SHA-256 지문만 앱 전용 외부 파일 `moneytalk-classifier-fingerprint.txt`에 기록한다. 재설치나 데이터 초기화 후에는 신뢰하는 기기의 지문을 다시 대조한다.
2. Firebase Functions 코드베이스 `moneytalk-category`의 `MT_DEVICE_SHA256`은 등록할 공개 키 지문이다. 서버에 OpenAI 키가 없으면 유효한 서명에도 503만 응답한다. 서명은 요청 시각과 본문을 포함하며 허용 시각 차이는 90초다. 중복 검사와 분당 분류 15회, 가게명 임베딩 30회 제한은 인스턴스 메모리 기준이다. 재시작을 넘는 월 예산 상한은 아니다.
3. API 키는 APK·RTDB·배포 소스에 넣지 않는다. Secret Manager의 `MONEYTALK_LUNA_API_KEY`를 `functions/index.js`의 `secrets`에 항상 선언한다. 분류와 임베딩이 같은 버전을 사용한다. 키를 교체한 뒤 함수를 재배포하고 실행 중인 함수의 `serviceConfig.secretEnvironmentVariables`에서 이름과 버전을 확인한다. 개인 기기용 API만 대상으로 `firebase deploy --only functions:moneytalk-category:classifyMoneyTalk --project moneytalk-258e5`를 사용한다. 호스팅 및 다른 함수는 제외한다.
4. 시스템 지시문 수정 후 `node functions/sync-prompts.js`로 서버 사본을 갱신하고 `node --test functions/*.test.js`로 검증한다. 앱은 설정의 연결 상태를 확인할 때 기기 서명으로 분류 서버에 GET을 보낸다. 각 경로의 GET이 204를 반환한 뒤 60초 동안만 해당 경로로 POST를 허용한다. 204는 기기 등록과 서버 키 설정 여부만 확인한다. 모델 접근·결제 가능 여부는 합성 데이터 요청의 정상 응답과 공급자 사용량을 별도로 확인한다.
5. 개인용 검증에서는 `MoneyTalkLog`의 집계만 확인한다. `[Pending]`은 처리 전 미분류 지출·수입 건수, `[LunaWrites]`는 원격 분류 결과로 DB에서 변경된 행 수다. `[HeldIncomes]`는 출처와 설명 부족, 120자 초과, 금액·긴 숫자열 등 전송 필터로 보류한 수입 건수를 구분한다. 원문과 가게명은 기록하지 않는다. `[StoreIndex]`는 중복 제거한 이전 대상, 시작 전 누락, 처리 후 기기에서 다시 읽지 못한 건수다. 재실행 후 남은 수와 새 임베딩 API 요청이 모두 0인지 확인한다. 서버의 처리 행 수와 장부의 변경 행 수는 다를 수 있다.
6. 분류 응답이 잘리거나 유효하지 않으면 해당 배치는 미분류로 둔다. 402는 결제·할당량, 429는 일시적인 한도, 403은 등록·서명·시각 확인이 필요하다. 원문, 인증 정보, 계좌번호를 로그에 추가하지 않는다. [비용 산정 기준](../budget-credit-monetization/02-policy-and-plans.md)을 참조한다.

## AI 실패 격리와 동시 실행 계약

- 증분·수신 재시도의 카테고리는 저장 전 기기 규칙까지만 사용한다. 미분류가 남으면 앱의 기존 분류 재개 작업에서 보완한다. 명시적인 과거 월 가져오기만 저장 전 원격 분류를 허용한다.
- 자동 분류의 마지막 쓰기는 `classifyUnclassifiedStore`에서 현재도 미분류인 지출만 갱신하고 실제 갱신 행을 센다. `CategoryMappingDao.insertAutomatic`은 같은 트랜잭션에서 사용자가 지정한 가게를 제외한다. 비슷한 가게를 찾는 벡터 저장 단계도 `StoreEmbeddingDao.insertClassifications`에서 사용자가 지정한 가게를 보호한다. 사용자가 직접 실행한 동일 상호 일괄 변경과 백업 복원은 기존 경로를 유지한다.

- Firebase AI Logic 운영 플래그가 꺼져 있거나 App Check 인증 실패 쿨다운 중이면 Tier 3만 건너뛴다. StoreRule, Room, vector, local keyword 결과와 이미 저장된 거래 집계는 유지한다.
- `Firebase App Check token is invalid`처럼 App Check 토큰·attestation 오류가 확인되면 첫 실패 뒤 해당 프로세스의 카테고리 AI 호출을 15분간 차단한다. 카테고리/수입 LLM batch는 하나의 permit으로 직렬 실행하므로 이미 슬롯을 기다리던 나머지 배치는 추가 네트워크 호출 없이 종료한다.
- 429/quota 오류는 App Check 실패와 구분하며 기존 `FirebaseAiRateLimitPolicy`의 retry-after, 지수 백오프, 요청 간격 제한을 적용한다.
- SMS 동기화, 백그라운드 자동 분류, 홈/설정의 수동 카테고리 정리는 `ClassificationState` 소유권으로 하나만 실행한다. 동기화는 기존 분류의 취소 완료를 기다리고 DB 저장, sync coverage, 카드 자동 등록까지 바깥 Job 하나로 소유한다. 성공 후 잔여 분류는 이 Job의 completion으로 소유권이 해제된 뒤 시작한다.
- 전체 삭제 gate는 중복 호출도 직렬화하며, 진행 Job의 취소 cleanup을 끝까지 기다리는 동안 신규 등록을 거부한다. gate epoch가 삭제 전에 생성된 증분·월별 sync와 resume 분류 검사를 무효화하며, 동기화 취소 시 진행 UI와 예약된 silent 재동기화도 함께 정리한 뒤 DB를 비운다.
- 원격 분류 중단 중에도 규칙·저장한 분류·로컬 키워드는 사용할 수 있다. 원격 분류 결과는 제공자별로 `source=gemini` 또는 `source=luna`를 사용한다.
- release sideload는 Play Integrity attestation을 만족하지 못할 수 있다. 이 경우 로컬 분류와 화면 회귀를 검증하고, AI 정상 응답은 Play 배포본에서 별도로 확인한다.

## 고정지출 추천 시 업종 확인

반복 여부와 날짜·금액·회선 비교는 기기에서 처리한다. `reviewRecurringOnce`는 별도 동의와 빌드별 OpenAI 사용 조건을 모두 만족할 때, 3개월 후보 중 기존 유효 분류가 없고 업종 단서가 약한 가게만 검토한다. 숫자·특수 식별자나 매우 짧은 이름은 보내지 않는다. 가게명에는 사람 이름이 남을 수 있음을 동의 창에 안내한다.

`LunaCategoryRepository.reviewRecurringStores`는 기존 분류 중계 경로에 가게명과 기본 지출 분류만 보낸다. 원문·결제일·금액·카드·회선·사용자 지정 분류는 포함하지 않는다. `RecurringSettings`가 정규화한 가게명의 해시를 먼저 예약해 동시 요청과 응답 유실 시 중복 호출을 막는다. 응답은 추천 화면의 업종 안내에만 사용한다. 기존 분류, 임베딩과 장부는 바꾸지 않는다.

## 동적 참조 리스트

`CategoryReferenceProvider`는 사용자 학습 매핑을 SMS 추출, 카테고리 분류, AI 채팅 프롬프트에 주입한다.

| 사용처 | 목적 |
|---|---|
| SMS 추출 | 가게명/카테고리 문맥 보강 |
| 카테고리 분류 | 사용자 학습 예시 반영 |
| AI 채팅 | 채팅 답변에서 앱의 카테고리 체계 유지 |

## 변경 시 주의

1. StoreRule이 가장 먼저 적용되어야 한다.
2. Room exact mapping 성공 시 embedding/Gemini 비용이 발생하면 안 된다.
3. Vector 성공 결과는 다음 조회 비용 절감을 위해 Room mapping으로 promotion해야 한다.
4. 사용자 수동 수정은 `source=user`로 보존하고 전파 confidence 기준을 통과한 경우에만 유사 가게에 반영한다.
5. 프롬프트가 실제 카테고리 displayName에 없는 축약명을 만들지 않도록 유지한다.
6. App Check 실패를 일반적인 빈 분류 결과로만 취급해 resume마다 재호출하지 않는다.
