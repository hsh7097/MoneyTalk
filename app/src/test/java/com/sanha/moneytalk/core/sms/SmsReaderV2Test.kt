package com.sanha.moneytalk.core.sms

import android.database.Cursor
import com.sanha.moneytalk.core.database.SmsBlockedSenderRepository
import com.sanha.moneytalk.core.database.dao.SmsBlockedSenderDao
import com.sanha.moneytalk.core.database.dao.SmsChannelProbeLogDao
import com.sanha.moneytalk.core.database.entity.SmsBlockedSenderEntity
import com.sanha.moneytalk.core.database.entity.SmsChannelProbeLogEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.sync.ProviderReadRangeCalculator
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class SmsReaderV2Test {

    private val reader = SmsReaderV2(
        smsBlockedSenderRepository = SmsBlockedSenderRepository(EmptySmsBlockedSenderDao()),
        channelProbeCollector = SmsChannelProbeCollector(EmptySmsChannelProbeLogDao())
    )

    @Test
    fun `rcs layout text is extracted as sms body`() {
        val layout = JsonObject().apply {
            addProperty("widget", "LinearLayout")
            add(
                "children",
                JsonArray().apply {
                    add(textView("스마일카드승인 하*현"))
                    add(textView("491,770원 일시불"))
                    add(textView("05/06 01:16 G마켓_스마일카드"))
                    add(textView("누적527,270원"))
                }
            )
        }
        val rawBody = JsonObject().apply {
            addProperty("layout", layout.toString())
        }.toString()

        val extracted = reader.extractRcsText(rawBody)

        assertEquals(
            listOf(
                "스마일카드승인 하*현",
                "491,770원 일시불",
                "05/06 01:16 G마켓_스마일카드",
                "누적527,270원"
            ).joinToString("\n"),
            extracted
        )
    }

    @Test
    fun rcsLookupKeepsThePreviousReceiptKeyOnlyWhenTheSelectedTextChanges() {
        val sender = "15885000"
        val time = 1_798_498_800_000L
        val title = "[우리은행] 12/29 08:00 입금 18,000원"
        val content = "$title 가상회사"
        for (raw in listOf(
            """{"title":"$title","content":"$content"}""",
            """{"card":{"title":"$title","content":{"description":"$content"}}}"""
        )) {
            val body = reader.extractRcsText(raw)
            assertEquals(content, body)
            assertEquals(18_000, SmsIncomeParser.extractIncomeAmount(body))
            assertEquals(SmsInput.key(sender, title, time), reader.previousRcsId(sender, raw, body, time))
        }
        val same = """{"title":"안내","body":"$content"}"""
        assertEquals(null, reader.previousRcsId(sender, same, reader.extractRcsText(same), time))
    }

    @Test
    fun layoutWinsOverShortTitlesAndDoesNotIncludeButtonText() {
        val receipt = listOf("가상 신용카드 승인", "12,300원 일시불", "10/02 15:30 샘플약국")
        val layout = JsonObject().apply {
            add("children", JsonArray().apply {
                receipt.forEach { add(textView(it)) }
                add(JsonObject().apply {
                    addProperty("widget", "Button")
                    addProperty("text", "취소하기 90,000원")
                    add("children", JsonArray().apply { add(textView("입금 900원")) })
                })
            })
        }
        for (stringLayout in listOf(false, true)) {
            for (title in listOf(null, "카드 승인", "잔액 100,000원")) {
                val card = JsonObject().apply {
                    if (title != null) addProperty("title", title)
                    if (stringLayout) addProperty("layout", layout.toString()) else add("layout", layout)
                }
                val body = reader.extractRcsText(card.toString())
                assertEquals(receipt.joinToString("\n"), body)
                assertEquals(SmsType.PAYMENT, SmsIncomeFilter().classify(body).first)
                assertEquals(12_300, PaymentAmountPolicy.find(body)?.value)
            }
        }
    }

    @Test
    fun aNestedReceiptKeepsFailureOrRefundInTheTitle() {
        val receipt = "신한카드 승인 12,300원 일시불 10/02 15:30 샘플약국"
        for ((title, expected) in mapOf(
            "카드 승인" to SmsType.PAYMENT, "카드 승인 거절" to SmsType.SKIP,
            "승인취소" to SmsType.SKIP, "승인취소 처리 중" to SmsType.SKIP
        )) {
            val raw = JsonObject().apply {
                addProperty("title", title)
                add("actions", JsonObject().apply { addProperty("text", "주문 취소 30,000원") })
                add("generalPurposeCard", JsonObject().apply {
                    addProperty("content", JsonObject().apply { addProperty("description", receipt) }.toString())
                })
            }
            val body = reader.extractRcsText(raw.toString())
            assertEquals(title, expected, SmsIncomeFilter().classify(body).first)
            if ("취소" in title) assertEquals(0, SmsIncomeParser.extractIncomeAmount(body))
        }
    }

    @Test
    fun cancellationHeaderDoesNotTurnAnOriginalOrPartialAmountIntoAFullRefund() {
        for (description in listOf("원승인 12,300원", "일부 취소 신한카드 승인 12,300원", "부분취소 신한카드 승인 12,300원")) {
            val raw = """{"title":"승인취소","body":"신한카드 $description 10/02 15:30 샘플약국"}"""
            assertEquals(0, IncomeAmountParser.extract(reader.extractRcsText(raw)))
        }
    }

    @Test
    fun rcsTitleCanSupplyAMissingDirectionButActionsAloneAreNotReceipts() {
        val raw = """{"title":"신한카드 승인","body":"12,300원 일시불 10/02 15:30 샘플약국"}"""
        val body = reader.extractRcsText(raw)
        assertEquals(SmsType.PAYMENT, SmsIncomeFilter().classify(body).first)
        assertEquals(12_300, PaymentAmountPolicy.find(body)?.value)
        assertEquals("", reader.extractRcsText("""{"actions":{"text":"신한카드 승인 12,300원 10/02 테스트"}}"""))
        assertEquals("안내", reader.extractRcsText("""{"title":"안내"}"""))
        assertEquals("일반 문자", reader.extractRcsText("일반 문자"))
    }

    @Test
    fun statusOnlyTitlesAndTransactionButtonsCannotOverrideTheActualReceipt() {
        val receipt = "신한카드 승인 12,300원 10/02 15:30 샘플약국"
        for (title in listOf("거절", "처리 중", "실패", "보류", "한도초과", "승인되지 않았습니다")) {
            val raw = """{"title":"$title","body":"$receipt"}"""
            val body = reader.extractRcsText(raw)
            assertEquals(title, SmsType.SKIP, SmsIncomeFilter().classify(body).first)
        }
        val control = """{"content":{"widget":"TextView","text":"승인취소 90,000원","action":"open"},"body":"$receipt"}"""
        assertEquals(receipt, reader.extractRcsText(control))
    }

    @Test
    fun aRejectionTitleCannotBeDiscardedJustBecauseTheFooterMentionsRejection() {
        val receipt = "신한카드 승인 12,300원 10/02 15:30 샘플약국"
        for (title in listOf("거절", "승인거절", "실패")) {
            val raw = JsonObject().apply {
                addProperty("title", title)
                addProperty("body", "$receipt\n$title 문의 고객센터")
            }
            val body = reader.extractRcsText(raw.toString())
            assertEquals(title, SmsType.SKIP, SmsIncomeFilter().classify(body).first)
        }
    }

    @Test
    fun emptyInboxIsSuccessfulButNullExceptionAndInvalidHeadersAreFailures() {
        for (state in listOf("empty", "null", "error", "missingDate", "missingId")) {
            val source = FakeMms(state)
            val result = reader.readAllMmsByDateRange(source, 0, 36_000_000, emptySet())
            assertEquals(state, state == "empty", result.readSucceeded)
            assertTrue(result.messages.isEmpty())
            assertEquals(1, source.inboxQueries)
        }
    }

    @Test
    fun addressAndBodyFailuresCannotCommitAPartialReceipt() {
        for (state in listOf("addressError", "recipientOnly", "bodyError", "partError", "partialBody", "missingType")) {
            val source = FakeMms(state)
            val result = reader.readAllMmsByDateRange(source, 0, 36_000_000, emptySet())
            assertFalse(state, result.readSucceeded)
            assertTrue(state, result.messages.isEmpty())
            assertEquals(1, source.inboxQueries)
        }
    }

    @Test
    fun mediaOnlyAndBlockedMessagesDoNotCausePerpetualRetries() {
        for (state in listOf("image", "blocked")) {
            val source = FakeMms(state)
            val blocked = if (state == "blocked") setOf("15998000") else emptySet()
            val result = reader.readAllMmsByDateRange(source, 0, 36_000_000, blocked)
            assertTrue(result.readSucceeded)
            assertTrue(result.messages.isEmpty())
            if (state == "blocked") assertEquals(0, source.partQueries)
        }
    }

    @Test
    fun failedBulkQueryCanBeRecoveredByASingleMessageQuery() {
        val source = FakeMms("bulkError")
        val result = reader.readAllMmsByDateRange(source, 0, 36_000_000, emptySet())
        assertTrue(result.readSucceeded)
        assertEquals(listOf(source.body), result.messages.map { it.body })
        assertEquals(2, source.partQueries)
    }

    @Test
    fun failedMmsIsRecoveredOnceAndTheOtherChannelsAreNotDuplicated() = runBlocking {
        val source = FakeMms("error")
        val dao = RecordingIncomeDao()
        val hour = 3_600_000L
        var inboxEnd = 8 * hour
        var rcsEnd = 8 * hour
        val sms = SmsInput.fromInbox("15885000", "[우리은행] 입금 18,000원 가상회사", 9 * hour, 0L)
        val rcs = SmsInput.fromInbox("15881688", "[국민은행] 입금 12,000원 가상가게", 9 * hour, 0L)
        suspend fun sync(now: Long, rcsAvailable: Boolean) {
            val start = (inboxEnd - 300_000L).coerceAtLeast(0)
            val rcsStart = ProviderReadRangeCalculator.calculateCatchUpStart(now, rcsEnd, 0L, 300_000L)
            val mms = reader.readAllMmsByDateRange(source, start, now, emptySet())
            val inputs = buildList {
                if (sms.date in start..now) add(sms)
                if (rcsAvailable && rcs.date in rcsStart..now) add(rcs)
                addAll(mms.messages)
            }
            val result = SmsReaderV2.SmsReadResult(inputs, true, mms.readSucceeded, rcsAvailable)
            assertEquals(mms.readSucceeded, result.canProcess(requireCompleteInbox = true))
            assertTrue(result.canProcess(requireCompleteInbox = false))
            assertFalse(result.copy(smsProviderReadSucceeded = false).canProcess(requireCompleteInbox = false))
            for (input in result.messages) {
                assertEquals(SmsType.INCOME, SmsIncomeFilter().classify(input.body).first)
                dao.insertIngested(IncomeEntity(
                    smsId = input.id, senderAddress = input.address, originalSms = input.body,
                    amount = SmsIncomeParser.extractIncomeAmount(input.body), dateTime = input.date,
                    source = "가상회사", description = "입금", type = "입금", isRecurring = false
                ))
            }
            result.saveSuccessfulScans(now, { inboxEnd = it }, { rcsEnd = it })
        }
        sync(10 * hour, true)
        sync(11 * hour, false)
        assertEquals(8 * hour, inboxEnd)
        assertEquals(10 * hour, rcsEnd)
        assertEquals(listOf(18_000, 12_000), dao.rows.values.map { it.amount })
        assertEquals(2, source.inboxQueries)
        source.state = "available"
        sync(12 * hour, true)
        assertEquals(12 * hour, inboxEnd)
        assertEquals(12 * hour, rcsEnd)
        sync(13 * hour, true)
        assertEquals(13 * hour, inboxEnd)
        assertEquals(4, source.inboxQueries)
        assertEquals(listOf(18_000, 12_000, 30_000), dao.rows.values.map { it.amount })
    }

    private class FakeMms(var state: String) : MmsProvider {
        var inboxQueries = 0
        var partQueries = 0
        val body = "[신한은행] 12/22 09:00 입금 30,000원 가상회사"

        override fun query(
            uri: String, projection: Array<String>, selection: String?, arguments: Array<String>?, order: String?
        ): Cursor? {
            val columns = projection.toList()
            return when {
                uri.endsWith("/inbox") -> {
                    inboxQueries++
                    when (state) {
                        "null" -> null
                        "error" -> error("simulated unavailable inbox")
                        "empty" -> cursor(columns)
                        "missingDate" -> cursor(columns - "date")
                        "missingId" -> cursor(columns - "_id")
                        else -> {
                            val window = requireNotNull(arguments)
                            if (32_400L in window[0].toLong()..window[1].toLong()) {
                                cursor(columns, mapOf("_id" to "7", "date" to "32400"))
                            } else cursor(columns)
                        }
                    }
                }
                uri.endsWith("/addr") -> if (state == "addressError") null else {
                    val type = if (state == "recipientOnly") "151" else "137"
                    cursor(columns, mapOf("msg_id" to "7", "address" to "+82 1599 8000", "type" to type))
                }
                uri.endsWith("/part") -> {
                    partQueries++
                    val part = mapOf("mid" to "7", "ct" to "text/plain", "_id" to "8")
                    when {
                        state == "bulkError" && columns.contains("mid") -> error("simulated bulk query error")
                        state == "bodyError" -> null
                        state == "missingType" -> cursor(columns - "ct")
                        state == "image" -> cursor(columns, part + ("ct" to "image/jpeg"))
                        state == "partError" -> cursor(columns, part)
                        state == "partialBody" -> cursor(columns, part + ("text" to body), part + ("_id" to "9"))
                        else -> cursor(columns, part + ("text" to body))
                    }
                }
                else -> error("Unexpected provider $uri")
            }
        }

        override fun readText(partId: String): String? = null

        private fun cursor(columns: List<String>, vararg rows: Map<String, String>): Cursor {
            var index = -1
            return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
                fun current() = rows[index][columns[args[0] as Int]]
                when (method.name) {
                    "close" -> Unit
                    "moveToNext" -> ++index < rows.size
                    "moveToFirst" -> { index = 0; rows.isNotEmpty() }
                    "getColumnIndex" -> columns.indexOf(args[0] as String)
                    "getString" -> current()
                    "getInt" -> current()?.toInt() ?: 0
                    "getLong" -> current()?.toLong() ?: 0L
                    "isNull" -> current() == null
                    else -> error("Unexpected cursor call ${method.name}")
                }
            } as Cursor
        }
    }

    private class EmptySmsBlockedSenderDao : SmsBlockedSenderDao {
        override fun observeAll(): Flow<List<SmsBlockedSenderEntity>> = flowOf(emptyList())
        override suspend fun getAllAddresses(): List<String> = emptyList()
        override suspend fun insert(entity: SmsBlockedSenderEntity) = Unit
        override suspend fun deleteByAddress(address: String): Int = 0
    }

    private class EmptySmsChannelProbeLogDao : SmsChannelProbeLogDao {
        override suspend fun insert(log: SmsChannelProbeLogEntity) = Unit
        override suspend fun deleteOlderThan(minCreatedAt: Long): Int = 0
    }

    private fun textView(text: String): JsonObject {
        return JsonObject().apply {
            addProperty("widget", "TextView")
            addProperty("text", text)
        }
    }
}
