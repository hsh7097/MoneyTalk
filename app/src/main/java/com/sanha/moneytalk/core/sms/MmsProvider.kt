package com.sanha.moneytalk.core.sms

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri

/** MMS 조회와 첨부 본문 읽기를 분리해 빈 조회와 공급자 실패를 각각 검증한다. */
internal interface MmsProvider {
    fun query(
        uri: String,
        projection: Array<String>,
        selection: String?,
        arguments: Array<String>?,
        order: String?
    ): Cursor?

    fun readText(partId: String): String?
}

internal class AndroidMmsProvider(private val resolver: ContentResolver) : MmsProvider {
    override fun query(
        uri: String,
        projection: Array<String>,
        selection: String?,
        arguments: Array<String>?,
        order: String?
    ): Cursor? = resolver.query(Uri.parse(uri), projection, selection, arguments, order)

    override fun readText(partId: String): String? =
        resolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.bufferedReader()?.use { it.readText() }
}
