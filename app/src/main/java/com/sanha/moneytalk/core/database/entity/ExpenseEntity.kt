package com.sanha.moneytalk.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import com.google.gson.annotations.SerializedName

/**
 * 지출 내역 엔티티
 *
 * SMS 파싱으로 자동 추출된 카드 결제 내역을 저장합니다.
 * 하나의 결제 SMS가 하나의 ExpenseEntity로 변환됩니다.
 *
 * 데이터 흐름:
 * SMS 수신 → SmsSyncCoordinator 파이프라인 → ExpenseEntity 생성 → expenses 테이블 저장
 *
 * 중복 방지:
 * smsId (발신번호 + 시간 + 본문해시)로 동일 SMS의 중복 저장을 방지합니다.
 *
 * @see com.sanha.moneytalk.core.database.dao.ExpenseDao
 */
@Entity(
    tableName = "expenses",
    foreignKeys = [ForeignKey(
        entity = IncomeEntity::class,
        parentColumns = ["smsId"],
        childColumns = ["transferPeerSmsId"],
        onUpdate = ForeignKey.CASCADE,
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [
        Index(value = ["smsId"], unique = true),
        Index(value = ["dateTime"]),
        Index(value = ["category"]),
        Index(value = ["cardName"]),
        Index(value = ["senderAddress"]),
        Index(value = ["storeName", "dateTime"]),
        Index(value = ["transferPeerSmsId"], unique = true)
    ]
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    /** 결제 금액 (원 단위) */
    val amount: Int,

    /** 가게명/상호명 (SMS에서 추출) */
    val storeName: String,

    /** 지출 카테고리 (식비, 카페, 교통, 쇼핑 등) */
    val category: String,

    /** 카드사명 (KB국민, 신한, 삼성 등) */
    val cardName: String,

    /** 결제 일시 (Unix timestamp, 밀리초) */
    val dateTime: Long,

    /** 원본 SMS 본문 (디버깅/확인용) */
    val originalSms: String,

    /** SMS 고유 ID (발신번호_시간_본문해시) - 중복 저장 방지 */
    val smsId: String,

    /** 발신번호 (정규화값, 예: 15881688 / 01012345678) */
    val senderAddress: String = "",

    /** 사용자 메모 (선택) */
    val memo: String? = null,

    /** 고정 지출 여부 (매월 반복되는 지출) */
    @ColumnInfo(name = "is_fixed", defaultValue = "0")
    val isFixed: Boolean = false,

    /** 통계 제외 여부 (기록은 유지하되 월별 합계/카테고리/AI 분석에서 제외) */
    @ColumnInfo(name = "is_excluded_from_stats", defaultValue = "0")
    val isExcludedFromStats: Boolean = false,

    /** 거래 유형 (EXPENSE 또는 TRANSFER) */
    @ColumnInfo(name = "transaction_type", defaultValue = "EXPENSE")
    val transactionType: String = "EXPENSE",

    /** 이체 방향 (WITHDRAWAL=출금, DEPOSIT=입금, 이체가 아니면 빈 문자열) */
    @ColumnInfo(name = "transfer_direction", defaultValue = "")
    val transferDirection: String = "",

    /** 레코드 생성 시간 */
    val createdAt: Long = System.currentTimeMillis(),

    /** 쌍으로 확인한 내 계좌 이체. 원본 분류와 수동 통계 제외 설정은 건드리지 않는다. */
    val transferPeerSmsId: String? = null,

    /** 정산해도 amount는 카드 승인·문자 대조에 쓰는 원금이다. */
    @Embedded(prefix = "split_")
    val split: ExpenseSplit? = null
) {
    /** 원금에서 더치페이의 다른 참여자 몫만 제외한다. */
    @get:Ignore
    val spendingAmount: Int
        get() = amount - (split?.deduction ?: 0)
}

/** 친구 이름이나 공유 문구는 저장하지 않는다. 전체가 아닌 일부만 나누면 나머지는 본인 지출이다. */
data class ExpenseSplit(
    @SerializedName("target") val target: Int,
    @SerializedName("mine") val mine: Int,
    @SerializedName("people") val people: Int
) {
    @get:Ignore
    val deduction: Int get() = target - mine

    fun validFor(amount: Int): Boolean = target in 1..amount && mine in 0..target && people > 0
}
