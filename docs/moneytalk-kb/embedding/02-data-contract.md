---
type: data-contract
title: Embedding data contract
description: 로컬 vector 출력, 저장 호환, StoreEmbedding, 유사도 정책 contract를 정의한다.
tags: [moneytalk, embedding, data-contract, vector]
resource: app/src/main/java/com/sanha/moneytalk/core/database/entity/StoreEmbeddingEntity.kt
timestamp: 2026-07-12T15:20:00+09:00
status: verified
---

# Embedding data contract

## 개인 설치본과 OpenAI 분류에 동의한 Play 설치본의 가게명

- 앱이 재개되거나 동기화가 끝나면 지출 가게명을 조회한다. 연결 이체, 공백, 이체 패턴, 마스킹 이름, 긴 번호, 금액·URL·이메일 패턴을 걸러낸다. NFKC와 소문자 변환 후 공백을 제거한다. 문자 원문, 금액, 분류명은 임베딩 요청에 넣지 않는다.
- 개인용 `classifyMoneyTalk/embed` 또는 동의한 Play용 `classifyMoneyTalkPlay/embed`의 서명된 GET이 204를 반환해야 POST를 허용한다. 준비 응답은 60초간 유효하다. 한 번에 최대 48개 이름을 전달한다. 서버는 같은 인스턴스에서 성공한 동일 묶음을 최대 8건, 45초까지 재사용한다.
- `noBackupFilesDir/merchant-vectors.db`에 SHA-256 이름 해시와 `text-embedding-3-large/768/merchant-v1`, little-endian Float 768개를 저장한다. 응답의 모델·건수·순서·유한성과 단위 길이를 검증한다. 이름 원문과 카테고리는 캐시에 쓰지 않는다.
- 기기에서 요청을 직렬화하며, 매번 캐시를 다시 확인하고 없는 이름만 호출한다. 완료한 묶음은 트랜잭션 단위로 남긴다. 앱 재시작 또는 중단 후 다음 재개 때 누락분만 처리한다. 데이터 초기화 시 이전 요청의 저장을 차단하고 캐시를 비운다.
- Room v11의 원본 거래, 수동 매핑 및 로컬 임베딩은 그대로 둔다. 기존 벡터를 변환하거나 다른 모델 출력과 비교하지 않는다. OpenAI 경로의 판단 기준은 [분류 흐름](../category-classification/06-classification-tiers.md)을 따른다.

## Local vector

| 항목 | 기준 |
|---|---|
| 서비스 | `SmsEmbeddingService` |
| 실행 | `Dispatchers.Default`, 네트워크 없음 |
| 정규화 | NFKC, Korean locale lowercase, 공백 제거 |
| 특징 | full text + boundary 포함 1~3 character n-gram |
| 해싱 | FNV-1a signed feature hashing |
| 차원 | `EMBEDDING_DIMENSION = 768` |
| norm | non-null output은 L2 1.0 |
| 결정성 | 같은 입력/알고리즘이면 같은 vector |
| 단건 실패 | `null` |
| batch | 입력과 같은 크기/순서의 nullable 목록 |
| store 전처리 | 등록 alias가 있으면 대표 상호를 embedding |

## Persisted vector compatibility

- 차원 수는 embedding 공간의 version이 아니다.
- 과거 Gemini vector와 local vector 또는 서로 다른 local 알고리즘 vector를 직접 비교하지 않는다.
- SMS pattern은 `smsTemplate`, StoreEmbedding은 `storeName`에서 재생성할 수 있어 schema column 없이 갱신한다.
- SMS 갱신은 id와 pattern metadata를 보존한다.
- Store 갱신은 id, storeName, category, source, confidence, matchCount, createdAt을 보존한다.
- 별도 `embeddingVersion` column을 추가할 경우 Room migration과 백업/복원 호환을 함께 설계한다.

## StoreEmbeddingEntity

| 필드 | 의미 | 보호 규칙 |
|---|---|---|
| `storeName` | unique 원본 거래처명 | alias 대표명으로 덮어쓰지 않음 |
| `category` | 적용 category | 사용자 정의 값 허용 |
| `embedding` | 768차원 local vector | 최초 cache load에서 현재 contract 확인 |
| `source` | gemini/user/local/propagated | `user` 자동 전파 보호 |
| `confidence` | 분류 신뢰도 | propagation policy와 함께 판단 |
| `matchCount` | 사용 횟수 | vector 갱신 시 유지 |
| `createdAt/updatedAt` | 생성/갱신 시각 | vector 변경 시 updatedAt만 갱신 |

## Similarity SSOT

| 정책 | autoApply | confirm | propagate | group |
|---|---:|---:|---:|---:|
| `StoreNameSimilarityPolicy` | 0.92 | 0.92 | 0.90 | 0.88 |
| `SmsPatternSimilarityPolicy` | 0.95 | 0.92 | 0 | 0.95 |
| `CategoryPropagationPolicy` | 0.92 | 0.92 | 0.90 | 0.88 |

수치 변경은 [project-context/02-threshold-registry.md](../project-context/02-threshold-registry.md)가 함께 바뀌어야 한다.
