package com.sanha.moneytalk.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 수입 내역 엔티티
 *
 * 입금 SMS에서 자동 파싱된 수입 또는 사용자가 수동 입력한 수입을 저장합니다.
 *
 * 수입 유형: 급여, 보너스, 이체, 송금, 환급, 정산, 입금 등
 *
 * 데이터 흐름:
 * - 자동: SMS 수신 → SmsIncomeFilter → SmsIncomeParser → IncomeEntity 생성
 * - 수동: 사용자 입력 → IncomeEntity 생성
 *
 * @see com.sanha.moneytalk.core.database.dao.IncomeDao
 */
@Entity(
    tableName = "incomes",
    foreignKeys = [ForeignKey(
        entity = ExpenseEntity::class,
        parentColumns = ["smsId"],
        childColumns = ["transferPeerSmsId"],
        onUpdate = ForeignKey.CASCADE,
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [
        Index(value = ["smsId"], unique = true),
        Index(value = ["dateTime"]),
        Index(value = ["senderAddress"]),
        Index(value = ["refundExpenseSmsId"]),
        Index(value = ["transferPeerSmsId"], unique = true)
    ]
)
data class IncomeEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    /** SMS에서 파싱된 경우 고유 ID (중복 방지, 수동 입력이면 null) */
    val smsId: String? = null,

    /** 입금 금액 (원 단위) */
    val amount: Int,

    /** 수입 유형 (급여, 보너스, 이체, 송금, 환급, 정산, 입금) */
    val type: String,

    /** 송금인/출처 (SMS에서 파싱된 경우) */
    val source: String = "",

    /** 수입 설명 (예: "OOO에서 급여") */
    val description: String,

    /** 고정 수입 여부 (급여 등 매월 반복되는 수입) */
    val isRecurring: Boolean,

    /** 매월 입금일 (고정 수입인 경우, 1~31) */
    val recurringDay: Int? = null,

    /** 입금 일시 (Unix timestamp, 밀리초) */
    val dateTime: Long,

    /** 원본 SMS 메시지 (자동 파싱인 경우) */
    val originalSms: String? = null,

    /** 발신번호 (정규화값, 예: 15881688 / 01012345678) */
    val senderAddress: String = "",

    /** 사용자 메모 (선택) */
    val memo: String? = null,

    /** 수입 카테고리 (급여, 상여금, 사업수입, 아르바이트 등) */
    @ColumnInfo(name = "category", defaultValue = "미분류")
    val category: String = "미분류",

    /** 레코드 생성 시간 */
    val createdAt: Long = System.currentTimeMillis(),

    /** 원결제의 고유 키. Room 행 번호가 바뀌는 백업 복원에도 연결을 유지한다. */
    val refundExpenseSmsId: String? = null,

    /** 쌍으로 확인한 내 계좌 이체. 원본 분류와 수동 통계 제외 설정은 건드리지 않는다. */
    val transferPeerSmsId: String? = null,

    /** 연결 전 환불의 확인 목록에서만 숨긴다. 수입·지출 집계와 무관하다. */
    @ColumnInfo(defaultValue = "0")
    val refundReviewDismissed: Boolean = false
)
