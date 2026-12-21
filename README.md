# MoneyTalk

SMS 카드 결제 문자를 자동으로 분석하여 지출을 관리하는 Android 앱입니다.

개발 작업은 [현재 코드 기준 KB](docs/moneytalk-kb/project-context/current-baseline/README.md)에서 시작합니다. 주요 데이터 흐름, 코드 근거, 실제 빌드 설정과 검증 한계를 안내하며, 기존 상세 문서는 [MoneyTalk KB](docs/moneytalk-kb/README.md)에서 찾습니다.

## 주요 기능

- **지난달과 소비 비교** — 월 시작일을 기준으로 이번 달과 지난달 같은 기간의 누적 지출을 그래프로 비교하고 식비 등 카테고리별 내역을 확인합니다.
- **고정지출 현황** — 홈의 전체 보기에서 이번 기간의 전체·납부 완료·남은 고정지출과 예상 근거를 확인합니다.
- **자동 기록과 분류** — 결제·입금 문자와 허용한 금융앱 알림을 분석합니다. 기존 거래처 분류와 기기 내 규칙을 활용하고, 동의한 경우 AI 분류로 보완합니다.
- **상단 거래 알림과 전면 소비 알림** — 설정 → 데이터 관리에서 각각 켤 수 있습니다. 전면 알림은 가게명·카테고리별 월 누적 횟수와 금액, 집계에 포함된 내역을 보여줍니다.
- **전화와 잠금 중 결제** — 결제 화면은 자동으로 닫히지 않으며 전화가 오면 수신 화면 아래에 유지됩니다. 통화 중이나 잠긴 동안 들어온 결제는 통화가 끝나고 잠금이 풀리면 모아 보여줍니다.
- **환불과 이체 정리** — 같은 사용처의 원결제에 전액·부분 환불을 연결하고 내 계좌 간 이체 후보를 확인합니다.
- **소비 내역 대화** — 간단한 질문은 기기에서 바로 조회하고, AI 답변이 필요할 때는 전송할 내용을 먼저 확인합니다.

## 스크린샷

| 홈 화면 | 카테고리별 지출 | AI 상담 |
|---------|----------------|---------|
| 월간 현황 | 지출 분석 | 재무 조언 |

## 기술 스택

| 분류 | 기술 |
|------|------|
| Language | Kotlin |
| UI | Jetpack Compose, Material3 |
| Architecture | MVVM, Clean Architecture |
| DI | Hilt |
| Database | Room |
| Network | Retrofit, OkHttp |
| Async | Coroutines, StateFlow |
| Animation | Lottie |

## 프로젝트 구조

```
app/src/main/java/com/sanha/moneytalk/
├── data/
│   ├── local/          # Room DB, DAO, Entity
│   ├── remote/         # Retrofit API, DTO
│   └── repository/     # Repository 구현체
├── domain/
│   └── model/          # 도메인 모델
├── presentation/
│   ├── home/           # 홈 화면
│   ├── chat/           # AI 상담 화면
│   └── settings/       # 설정 화면
├── di/                 # Hilt 모듈
├── receiver/           # SMS BroadcastReceiver
└── util/               # 유틸리티 (SmsParser, SmsReader 등)
```

## SMS 파싱 방식

로컬 정규식을 사용하여 API 호출 없이 빠르게 처리합니다.

```kotlin
// SmsParser.kt
fun parseSms(message: String, smsTimestamp: Long): SmsAnalysisResult {
    val amount = extractAmount(message)      // 금액 추출
    val cardName = extractCardName(message)  // 카드사 추출
    val storeName = extractStoreName(message) // 가게명 추출
    val dateTime = extractDateTime(message)   // 날짜/시간 추출
    val category = inferCategory(storeName)   // 카테고리 추론
    // ...
}
```

### 지원 카테고리 (14개)

| 카테고리   | 이모지 | 예시 |
|--------|--------|------|
| 식비     | 🍔 | 배달의민족, 맥도날드, 식당 |
| 카페     | ☕ | 스타벅스, 이디야, 투썸 |
| 술/유흥   | 🍺 | 포차, 호프, 노래방, 클럽 |
| 교통     | 🚗 | 택시, 주유소, KTX, 버스 |
| 쇼핑     | 🛒 | 쿠팡, 편의점, 올리브영 |
| 구독     | 📱 | 넷플릭스, 멜론, 유튜브 |
| 의료/건🏥 | 💊 | 병원, 약국, 의료기기 |
| 운동     | 💪 | 헬스장, 피트니스, 필라테스 |
| 문화/여가  | 🎬 | CGV, 영화, 호텔, 여행 |
| 교육     | 📖 | 학원, 서점, 인강 |
| 주거     | 🏠 | 월세, 전세, 관리비 |
| 생활     | 🧺 | 통신비, 미용실, 세탁소 |
| 경조     | 📋 | 축의금, 조의금, 선물 |
| 기타     | 💸 | 분류 불가 항목 |

## Gemini AI 카테고리 분류

Gemini API를 사용하여 가게명을 자동으로 카테고리로 분류합니다.

### 프롬프트 예시

```
당신은 가계부 앱의 카테고리 분류 전문가입니다.
아래 가게명들을 반드시 주어진 카테고리 목록 중 하나로만 분류해주세요.

## 사용 가능한 카테고리:
1. 식비
2. 카페
3. 술/유흥
4. 교통
5. 쇼핑
6. 구독
7. 의료/건강
8. 운동
9. 문화/여가
10. 교육
11. 주거
12. 생활
13. 경조
14. 기타

## 중요 규칙:
1. 반드시 위 14개 카테고리 중 정확히 하나만 사용하세요.
2. 괄호나 추가 설명 없이 카테고리명만 작성하세요.
3. 보험회사(삼성화재, 현대해상 등)는 "기타"로 분류하세요.

## 응답 형식:
가게명: 카테고리

예시:
스타벅스: 카페
이마트: 쇼핑
서울대학교병원: 의료/건강
```

### 응답 처리

- 괄호 안 추가 정보 자동 제거: `보험 (의료/건강)` → `보험` → `기타`
- 카테고리 정규화: `의료` → `의료/건강`, `문화` → `문화/여가`
- 유효하지 않은 응답은 `기타`로 처리

---

## 설치 및 실행

### 요구사항

- Android Studio Hedgehog 이상
- JDK 17
- Android SDK 34
- minSdk 26

### 빌드

```bash
# 클론
git clone https://github.com/hsh7097/MoneyTalk.git

# 프로젝트 열기
cd MoneyTalk

# (선택) Claude API 키 설정
echo "CLAUDE_API_KEY=your_api_key" >> local.properties

# 빌드
./gradlew assembleDebug
```

## 권한

앱에서 사용하는 권한:

```xml
<uses-permission android:name="android.permission.READ_SMS" />
<uses-permission android:name="android.permission.RECEIVE_SMS" />
<uses-permission android:name="android.permission.INTERNET" />
```

## 라이선스

MIT License

## 기여

이슈와 PR은 언제나 환영합니다!
