package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.util.StoreNameNormalizer

/** 실시간 수신과 배치가 함께 사용하는 로컬 상호 규칙. 분류 결과를 학습하거나 I/O를 수행하지 않는다. */
internal object ExpenseMerchantRules {
    /**
     * Gemini 호출 전 로컬 룰로 사전 분류 가능한 패턴
     * SmsParser.inferCategory가 놓치는 가게명 패턴을 보완
     */
    private val PRE_CLASSIFY_RULES: List<Pair<List<String>, String>> = listOf(
        // 보험사 (SmsParser는 "보험"/"보험료" 키워드만 있어서 사명을 놓침)
        listOf(
            "삼성화재", "삼성생명", "메리츠화재", "메리츠생명",
            "현대해상", "DB손해", "DB생명", "KB손해", "KB생명",
            "한화손해", "한화생명", "라이나생명", "교보생명",
            "흥국생명", "미래에셋생명", "동양생명", "신한생명",
            "하나생명", "롯데손해", "NH생명", "농협생명",
            "AIA", "처브", "화재보험", "생명보험", "손해보험"
        ) to "보험",
        // 구독 서비스 (영문 패턴)
        listOf(
            "GOOGLE*", "APPLE.COM", "SPOTIFY", "NETFLIX",
            "YOUTUBE", "DISNEY+", "AMAZON", "CHATGPT",
            "OPENAI", "NOTION", "GITHUB", "FIGMA",
            "ADOBE", "CANVA", "DROPBOX", "ICLOUD",
            "구글플레이"
        ) to "구독",
        // 배달앱은 식비 하위 카테고리로 별도 분류
        listOf(
            "우아한형제들", "배달의민족", "배달의 민족", "배민",
            "요기요", "쿠팡이츠", "쿠팡 이츠", "위메프오",
            "땡겨요", "먹깨비", "배달특급"
        ) to Category.DELIVERY.displayName,
        // 식음료 브랜드/상호 보강 (가맹점명이 잘려 들어오는 케이스 포함)
        listOf(
            "KFC", "노브랜드", "GS수퍼",
            "한솥", "도시락", "만두", "푸드", "수산", "오마뎅",
            "김치찜", "카츠", "누룽지", "콘타이", "국민상회",
            "정찬쿡", "쉐프", "프레시", "반찬", "식당",
            "에프앤비", "F&B", "테이스터스", "갓포", "뭉티"
        ) to "식비",
        // 카페/베이커리 보강
        listOf(
            "더치앤빈", "바나프레소", "파리크라상", "베이커리",
            "꽈배기", "꽈백", "고망고", "디저트", "제과", "빵"
        ) to "카페/간식",
        // 병원명이 짧게 잘려서 "병원/의원" 키워드가 누락되는 케이스 보강
        listOf(
            "소아청소년", "소아청소", "이비인후", "성모이비인후",
            "키즈소아", "치과의", "피부과의"
        ) to "의료/건강",
        // 패션/쇼핑 브랜드 보강
        listOf(
            "탑텐", "BYC", "신세계백", "백화점", "모다아울렛", "아울렛"
        ) to "패션/쇼핑",
        // 뷰티/미용 상호 보강
        listOf(
            "살롱", "블링", "헤어샵", "네일샵"
        ) to "뷰티/미용",
        // 육아/완구 보강
        listOf(
            "토이즈", "장난감", "키즈카페"
        ) to "자녀/육아",
        // 공과금/통신 보강
        listOf(
            "예스코", "SK인텔릭스", "도시가스"
        ) to "주거/통신",
        // 금융기관/결제성 금융 상호 보강
        listOf(
            "게이트뱅크"
        ) to "금융",
        // 결제대행/PG사 → 기타 (결제 주체가 아님)
        listOf(
            "KICC", "KCP", "NICE페이", "NICE정보", "이니시스",
            "다날", "토스페이먼츠", "NHN페이코", "페이먼츠",
            "PAYCO", "INICIS", "이지페이", "코페이", "키오스크"
        ) to "기타",
        // 카드사/은행 알림 노이즈 → 기타
        listOf(
            "카드승인", "입출통지", "잔액통보", "이용내역",
            "자동납부", "CMS출금", "카드결제", "효성에프엠에스",
            "에프엠에스", "FMS", "엘지씨엔에스", "CNS"
        ) to "기타"
    )

    /** 사전 컴파일된 비교용 룰 */
    private val PRE_CLASSIFY_RULES_COMPARISON: List<Pair<List<String>, String>> =
        PRE_CLASSIFY_RULES.map { (keywords, category) ->
            keywords.map { StoreNameNormalizer.normalizeForComparison(it) } to category
        }

    /** 단건은 구체적인 지출 업종만 보완한다. PG·안내 키워드와 인명만으로 업종이나 거래 유형을 바꾸지 않는다. */
    fun completeReceiptCategory(storeName: String, parsedCategory: String): String {
        if (parsedCategory != Category.UNCLASSIFIED.displayName && parsedCategory != Category.ETC.displayName) {
            return parsedCategory
        }
        return merchantCategory(storeName)?.takeUnless { it == Category.ETC.displayName } ?: parsedCategory
    }

    fun merchantCategory(storeName: String): String? {
        val name = StoreNameNormalizer.normalizeForComparison(storeName)
        return PRE_CLASSIFY_RULES_COMPARISON.firstOrNull { (keywords, _) ->
            keywords.any { keyword -> name.contains(keyword) }
        }?.second
    }
}
