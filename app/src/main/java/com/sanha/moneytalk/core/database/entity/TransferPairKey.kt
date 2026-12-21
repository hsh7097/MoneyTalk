package com.sanha.moneytalk.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** '아니에요'는 이 두 문자 조합에만 적용한다. 한쪽을 지우면 함께 사라진다. */
@Entity(
    tableName = "dismissed_transfers",
    primaryKeys = ["withdrawalKey", "depositKey"],
    indices = [Index(value = ["depositKey"])],
    foreignKeys = [
        ForeignKey(
            entity = ExpenseEntity::class, parentColumns = ["smsId"], childColumns = ["withdrawalKey"],
            onUpdate = ForeignKey.CASCADE, onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = IncomeEntity::class, parentColumns = ["smsId"], childColumns = ["depositKey"],
            onUpdate = ForeignKey.CASCADE, onDelete = ForeignKey.CASCADE
        )
    ]
)
data class TransferPairKey(val withdrawalKey: String, val depositKey: String)
