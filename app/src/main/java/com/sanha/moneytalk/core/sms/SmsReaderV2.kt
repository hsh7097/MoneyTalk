package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.util.MoneyTalkLogger

import android.content.ContentResolver
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sanha.moneytalk.core.database.SmsBlockedSenderRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SMS/MMS/RCS 통합 읽기 (sms 전용)
 *
 * 기기의 SMS/MMS/RCS 수신함에서 기간별 모든 메시지를 읽어 SmsInput으로 반환합니다.
 * 카드 결제/수입 필터링 없이 전체를 반환하여 sms 파이프라인에서 분류하도록 합니다.
 *
 * MainViewModel의 동기화 경로에서 SmsSyncMessageReader를 통해 호출됩니다.
 * - SMS: content://sms/inbox (date 밀리초)
 * - MMS: content://mms/inbox (date 초 단위 → 밀리초 변환)
 * - RCS: content://im/chat (date 밀리초, 삼성 기기)
 */
@Singleton
class SmsReaderV2 @Inject constructor(
    private val smsBlockedSenderRepository: SmsBlockedSenderRepository,
    private val channelProbeCollector: SmsChannelProbeCollector
) {

    companion object {

        /** 발송 시각 열을 지원하지 않는 문자함에서도 기존 수신 시각으로 읽을 수 있게 한다. */
        internal fun queryInbox(query: (Array<String>) -> Cursor?): Cursor? {
            val columns = arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
            val withSentTime = try {
                query(columns + Telephony.Sms.DATE_SENT)
            } catch (error: RuntimeException) {
                if (error !is IllegalArgumentException && error !is SQLiteException &&
                    error !is UnsupportedOperationException
                ) throw error
                null
            }
            return withSentTime ?: query(columns)
        }

        // MMS URI
        private const val MMS_INBOX_URI = "content://mms/inbox"
        private const val MMS_PART_URI = "content://mms/part"

        // RCS (채팅+) URI — 삼성 메시지 앱에서 사용
        private val RCS_URI: Uri by lazy { Uri.parse("content://im/chat") }

        /** RCS JSON에서 텍스트를 찾을 키 목록 */
        private val TEXT_KEYS = listOf("text", "description", "body", "content", "message", "msg")
        private val LEGACY_TEXT_KEYS = listOf("text", "description", "body", "title", "content", "message", "msg")
        private val CONTROL_KEYS = setOf("button", "buttons", "action", "actions", "suggestions", "suggestedActions")
        private val TRANSACTION_WORD = Regex("""승인|출금|입금|결제|취소|환불|송금|인출""")
        private val IMPORTANT_TITLE = Regex("""거절|실패|취소|환불|보류|예정|인증번호|광고|한도\s*초과|잔액\s*부족""")

    }

    data class SmsReadResult(
        val messages: List<SmsInput>,
        val smsProviderReadSucceeded: Boolean,
        val mmsProviderReadSucceeded: Boolean,
        val rcsProviderReadSucceeded: Boolean
    ) {
        val inboxReadSucceeded: Boolean get() = smsProviderReadSucceeded && mmsProviderReadSucceeded
    }

    internal data class ChannelReadResult(
        val messages: List<SmsInput>,
        val readSucceeded: Boolean
    )

    private data class MmsHeader(
        val id: String,
        val dateMs: Long
    )

    /**
     * SMS + MMS + RCS 통합: 특정 기간의 모든 메시지를 SmsInput으로 반환
     *
     * 010/070 개인번호는 금융 힌트 없으면 제외합니다.
     * 카드/수입 필터링은 하지 않고, sms 파이프라인(SmsPreFilter → SmsIncomeFilter)에서 처리합니다.
     *
     * @param contentResolver ContentResolver
     * @param startDate 시작 시간 (밀리초)
     * @param endDate 종료 시간 (밀리초)
     * @param rcsStartDate RCS provider만 별도로 다시 읽을 시작 시간
     * @param rcsEndDate RCS provider만 별도로 다시 읽을 종료 시간
     * @return 읽은 메시지와 채널별 조회 성공 여부
     */
    suspend fun readAllMessagesByDateRange(
        contentResolver: ContentResolver,
        startDate: Long,
        endDate: Long,
        rcsStartDate: Long = startDate,
        rcsEndDate: Long = endDate
    ): SmsReadResult = coroutineScope {
        val blockedAddressSet = smsBlockedSenderRepository.getBlockedAddressSet()
        val smsDeferred = async {
            readAllSmsByDateRange(contentResolver, startDate, endDate, blockedAddressSet)
        }
        val mmsDeferred = async {
            readAllMmsByDateRange(AndroidMmsProvider(contentResolver), startDate, endDate, blockedAddressSet)
        }
        val rcsDeferred = async {
            readAllRcsByDateRange(contentResolver, rcsStartDate, rcsEndDate, blockedAddressSet)
        }

        val smsResult = smsDeferred.await()
        val mmsResult = mmsDeferred.await()
        val rcsResult = rcsDeferred.await()

        MoneyTalkLogger.i("[SmsReaderV2] 채널별 읽기 결과: SMS=${smsResult.messages.size}, MMS=${mmsResult.messages.size}, RCS=${rcsResult.messages.size}")

        SmsReadResult(
            messages = (smsResult.messages + mmsResult.messages + rcsResult.messages)
                .distinctBy { it.id }
                .sortedByDescending { it.date },
            smsProviderReadSucceeded = smsResult.readSucceeded,
            mmsProviderReadSucceeded = mmsResult.readSucceeded,
            rcsProviderReadSucceeded = rcsResult.readSucceeded
        )
    }

    // ========== SMS 읽기 ==========

    private fun readAllSmsByDateRange(
        contentResolver: ContentResolver,
        startDate: Long,
        endDate: Long,
        blockedAddressSet: Set<String>
    ): ChannelReadResult {
        val result = mutableListOf<SmsInput>()
        var senderSkipCount = 0
        var blockedSenderSkipCount = 0
        var totalCursorCount = 0

        val cursor = try {
            queryInbox { projection ->
                contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    projection,
                    "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} <= ?",
                    arrayOf(startDate.toString(), endDate.toString()),
                    "${Telephony.Sms.DATE} DESC"
                )
            }
        } catch (e: Exception) {
            MoneyTalkLogger.e("[SmsReaderV2][SMS] provider 조회 실패: ${e.message}")
            return ChannelReadResult(emptyList(), readSucceeded = false)
        }

        if (cursor == null) {
            MoneyTalkLogger.e("[SmsReaderV2][SMS] provider cursor null")
            return ChannelReadResult(emptyList(), readSucceeded = false)
        }

        cursor.use {
            val idIndex = it.getColumnIndex(Telephony.Sms._ID)
            val addressIndex = it.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIndex = it.getColumnIndex(Telephony.Sms.BODY)
            val dateIndex = it.getColumnIndex(Telephony.Sms.DATE)
            val sentIndex = it.getColumnIndex(Telephony.Sms.DATE_SENT)
            if (idIndex < 0 || addressIndex < 0 || bodyIndex < 0 || dateIndex < 0) {
                MoneyTalkLogger.e("[SmsReaderV2][SMS] 필수 컬럼 누락")
                return ChannelReadResult(emptyList(), readSucceeded = false)
            }

            while (it.moveToNext()) {
                totalCursorCount++
                it.getString(idIndex) ?: continue
                val address = it.getString(addressIndex) ?: continue
                val body = it.getString(bodyIndex) ?: continue
                val date = it.getLong(dateIndex)

                if (shouldSkipBlockedSender(address, blockedAddressSet)) {
                    channelProbeCollector.collect(
                        channel = "sms_inbox",
                        stage = "blocked_sender",
                        address = address,
                        body = body,
                        timestamp = date
                    )
                    blockedSenderSkipCount++
                    continue
                }

                if (SmsFilter.shouldSkipBySender(address, body)) {
                    channelProbeCollector.collect(
                        channel = "sms_inbox",
                        stage = "sender_skipped",
                        address = address,
                        body = body,
                        timestamp = date
                    )
                    senderSkipCount++
                    continue
                }

                channelProbeCollector.collect(
                    channel = "sms_inbox",
                    stage = "accepted",
                    address = address,
                    body = body,
                    timestamp = date
                )

                val sentAt = if (sentIndex >= 0 && !it.isNull(sentIndex)) it.getLong(sentIndex) else 0L
                result.add(SmsInput.fromInbox(address, body, date, sentAt))
            }
        }

        MoneyTalkLogger.i("[SmsReaderV2][SMS] 총 ${totalCursorCount}건 조회, ${result.size}건 통과, sender스킵=${senderSkipCount}, blocked스킵=${blockedSenderSkipCount}")
        return ChannelReadResult(result, readSucceeded = true)
    }

    // ========== MMS 읽기 ==========

    internal fun readAllMmsByDateRange(
        provider: MmsProvider,
        startDate: Long,
        endDate: Long,
        blockedAddressSet: Set<String>
    ): ChannelReadResult {
        val result = mutableListOf<SmsInput>()
        var senderSkipCount = 0
        var blockedSenderSkipCount = 0
        var totalCursorCount = 0
        val startSec = startDate / 1000
        val endSec = endDate / 1000
        val headers = mutableListOf<MmsHeader>()
        var complete = true

        try {
            val cursor = provider.query(
                MMS_INBOX_URI,
                arrayOf("_id", "date", "msg_box"),
                "date >= ? AND date <= ?",
                arrayOf(startSec.toString(), endSec.toString()),
                "date DESC"
            )

            checkNotNull(cursor).use {
                val idIndex = it.getColumnIndex("_id")
                val dateIndex = it.getColumnIndex("date")
                check(idIndex >= 0 && dateIndex >= 0)

                while (it.moveToNext()) {
                    totalCursorCount++
                    val mmsId = it.getString(idIndex)
                    if (mmsId.isNullOrBlank() || it.isNull(dateIndex)) {
                        complete = false
                        continue
                    }
                    val dateSec = it.getLong(dateIndex)
                    headers.add(MmsHeader(id = mmsId, dateMs = dateSec * 1000))
                }
            }

            if (headers.isNotEmpty()) {
                val addressesById = loadMmsAddresses(provider, headers.map { it.id })
                val acceptedHeaders = mutableListOf<Pair<MmsHeader, String>>()

                for (header in headers) {
                    val address = addressesById[header.id] ?: getMmsAddress(provider, header.id)
                    if (address == null) {
                        complete = false
                        continue
                    }

                    if (shouldSkipBlockedSender(address, blockedAddressSet)) {
                        channelProbeCollector.collect(
                            channel = "mms_inbox",
                            stage = "blocked_sender",
                            address = address,
                            body = "",
                            timestamp = header.dateMs
                        )
                        blockedSenderSkipCount++
                        continue
                    }

                    if (SmsFilter.shouldSkipBySender(address, "")) {
                        channelProbeCollector.collect(
                            channel = "mms_inbox",
                            stage = "sender_skipped",
                            address = address,
                            body = "",
                            timestamp = header.dateMs
                        )
                        senderSkipCount++
                        continue
                    }

                    acceptedHeaders.add(header to address)
                }

                val bodiesById = loadMmsTextBodies(
                    provider = provider,
                    mmsIds = acceptedHeaders.map { it.first.id }
                )

                for ((header, address) in acceptedHeaders) {
                    val body = bodiesById[header.id] ?: getMmsTextBody(provider, header.id)
                    if (body == null) {
                        complete = false
                        continue
                    }
                    if (body.isBlank()) continue

                    channelProbeCollector.collect(
                        channel = "mms_inbox",
                        stage = "accepted",
                        address = address,
                        body = body,
                        timestamp = header.dateMs
                    )

                    result.add(
                        SmsInput(
                            id = generateSmsId(address, body, header.dateMs),
                            body = body,
                            address = address,
                            date = header.dateMs
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            complete = false
            MoneyTalkLogger.e("MMS 읽기 실패: ${e.javaClass.simpleName}")
        }

        MoneyTalkLogger.i("[SmsReaderV2][MMS] 총 ${totalCursorCount}건 조회, ${result.size}건 통과, sender스킵=${senderSkipCount}, blocked스킵=${blockedSenderSkipCount}")
        return ChannelReadResult(result, readSucceeded = complete)
    }

    private fun loadMmsAddresses(
        provider: MmsProvider,
        mmsIds: List<String>
    ): Map<String, String> {
        if (mmsIds.isEmpty()) return emptyMap()

        val result = mutableMapOf<String, String>()
        for (chunk in mmsIds.chunked(400)) {
            val selection = buildInSelection("msg_id", chunk.size)
            try {
                val cursor = provider.query(
                    "content://mms/addr",
                    arrayOf("msg_id", "address", "type"),
                    selection,
                    chunk.toTypedArray(),
                    null
                )
                cursor?.use {
                    val msgIdIndex = it.getColumnIndex("msg_id")
                    val addressIndex = it.getColumnIndex("address")
                    val typeIndex = it.getColumnIndex("type")
                    if (msgIdIndex < 0 || addressIndex < 0 || typeIndex < 0) return@use

                    while (it.moveToNext()) {
                        val msgId = it.getString(msgIdIndex) ?: continue
                        val address = it.getString(addressIndex)
                        if (address.isNullOrBlank() || address == "insert-address-token") continue

                        if (it.getInt(typeIndex) == 137) result[msgId] = address
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MoneyTalkLogger.w("MMS 주소 일괄 조회 실패: ${e.javaClass.simpleName}")
                return result
            }
        }

        return result
    }

    private fun loadMmsTextBodies(
        provider: MmsProvider,
        mmsIds: List<String>
    ): Map<String, String> {
        if (mmsIds.isEmpty()) return emptyMap()

        val bodyPartsById = linkedMapOf<String, StringBuilder>()
        for (chunk in mmsIds.chunked(400)) {
            val selection = buildInSelection("mid", chunk.size)
            try {
                val cursor = provider.query(
                    MMS_PART_URI,
                    arrayOf("_id", "mid", "ct", "text"),
                    selection,
                    chunk.toTypedArray(),
                    null
                )
                cursor?.use {
                    val partIdIndex = it.getColumnIndex("_id")
                    val midIndex = it.getColumnIndex("mid")
                    val contentTypeIndex = it.getColumnIndex("ct")
                    val textIndex = it.getColumnIndex("text")
                    if (partIdIndex < 0 || midIndex < 0 || contentTypeIndex < 0 || textIndex < 0) {
                        return@use
                    }

                    while (it.moveToNext()) {
                        val contentType = checkNotNull(it.getString(contentTypeIndex))
                        if (contentType != "text/plain") continue

                        val mid = checkNotNull(it.getString(midIndex))
                        val body = readTextPart(provider, it, textIndex, partIdIndex)
                        if (body.isNotBlank()) {
                            bodyPartsById.getOrPut(mid) { StringBuilder() }.append(body)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 앞부분만 읽힌 본문으로 거래를 확정하지 않고 해당 묶음은 개별 조회한다.
                chunk.forEach(bodyPartsById::remove)
                MoneyTalkLogger.w("MMS 본문 일괄 조회 실패: ${e.javaClass.simpleName}")
                return bodyPartsById.mapValues { it.value.toString() }
            }
        }

        return bodyPartsById.mapValues { it.value.toString() }
    }

    private fun buildInSelection(columnName: String, size: Int): String {
        val placeholders = List(size) { "?" }.joinToString(",")
        return "$columnName IN ($placeholders)"
    }

    /**
     * MMS 메시지의 텍스트 본문 읽기
     */
    internal fun getMmsTextBody(contentResolver: ContentResolver, mmsId: String): String? =
        getMmsTextBody(AndroidMmsProvider(contentResolver), mmsId)?.takeIf { it.isNotBlank() }

    private fun readTextPart(provider: MmsProvider, row: Cursor, textIndex: Int, idIndex: Int): String {
        val text = row.getString(textIndex)
        if (!text.isNullOrBlank()) return text
        return checkNotNull(provider.readText(checkNotNull(row.getString(idIndex))))
    }

    /** null은 조회 실패, 빈 문자열은 텍스트가 없는 정상 MMS다. */
    private fun getMmsTextBody(provider: MmsProvider, mmsId: String): String? {
        val sb = StringBuilder()
        try {
            val cursor = provider.query(
                MMS_PART_URI,
                arrayOf("_id", "ct", "text"),
                "mid = ?",
                arrayOf(mmsId),
                null
            )
            checkNotNull(cursor).use {
                val ctIndex = it.getColumnIndex("ct")
                val textIndex = it.getColumnIndex("text")
                val idIndex = it.getColumnIndex("_id")
                check(ctIndex >= 0 && textIndex >= 0 && idIndex >= 0)

                while (it.moveToNext()) {
                    if (checkNotNull(it.getString(ctIndex)) == "text/plain") {
                        sb.append(readTextPart(provider, it, textIndex, idIndex))
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MoneyTalkLogger.w("MMS 본문 읽기 실패: ${e.javaClass.simpleName}")
            return null
        }
        return sb.toString()
    }

    /**
     * MMS 발신 번호 읽기
     */
    internal fun getMmsAddress(contentResolver: ContentResolver, mmsId: String): String =
        getMmsAddress(AndroidMmsProvider(contentResolver), mmsId) ?: "unknown"

    private fun getMmsAddress(provider: MmsProvider, mmsId: String): String? {
        try {
            val cursor = provider.query(
                "content://mms/$mmsId/addr",
                arrayOf("address", "type"),
                null,
                null,
                null
            )
            cursor?.use {
                val addressIndex = it.getColumnIndex("address")
                val typeIndex = it.getColumnIndex("type")

                while (it.moveToNext()) {
                    val type = it.getInt(typeIndex)
                    if (type == 137) {
                        val address = it.getString(addressIndex)
                        if (!address.isNullOrBlank() && address != "insert-address-token") {
                            return address
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MoneyTalkLogger.w("MMS 주소 읽기 실패: ${e.javaClass.simpleName}")
        }
        return null
    }

    // ========== RCS (채팅+) 읽기 ==========

    private fun readAllRcsByDateRange(
        contentResolver: ContentResolver,
        startDate: Long,
        endDate: Long,
        blockedAddressSet: Set<String>
    ): ChannelReadResult {
        val result = mutableListOf<SmsInput>()
        var senderSkipCount = 0
        var blockedSenderSkipCount = 0
        var totalCursorCount = 0

        try {
            val cursor = contentResolver.query(
                RCS_URI,
                arrayOf("_id", "address", "body", "date"),
                "date >= ? AND date <= ?",
                arrayOf(startDate.toString(), endDate.toString()),
                "date DESC"
            )
            if (cursor == null) {
                MoneyTalkLogger.w("[SmsReaderV2][RCS] provider cursor null")
                return ChannelReadResult(result, readSucceeded = false)
            }

            cursor.use {
                val idIndex = it.getColumnIndex("_id")
                val addressIndex = it.getColumnIndex("address")
                val bodyIndex = it.getColumnIndex("body")
                val dateIndex = it.getColumnIndex("date")
                if (idIndex < 0 || addressIndex < 0 || bodyIndex < 0 || dateIndex < 0) {
                    MoneyTalkLogger.w("[SmsReaderV2][RCS] 필수 컬럼 누락")
                    return ChannelReadResult(result, readSucceeded = false)
                }

                while (it.moveToNext()) {
                    totalCursorCount++
                    it.getString(idIndex) ?: continue
                    val address = it.getString(addressIndex) ?: continue
                    val rawBody = it.getString(bodyIndex) ?: continue
                    val date = it.getLong(dateIndex)
                    val body = extractRcsText(rawBody)

                    if (body.isBlank()) continue

                    if (shouldSkipBlockedSender(address, blockedAddressSet)) {
                        channelProbeCollector.collect(
                            channel = "rcs_im_chat",
                            stage = "blocked_sender",
                            address = address,
                            body = body,
                            timestamp = date
                        )
                        blockedSenderSkipCount++
                        continue
                    }

                    if (SmsFilter.shouldSkipBySender(address, body)) {
                        channelProbeCollector.collect(
                            channel = "rcs_im_chat",
                            stage = "sender_skipped",
                            address = address,
                            body = body,
                            timestamp = date
                        )
                        senderSkipCount++
                        continue
                    }

                    channelProbeCollector.collect(
                        channel = "rcs_im_chat",
                        stage = "accepted",
                        address = address,
                        body = body,
                        timestamp = date
                    )

                    result.add(
                        SmsInput(
                            id = generateSmsId(address, body, date),
                            body = body,
                            address = address,
                            date = date,
                            previousRcsId = previousRcsId(address, rawBody, body, date)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            MoneyTalkLogger.e("RCS 읽기 실패: ${e.message}")
            return ChannelReadResult(result, readSucceeded = false)
        }

        MoneyTalkLogger.i("[SmsReaderV2][RCS] 총 ${totalCursorCount}건 조회, ${result.size}건 통과, sender스킵=${senderSkipCount}, blocked스킵=${blockedSenderSkipCount}")
        return ChannelReadResult(result, readSucceeded = true)
    }

    /** 수신거부 발신번호 여부 확인 */
    private fun shouldSkipBlockedSender(address: String, blockedAddressSet: Set<String>): Boolean {
        if (blockedAddressSet.isEmpty()) return false
        return SmsFilter.senderKey(address) in blockedAddressSet
    }

    /**
     * RCS 메시지 body에서 실제 텍스트 추출
     *
     * RCS(채팅+) 메시지는 body가 JSON 형태로 저장됨.
     * 제목, 본문, 카드 레이아웃 중 거래 내용을 우선한다. 일반 문자는 그대로 반환한다.
     */
    internal fun extractRcsText(rawBody: String): String {
        if (rawBody.isBlank()) return rawBody

        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{")) return rawBody

        return try {
            extractTextFromNestedRcs(JsonParser.parseString(trimmed).asJsonObject)
        } catch (e: Exception) {
            rawBody
        }
    }

    /** 1.2.0의 본문 선택 순서는 기존 저장·삭제 키를 확인할 때만 재현한다. */
    internal fun previousRcsId(address: String, rawBody: String, body: String, date: Long): String? {
        if (!rawBody.trimStart().startsWith("{") || rawBody == body) return null
        val json = runCatching { JsonParser.parseString(rawBody).asJsonObject }.getOrNull() ?: return null
        val previous = LEGACY_TEXT_KEYS.firstNotNullOfOrNull { key ->
            json.get(key).asStringOrBlank().takeIf { it.isNotBlank() && !it.startsWith("{") }
        } ?: legacyCardText(json, 0) ?: run {
            val texts = mutableListOf<String>()
            json.get("layout").asJsonObjectFromRcsValue()?.let { extractTextsFromLayout(it, texts, legacy = true) }
            if (texts.isEmpty()) rawBody else texts.joinToString("\n")
        }
        return if (previous.hashCode() == body.hashCode()) null else SmsInput.key(address, previous, date)
    }

    private fun legacyCardText(json: JsonObject, depth: Int): String? {
        if (depth > 5) return null
        for (key in LEGACY_TEXT_KEYS) {
            val raw = json.get(key) ?: continue
            val text = raw.asStringOrBlank()
            if (text.isNotBlank() && !text.startsWith("{")) return text
            raw.asJsonObjectFromRcsValue()?.let { child ->
                legacyCardText(child, depth + 1)?.let { return it }
            }
        }
        for ((_, child) in json.entrySet()) {
            if (child.isJsonObject) legacyCardText(child.asJsonObject, depth + 1)?.let { return it }
        }
        return null
    }

    /**
     * 같은 내용을 여러 형식으로 싣는 경우 하나만 선택한다. 버튼과 제목의 잔액은 합치지 않는다.
     */
    private fun extractTextFromNestedRcs(json: JsonObject, depth: Int = 0): String {
        val widget = json.get("widget").asStringOrBlank()
        if (depth > 5 || widget.endsWith("Button") || (widget.isNotBlank() && json.has("action"))) return ""
        val candidates = mutableListOf<String>()
        val title = json.get("title").asStringOrBlank().trim()
        for (key in TEXT_KEYS) {
            val raw = json.get(key) ?: continue
            val nested = raw.asJsonObjectFromRcsValue()
            if (nested != null) {
                candidates += extractTextFromNestedRcs(nested, depth + 1)
            } else {
                candidates += raw.asStringOrBlank()
            }
        }
        for ((key, child) in json.entrySet()) {
            if (key in TEXT_KEYS || key in CONTROL_KEYS || key == "title") continue
            if (key == "layout") {
                val layout = child.asJsonObjectFromRcsValue() ?: continue
                val texts = mutableListOf<String>()
                extractTextsFromLayout(layout, texts)
                candidates += texts.joinToString("\n")
            } else if (child.isJsonObject) {
                candidates += extractTextFromNestedRcs(child.asJsonObject, depth + 1)
            }
        }
        if (title.isNotBlank()) candidates += title
        val body = candidates.filter(String::isNotBlank).maxByOrNull {
            val hasAmount = PaymentAmountPolicy.find(it) != null || IncomeAmountParser.extract(it) > 0
            val hasAction = TRANSACTION_WORD.containsMatchIn(it)
            (if (hasAmount) 2 else 0) + (if (hasAction) 1 else 0)
        } ?: return ""
        if (title.isBlank() || body == title) return body
        // 본문 아래 '거절 문의'가 있어도 제목에서 확인한 실제 거절 상태는 유지한다.
        if (TransactionMessagePolicy.isIncomplete(title)) {
            return if (TransactionMessagePolicy.isIncomplete(body)) body else "$title\n$body"
        }
        if (body.contains(title)) return body
        val suppliesDirection = !TRANSACTION_WORD.containsMatchIn(body) && TRANSACTION_WORD.containsMatchIn(title)
        return if (suppliesDirection || IMPORTANT_TITLE.containsMatchIn(title)) {
            "$title\n$body"
        } else body
    }

    /**
     * RCS layout JSON에서 모든 TextView의 text 값을 재귀적으로 추출
     */
    private fun extractTextsFromLayout(
        json: JsonObject, texts: MutableList<String>, depth: Int = 0, legacy: Boolean = false
    ) {
        val widget = json.get("widget").asStringOrBlank()
        if (depth > 12 || (!legacy && (widget.endsWith("Button") || json.has("action")))) return
        if (widget == "TextView") {
            val text = json.get("text").asStringOrBlank()
            if (text.isNotBlank()) {
                texts.add(text)
            }
        }

        val children = json.get("children")
        if (children != null && children.isJsonArray) {
            for (child in children.asJsonArray) {
                if (child.isJsonObject) extractTextsFromLayout(child.asJsonObject, texts, depth + 1, legacy)
            }
        }
    }

    private fun JsonElement?.asStringOrBlank(): String {
        if (this == null || isJsonNull || !isJsonPrimitive) return ""
        return runCatching { asString }.getOrDefault("")
    }

    private fun JsonElement?.asJsonObjectFromRcsValue(): JsonObject? {
        if (this == null || isJsonNull) return null
        if (isJsonObject) return asJsonObject

        val value = asStringOrBlank().trim()
        if (!value.startsWith("{")) return null
        return runCatching { JsonParser.parseString(value).asJsonObject }.getOrNull()
    }

    // ========== 유틸리티 ==========

    /**
     * SMS 고유 ID 생성
     * 중복 저장 방지를 위해 발신번호 + 시간 + 본문 해시로 구성
     */
    private fun generateSmsId(address: String, body: String, date: Long): String {
        return "${SmsFilter.normalizeAddress(address)}_${date}_${body.hashCode()}"
    }
}
