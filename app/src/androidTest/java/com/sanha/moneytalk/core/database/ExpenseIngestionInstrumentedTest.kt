package com.sanha.moneytalk.core.database

import android.content.Context
import com.google.gson.Gson
import java.io.File
import com.sanha.moneytalk.core.sms.SmsFallbackQueue
import com.sanha.moneytalk.core.sms.SmsFallbackScheduler
import com.sanha.moneytalk.core.database.entity.SmsRegexRuleEntity
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.dao.ExpenseIngestionResult
import com.sanha.moneytalk.core.database.dao.IncomeDao
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.StoreRuleEntity
import com.sanha.moneytalk.core.model.SmsAnalysisResult
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.notification.SmsNotificationManager
import com.sanha.moneytalk.core.sms.SmsChannelProbeCollector
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.sms.KbCheckCardPayments
import com.sanha.moneytalk.core.sms.SmsEmbeddingService
import com.sanha.moneytalk.core.sms.SmsIncomeFilter
import com.sanha.moneytalk.core.sms.SmsInstantProcessor
import com.sanha.moneytalk.core.sms.SmsIngestionWriter
import com.sanha.moneytalk.core.sms.SmsInput
import com.sanha.moneytalk.core.sms.SmsParseResult
import com.sanha.moneytalk.core.sms.SmsPreFilter
import com.sanha.moneytalk.core.sms.SmsRegexRuleMatcher
import com.sanha.moneytalk.core.sms.SmsRuleCounters
import com.sanha.moneytalk.core.sms.SmsTemplateEngine
import com.sanha.moneytalk.core.sms.SmsTransactionDateResolver
import com.sanha.moneytalk.core.ui.ClassificationState
import com.sanha.moneytalk.core.util.CategoryReferenceProvider
import com.sanha.moneytalk.core.util.StoreNameGrouper
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.home.data.CategoryClassifierService
import com.sanha.moneytalk.feature.home.data.CategoryClassifierServiceImpl
import com.sanha.moneytalk.feature.home.data.CategoryRepository
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.GeminiCategoryRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.home.data.StoreEmbeddingRepositoryImpl
import com.sanha.moneytalk.feature.home.data.StoreRuleRepository
import com.sanha.moneytalk.feature.spendingalert.AlertPeriod
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertOptions
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertPolicy
import com.sanha.moneytalk.feature.transactionactions.data.TransactionQuickActionService
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.Locale
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExpenseIngestionInstrumentedTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: ExpenseRepository
    private lateinit var writer: SmsIngestionWriter
    private val classifier = LocalCategoryClassifier()
    private lateinit var classificationState: ClassificationState
    private val baseTime = 1_783_332_000_000L
    private val preferenceName = "ingestion_test_${UUID.randomUUID()}"
    private lateinit var trackerContext: Context

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        trackerContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(preferenceName, mode)
        }
        DeletedSmsTracker.init(trackerContext)
        DeletedSmsTracker.clear()
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).build()
        repository = ExpenseRepository(database.expenseDao())
        classificationState = ClassificationState()
        writer = SmsIngestionWriter(
            repository,
            IncomeRepository(database.incomeDao()),
            classifier,
            StoreRuleRepository(database.storeRuleDao()),
            classificationState,
            database
        )
    }

    @After
    fun tearDown() {
        database.close()
        DeletedSmsTracker.clear()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        DeletedSmsTracker.init(context)
        context.deleteSharedPreferences(preferenceName)
    }

    @Test
    fun embeddingMigrationReadsOnlyDistinctPurchaseNamesWithoutChangingTheLedger() = runBlocking(Dispatchers.IO) {
        val dao = database.expenseDao()
        val purchase = expense("shop").copy(storeName = "상점A", category = "식비")
        val savedId = dao.insert(purchase)
        dao.insert(purchase.copy(smsId = "duplicate-shop"))
        dao.insert(expense("pending").copy(storeName = "상점B", category = "미분류"))
        dao.insert(expense("transfer").copy(storeName = "현금이체", transactionType = "TRANSFER"))
        database.incomeDao().insert(refundNotice().copy(smsId = "other"))
        dao.insert(expense("paired").copy(storeName = "연결이체", transferPeerSmsId = "other"))
        dao.insert(expense("space").copy(storeName = "\t　 "))

        assertEquals(listOf("상점A", "상점B"), dao.getMerchantNamesForEmbedding())
        assertEquals(purchase.copy(id = savedId), dao.getExpenseById(savedId))
    }

    @Test
    fun incrementalBankPaymentAndRefundSaveWithoutRemoteCategoryCheck() = runBlocking(Dispatchers.IO) {
        classifier.localCategory = "미분류"
        val payment = parsedExpense(kbExpense(bank = true))
        val body = "KB국민체크1234\n승인취소\n5,000원\n테스트상점\n고객명\n홍*동님\n승인시각\n12/14 18:49"
        val refund = SmsInput(SmsInput.key("15881688", body, baseTime), body, "15881688", baseTime)
        val result = writer.write(
            listOf(payment.copy(analysis = payment.analysis.copy(category = "미분류"))),
            listOf(refund),
            requireNotNull(classificationState.captureRegistrationEpoch())
        )
        assertEquals(1, result.expenses.newCount)
        assertEquals(1, result.incomes.newCount)
        assertEquals(1, result.incomes.newRefundCount)
        assertEquals("미분류", database.expenseDao().getExpenseBySmsId(payment.input.id)?.category)
        assertEquals(5_000, database.incomeDao().getIncomeBySmsId(refund.id)?.amount)
        assertEquals(0, classifier.availabilityChecks)
        assertEquals(false, classifier.remoteAllowed)
    }

    @Test
    fun delayedClassificationNeverReplacesAUserMapping() = runBlocking(Dispatchers.IO) {
        val categories = CategoryRepository(database.categoryMappingDao())
        categories.saveMapping("테스트상점", "식비", "user")
        categories.saveMappings(listOf("테스트상점" to "의료/건강", "두번째상점" to "구독"), "gemini")
        val kept = requireNotNull(database.categoryMappingDao().getCategoryByStoreName("테스트상점"))
        assertEquals("user", kept.source)
        assertEquals("식비", kept.category)
        categories.saveMappings(listOf("테스트 상점" to "의료/건강"), "local")
        assertEquals(2, database.categoryMappingDao().getMappingCount())
        assertEquals("구독", categories.getCategoryByStoreName("두번째상점"))
    }

    @Test
    fun exactUserMappingSurvivesSingleAutomaticWritesAndOverlappingNames() = runBlocking(Dispatchers.IO) {
        val categories = CategoryRepository(database.categoryMappingDao())
        categories.saveMapping("쿠팡", "온라인쇼핑", "user")
        categories.saveMapping("쿠팡", "식비", "vector")
        categories.saveMapping("쿠\t팡", "기타", "local")
        assertEquals(1, categories.getMappingCount())
        assertEquals("온라인쇼핑", categories.getCategoryByStoreName(" 쿠 팡 "))
        assertEquals(null, categories.getCategoryByStoreName("쿠팡이츠"))
        assertEquals(null, categories.getCategoryByStoreName("쿠"))
        assertEquals(null, categories.getCategoryByStoreName("%"))
    }

    @Test
    fun parsedUnknownSmsEnqueuesExactlyOneCategoryTaskWithoutNetwork() = runBlocking(Dispatchers.IO) {
        val address = "15880000"
        val store = "가상오솔길"
        val body = "가상 체크카드 승인 18,721원 $store"
        database.smsRegexRuleDao().insert(SmsRegexRuleEntity(
            senderAddress = address, type = "expense", ruleKey = "unit-receipt",
            bodyRegex = """가상 (체크카드) 승인 ([0-9,]+)원 (가상오솔길)""",
            amountGroup = "2", storeGroup = "3", cardGroup = "1"
        ))
        val file = File(trackerContext.cacheDir, "test-queue-${UUID.randomUUID()}.json")
        try {
            val queue = SmsFallbackQueue(file, Gson())
            val scheduler = SmsFallbackScheduler(trackerContext, queue, classificationState)
            // Simulate an active OS job: enqueue in real durable storage without starting any network service.
            scheduler.onJobStarted()
            val processor = instantProcessor(categoryScheduler = scheduler)
            suspend fun receive() = processor.processAndSave(address, body, baseTime, showUserNotification = false)
            val saved = (receive() as SmsInstantProcessor.Result.Expense).entity
            assertEquals(store, saved.storeName)
            assertEquals("미분류", repository.getExpenseById(saved.id)?.category)
            assertEquals(SmsInstantProcessor.Result.Skipped, receive())
            val pending = SmsFallbackQueue(file, Gson()).pendingCategories().single()
            assertEquals(saved.id, pending.rowId)
            assertEquals(0L, pending.popupReceivedAt)
            assertFalse(file.readText().contains(store))
            assertFalse(file.readText().contains(address))
            assertFalse(file.readText().contains(body))
        } finally {
            file.delete()
        }
    }

    @Test
    fun singleSmsStoresLocalCategoryBeforeAlertAndPreservesEditedRedelivery() = runBlocking(Dispatchers.IO) {
        val processor = instantProcessor()
        val store = "가상 NETFLIX"
        val (input, parsed) = syntheticReviewedPurchase(store, baseTime)
        suspend fun receive() = processor.processAndSave(
            input.address, input.body, input.date, showUserNotification = false, reviewedPayment = parsed
        )
        val saved = (receive() as SmsInstantProcessor.Result.Expense).entity
        val row = checkNotNull(repository.getExpenseById(saved.id))
        val options = SpendingAlertOptions(enabled = true, categories = setOf("구독"))
        assertEquals("구독", row.category)
        assertEquals("구독", SpendingAlertPolicy.group(row, options))
        assertEquals(0, database.categoryMappingDao().getMappingCount())

        repository.updateCategoryById(saved.id, "가상 나의 분류")
        assertEquals(SmsInstantProcessor.Result.Skipped, receive())
        assertEquals("가상 나의 분류", repository.getExpenseById(saved.id)?.category)
        assertEquals(0, database.categoryMappingDao().getMappingCount())
    }

    @Test
    fun singleReceiptCategoryTallyUsesOnlyUniqueVisiblePeriodPurchases() = runBlocking(Dispatchers.IO) {
        val processor = instantProcessor()
        val options = SpendingAlertOptions(enabled = true, categories = setOf("구독"))
        val (input, parsed) = syntheticReviewedPurchase("가상 NETFLIX", baseTime, amount = 18_721)
        suspend fun receive() = processor.processAndSave(
            input.address, input.body, input.date, showUserNotification = false, reviewedPayment = parsed
        )

        val period = AlertPeriod.at(baseTime, startDay = 1)
        suspend fun seed(key: String, amount: Int, category: String, at: Long) = repository.insert(
            ExpenseEntity(
                amount = amount, storeName = "가상 $key", category = category, cardName = "가상카드",
                dateTime = at, originalSms = "", smsId = "test_$key"
            )
        )
        val earlier = seed("첫구독", 10_000, "구독", period.start + 60_000)
        seed("식사", 35_000, "식비", period.start + 120_000)
        seed("미확인", 7_300, "미분류", period.start + 180_000)
        seed("전월", 4_500, "구독", period.previousStart + 60_000)

        val saved = (receive() as SmsInstantProcessor.Result.Expense).entity
        assertEquals(SmsInstantProcessor.Result.Skipped, receive())
        val row = checkNotNull(repository.getExpenseById(saved.id))
        val rows = repository.getExpensesByDateRangeOnce(period.previousStart, period.through)
        val refunds = IncomeRepository(database.incomeDao()).returnedByPurchase(rows) { it }
        val notice = checkNotNull(SpendingAlertPolicy.summarize(row, rows, refunds, options, period))
        assertEquals("구독", notice.group)
        assertEquals(18_721, notice.amount)
        assertEquals(2, notice.current.count)
        assertEquals(28_721L, notice.current.amount)
        assertEquals(setOf(earlier, saved.id), notice.monthlyIds.toSet())
        assertEquals(1, notice.previous.count)
        assertEquals(4_500L, notice.previous.amount)
        assertEquals(0, database.categoryMappingDao().getMappingCount())
        assertEquals(0, database.storeEmbeddingDao().getEmbeddingCount())
    }

    @Test
    fun unknownSingleSmsAndGenericNotificationKeepPreviousBatchEligibility() = runBlocking(Dispatchers.IO) {
        val processor = instantProcessor()
        val (input, parsed) = syntheticReviewedPurchase("가상 별빛공방", baseTime)
        val sms = processor.processAndSave(
            input.address, input.body, input.date, showUserNotification = false, reviewedPayment = parsed
        ) as SmsInstantProcessor.Result.Expense

        suspend fun receiveApp(store: String, amount: String, time: Long): ExpenseEntity {
            val result = processor.processAppNotificationAndSave(
                "example.synthetic", "가상카드", "승인 ${amount}원\n가맹점: $store",
                time, showUserNotification = false
            ) as SmsInstantProcessor.Result.Expense
            return checkNotNull(repository.getExpenseById(result.entity.id))
        }
        val generic = receiveApp("가상 윤슬공방", "2,300", baseTime + 61_000)
        val known = receiveApp("가상 NOTION", "3,400", baseTime + 122_000)
        assertEquals("미분류", repository.getExpenseById(sms.entity.id)?.category)
        assertEquals("기타", generic.category)
        assertEquals("구독", known.category)
        assertEquals(listOf(sms.entity.id), repository.getExpensesByCategoryOnce("미분류").map { it.id })
        assertEquals(0, database.categoryMappingDao().getMappingCount())
    }

    @Test
    fun merchantHintKeepsOneOffEditWhenSmsReplacesAppNotification() = runBlocking(Dispatchers.IO) {
        val store = "가상 NETFLIX"
        val processor = instantProcessor()
        val (input, parsed) = syntheticReviewedPurchase(store, baseTime)
        val app = processor.processAppNotificationAndSave(
            "example.synthetic", "가상카드", "승인 1,200원\n가맹점: $store",
            baseTime, showUserNotification = false
        ) as SmsInstantProcessor.Result.Expense
        assertEquals("구독", app.entity.category)
        repository.updateCategoryById(app.entity.id, "가상 이 거래만")
        val result = processor.processAndSave(
            input.address, input.body, input.date, showUserNotification = true, reviewedPayment = parsed
        ) as SmsInstantProcessor.Result.Expense
        // 이 테스트의 팝업은 요청 시 실패한다. 정본 교체에서 새 알림을 시도하지 않았어야 한다.
        val canonical = repository.getAllExpensesOnce().single()
        assertEquals(app.entity.id, canonical.id)
        assertEquals(input.id, canonical.smsId)
        assertEquals("가상 이 거래만", canonical.category)
        assertEquals(canonical, result.entity)
        assertEquals(0, database.categoryMappingDao().getMappingCount())
    }

    @Test
    fun maskedMerchantAndPaymentProcessorDoNotChangeCardPurchaseTypeOrPendingCategory() = runBlocking(Dispatchers.IO) {
        val processor = instantProcessor()
        listOf("가*나", "가상 KCP").forEachIndexed { index, store ->
            val (input, parsed) = syntheticReviewedPurchase(store, baseTime + index * 120_000L)
            val result = processor.processAndSave(
                input.address, input.body, input.date, showUserNotification = false, reviewedPayment = parsed
            ) as SmsInstantProcessor.Result.Expense
            val row = checkNotNull(repository.getExpenseById(result.entity.id))
            assertEquals("미분류", row.category)
            assertEquals("EXPENSE", row.transactionType)
            assertEquals("", row.transferDirection)
        }
    }

    @Test
    fun savedRuleAndManualEtcWinOverSingleReceiptRuleWithoutLearning() = runBlocking(Dispatchers.IO) {
        val processor = instantProcessor()
        val categories = CategoryRepository(database.categoryMappingDao())
        val store = "가상 NETFLIX"
        suspend fun receive(at: Long): ExpenseEntity {
            val (input, parsed) = syntheticReviewedPurchase(store, at)
            val result = processor.processAndSave(
                input.address, input.body, at, showUserNotification = false, reviewedPayment = parsed
            ) as SmsInstantProcessor.Result.Expense
            return checkNotNull(repository.getExpenseById(result.entity.id))
        }

        categories.saveMapping("가상netflix", "기타", "user")
        assertEquals("기타", receive(baseTime).category)
        val app = processor.processAppNotificationAndSave(
            "example.synthetic", "가상카드", "승인 4,500원\n가맹점: $store",
            baseTime + 60_000, showUserNotification = false
        ) as SmsInstantProcessor.Result.Expense
        assertEquals("기타", repository.getExpenseById(app.entity.id)?.category)
        StoreRuleRepository(database.storeRuleDao()).upsert(
            StoreRuleEntity(keyword = "가상 NETFLIX", category = "가상 나의 분류", isFixed = true)
        )
        val ruled = receive(baseTime + 120_000)
        assertEquals("가상 나의 분류", ruled.category)
        assertTrue(ruled.isFixed)
        val mapping = categories.getAllMappingsOnce().single()
        assertEquals("user", mapping.source)
        assertEquals("기타", mapping.category)
    }

    private fun syntheticReviewedPurchase(store: String, at: Long, amount: Int = 1_200): Pair<SmsInput, SmsParseResult> {
        val address = "15880000"
        val amountText = String.format(Locale.ROOT, "%,d", amount)
        val body = "가상 체크카드 승인 ${amountText}원 가맹점: $store"
        val input = SmsInput(SmsInput.key(address, body, at), body, address, at)
        val analysis = SmsAnalysisResult(amount, store, "미분류", DateUtils.formatDateTime(at), "가상카드")
        return input to SmsParseResult(input, analysis, tier = 1, confidence = 1f)
    }

    @Test
    fun instantSmsAndNotificationsApplyLearnedCategoriesBeforeParserHints() = runBlocking(Dispatchers.IO) {
        val categories = CategoryRepository(database.categoryMappingDao())
        categories.saveMapping("테스트 상점", "구독", "user")
        categories.saveMapping("테스트 마트", "의료/건강", "gemini")
        val processor = instantProcessor()
        val payment = parsedExpense(kbExpense(bank = false))
        val input = payment.input
        val sms = processor.processAndSave(
            input.address, input.body, input.date, showUserNotification = false, reviewedPayment = payment
        )
        assertEquals("구독", (sms as SmsInstantProcessor.Result.Expense).entity.category)
        SmsInstantProcessor.clearPendingReconciliationIds(listOf(input.id))
        val notification = processor.processAppNotificationAndSave(
            "com.example.wallet", "SSGPAY",
            "[결제 알림]\n일시: 09/01 12:34\n금액: 12,300원\n가맹점: 테스트마트\nSSGPAY",
            baseTime, showUserNotification = false
        )
        assertEquals("의료/건강", (notification as SmsInstantProcessor.Result.Expense).entity.category)
    }

    @Test
    fun syncAndBackgroundReuseLocalResultsAndLeaveUserRulesInControl() = runBlocking(Dispatchers.IO) {
        val mappings = database.categoryMappingDao()
        val categories = CategoryRepository(mappings)
        val rules = StoreRuleRepository(database.storeRuleDao())
        val embeddings = SmsEmbeddingService()
        val income = IncomeRepository(database.incomeDao())
        val remote = object : GeminiCategoryRepository {
            override suspend fun hasApiKey() = error("Unexpected availability check")
            override suspend fun canAttemptClassification() = error("Unexpected availability check")
            override suspend fun classifyStoreNames(storeNames: List<String>) = error("Unexpected remote request")
            override suspend fun classifySingleStore(storeName: String) = error("Unexpected remote request")
            override suspend fun classifyIncomeSources(incomeDescriptions: Map<String, String>) = error("Unexpected remote request")
        }
        val service = CategoryClassifierServiceImpl(
            categories, remote, repository, income, StoreEmbeddingRepositoryImpl(database.storeEmbeddingDao(), embeddings),
            StoreNameGrouper(embeddings), CategoryReferenceProvider(mappings), rules
        )
        val realWriter = SmsIngestionWriter(repository, income, service, rules, classificationState, database)
        categories.saveMapping("테스트 상점", "구독", "gemini")
        categories.saveMapping("쿠팡", "온라인쇼핑", "user")
        val payment = parsedExpense(kbExpense(bank = false))
        service.initCategoryCache()
        realWriter.write(
            listOf(payment), emptyList(), requireNotNull(classificationState.captureRegistrationEpoch())
        )
        assertEquals("구독", database.expenseDao().getExpenseBySmsId(payment.input.id)?.category)
        assertEquals("배달", service.getCategory("쿠팡이츠"))
        service.clearCategoryCache()
        rules.upsert(StoreRuleEntity(keyword = "테스트상점", category = "교육/학습"))
        val pending = database.expenseDao().insert(expense("pending").copy(category = "미분류"))
        val learned = database.expenseDao().insert(expense("learned").copy(storeName = "쿠 팡", category = "미분류"))
        assertEquals(2, service.classifyUnclassifiedExpenses(maxStoreCount = 1))
        assertEquals("교육/학습", database.expenseDao().getExpenseById(pending)?.category)
        assertEquals("온라인쇼핑", database.expenseDao().getExpenseById(learned)?.category)
        val results = service.classifyStoreNamesInMemory(listOf("쿠팡", "테스트상점"), allowRemote = true)
        assertEquals(mapOf("쿠팡" to "온라인쇼핑", "테스트상점" to "교육/학습"), results)
        assertEquals("gemini", mappings.getCategoryByStoreName("테스트상점")?.source)
        assertEquals("구독", mappings.getCategoryByStoreName("테스트상점")?.category)
    }

    @Test
    fun lateBatchPreservesLearnedCategoriesAsWellAsReceipts() = runBlocking(Dispatchers.IO) {
        val dao = database.storeEmbeddingDao()
        val embeddings = StoreEmbeddingRepositoryImpl(dao, SmsEmbeddingService())
        embeddings.saveStoreEmbedding("테스트상점", "식비", "user", 1f)
        val prior = requireNotNull(dao.getByStoreName("테스트상점"))
        CategoryRepository(database.categoryMappingDao()).saveMapping("다른 가게", "교통", "user")
        embeddings.saveStoreEmbeddings(
            mapOf("테스트상점" to "구독", "다른가게" to "식비", "새 매장" to "의료/건강"),
            source = "gemini"
        )
        val learned = requireNotNull(dao.getByStoreName("테스트상점"))
        assertEquals("user", learned.source)
        assertEquals("식비", learned.category)
        assertEquals(prior, learned)
        assertEquals(null, dao.getByStoreName("다른가게"))
        assertEquals("의료/건강", dao.getByStoreName("새 매장")?.category)
    }

    @Test
    fun automaticCategoryResultsOnlyChangeUnsortedReceipts() = runBlocking(Dispatchers.IO) {
        val dao = database.expenseDao()
        val first = dao.insert(expense("fixed").copy(category = "미분류"))
        val open = dao.insert(expense("pending").copy(category = "미분류"))
        dao.updateCategoryById(first, "식비")
        assertEquals(1, repository.classifyUnclassifiedStore("테스트 상점", "구독"))
        assertEquals(0, repository.classifyUnclassifiedStore("테스트상점", "의료/건강"))
        assertEquals("식비", dao.getExpenseById(first)?.category)
        assertEquals("구독", dao.getExpenseById(open)?.category)
    }

    @Test
    fun localStoreRuleRunsBeforeSavingWithoutWaitingForRemoteClassification() = runBlocking(Dispatchers.IO) {
        classifier.localCategory = "미분류"
        val payment = parsedExpense(kbExpense(bank = false))
        classifier.classified = mapOf(payment.analysis.storeName to "구독")
        writer.write(
            listOf(payment.copy(analysis = payment.analysis.copy(category = "미분류"))),
            emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch())
        )
        assertEquals(false, classifier.remoteAllowed)
        assertEquals("구독", database.expenseDao().getExpenseBySmsId(payment.input.id)?.category)
    }

    @Test
    fun manualMonthlyImportCanStillClassifyBeforeSave() = runBlocking(Dispatchers.IO) {
        classifier.localCategory = "미분류"
        val payment = parsedExpense(kbExpense(bank = true))
        writer.write(
            listOf(payment.copy(analysis = payment.analysis.copy(category = "미분류"))),
            emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch()),
            allowRemoteCategory = true
        )
        assertEquals(true, classifier.remoteAllowed)
    }

    @Test
    fun kbAccountAndApprovalCountOnceAcrossWritersReviewAndRestart() = runBlocking(Dispatchers.IO) {
        val bank = kbExpense(bank = true)
        val card = kbExpense(bank = false)
        val preview = listOf(parsedExpense(bank), parsedExpense(card))
        assertEquals(1, KbCheckCardPayments.reviewCandidates(preview, emptyList()).size)
        assertEquals(0, KbCheckCardPayments.reviewCandidates(listOf(preview[1]), listOf(bank)).size)
        assertTrue(DeletedSmsTracker.linkedSources(bank.smsId).isEmpty())
        concurrently(
            { repository.insertIngested(card) },
            { repository.insertAllIngested(listOf(bank)) }
        )
        val saved = database.expenseDao().getAllExpensesOnce().single()
        val other = if (saved.smsId == bank.smsId) card else bank
        val edited = saved.copy(memo = "memo", storeName = "직접 수정")
        database.expenseDao().update(edited)
        DeletedSmsTracker.init(trackerContext)
        assertEquals(ExpenseIngestionResult.Skipped, repository.insertIngested(other))
        assertEquals(edited, database.expenseDao().getAllExpensesOnce().single())
        val alias = parsedExpense(other).input
        val snapshot = writer.buildExistingSmsSnapshot(listOf(alias), baseTime to baseTime)
        assertTrue(writer.readAndFilterSms(listOf(alias), emptyMap(), snapshot, preview = true).isEmpty())
        DeletedSmsTracker.markDeleted(saved.smsId)
        assertTrue(DeletedSmsTracker.isDeleted(other.smsId))
    }

    @Test
    fun repeatedSameMinuteCheckCardPurchasesPairOneToOneInEitherOrder() = runBlocking(Dispatchers.IO) {
        val first = kbExpense(bank = true)
        val next = kbExpense(bank = true, index = 1)
        val approval = kbExpense(bank = false)
        val again = kbExpense(bank = false, index = 1)
        val rows = listOf(first, approval, again, next)
        assertEquals(2, KbCheckCardPayments.reviewCandidates(rows.map { parsedExpense(it) }, emptyList()).size)
        repository.insertAllIngested(rows)
        assertEquals(setOf(first.smsId, again.smsId), database.expenseDao().getAllSmsIds().toSet())
        DeletedSmsTracker.init(trackerContext)
        rows.reversed().forEach { repository.insertIngested(it) }
        assertEquals(2, repository.getExpenseCount())
        assertTrue(repository.getDuplicateExpenses().isEmpty())
        assertEquals(0, repository.deleteDuplicates())
        DeletedSmsTracker.markDeleted(approval.smsId)
        assertTrue(DeletedSmsTracker.isDeleted(first.smsId))
        assertFalse(DeletedSmsTracker.isDeleted(again.smsId))
        assertFalse(DeletedSmsTracker.isDeleted(next.smsId))
    }

    @Test
    fun kbSameAmountAloneDoesNotMergeDifferentStoresTimesOrCreditCards() = runBlocking(Dispatchers.IO) {
        val bank = kbExpense(bank = true)
        val card = kbExpense(bank = false)
        val distinct = listOf(
            bank,
            card.copy(smsId = "other-store", storeName = "다른상점", originalSms = card.originalSms.replace("테스트상점", "다른상점")),
            card.copy(smsId = "other-date", dateTime = baseTime + 60_000L),
            card.copy(smsId = "credit", originalSms = card.originalSms.replace("국민체크", "국민카드")),
            card.copy(smsId = "other-bank", senderAddress = "15447200"),
            card.copy(smsId = "other-amount", amount = 7_000),
            card.copy(smsId = "no-clock", originalSms = card.originalSms.substringBefore("승인시각"))
        )
        repository.insertAllIngested(distinct)
        assertEquals(distinct.size, repository.getExpenseCount())
    }

    @Test
    fun cleanupRetainsRealRepeatsAndLinkedPurchasesWhileRemovingRedelivery() = runBlocking(Dispatchers.IO) {
        val card = kbExpense(bank = false)
        val repeat = kbExpense(bank = false, index = 1)
        val bank = kbExpense(bank = true).copy(dateTime = baseTime + 120_000L)
        val redelivery = bank.copy(smsId = SmsInput.key(bank.senderAddress, bank.originalSms, baseTime + 22_000L))
        val linked = expense("app:linked", app = true, time = baseTime + 240_000L)
        val sms = expense("sms:linked", time = linked.dateTime + 1_000L)
        val dao = database.expenseDao()
        listOf(card, repeat, bank, redelivery, linked, sms).forEach { dao.insert(it) }
        database.incomeDao().insert(refundNotice().copy(
            dateTime = linked.dateTime + 60_000L, refundExpenseSmsId = linked.smsId
        ))
        assertEquals(1, repository.getDuplicateExpenses().size)
        assertEquals(1, repository.deleteDuplicates())
        val keys = dao.getAllSmsIds().toSet()
        assertTrue(keys.containsAll(listOf(card.smsId, repeat.smsId, linked.smsId, sms.smsId)))
        assertEquals(1, listOf(bank.smsId, redelivery.smsId).count { it in keys })
        assertTrue(dao.hasLinkedRefund(linked.smsId))
        assertEquals(0, repository.deleteDuplicates())
    }

    private fun kbExpense(bank: Boolean, index: Int = 0): ExpenseEntity {
        val number = if (bank) "16449999" else "15881688"
        val body = if (bank) {
            "[KB]12/14 18:42\n123456**789\n테스트상점\n체크카드출금\n12,000\n잔액${40000 - index * 12000}"
        } else {
            "KB국민체크1234\n승인\n12,000원\n테스트상점\n고객명\n홍*동님\n승인시각\n12/14 18:42"
        }
        val id = SmsInput.key(number, body, baseTime + index * 22_000L)
        return expense(id).copy(cardName = "KB국민", senderAddress = number, originalSms = body)
    }

    @Test
    fun concurrentSmsAndAppNotificationKeepOneSmsRecord() = runBlocking(Dispatchers.IO) {
        repeat(30) { index ->
            val sms = expense("sms-$index", time = baseTime + index * 180_000L)
            val app = expense("app-$index", app = true, time = sms.dateTime + 20_000L)
            val results = concurrently(
                { repository.insertIngested(sms) },
                { repository.insertIngested(app) }
            )

            assertEquals(1, results.count { it is ExpenseIngestionResult.Inserted })
            val stored = repository.getExpensesByDateRangeOnce(sms.dateTime, app.dateTime)
            assertEquals(1, stored.size)
            assertEquals(sms.smsId, stored.single().smsId)
            assertEquals(stored.single().id, results.filterIsInstance<ExpenseIngestionResult.Inserted>().single().expenseId)
        }
        assertEquals(30, repository.getExpenseCount())
    }

    @Test
    fun concurrentBatchAndInstantNotificationUseSameDeduplicationBoundary() =
        runBlocking(Dispatchers.IO) {
            val sms = expense("batch-sms")
            val app = expense("instant-app", app = true, time = baseTime + 20_000L)
            concurrently(
                { repository.insertAllIngested(listOf(sms)) },
                { repository.insertIngested(app) }
            )

            assertEquals(1, repository.getExpenseCount())
            assertEquals(sms.smsId, repository.getAllExpensesOnce().single().smsId)
        }

    @Test
    fun smsReplacesAppNotificationWithoutChangingRowIdOrUserMetadata() =
        runBlocking(Dispatchers.IO) {
            val app = expense("app", app = true).copy(
                memo = "분할 정산",
                isFixed = true,
                isExcludedFromStats = true,
                createdAt = baseTime - 10_000L
            )
            repository.insertIngested(app)
            val existing = repository.getAllExpensesOnce().single()

            val result = repository.insertIngested(expense("sms"))

            val stored = repository.getAllExpensesOnce().single()
            assertEquals(existing.id, (result as ExpenseIngestionResult.Updated).expense.id)
            assertEquals(existing.id, stored.id)
            assertEquals("sms", stored.smsId)
            assertEquals(existing.memo, stored.memo)
            assertEquals(existing.createdAt, stored.createdAt)
            assertTrue(stored.isFixed)
            assertTrue(stored.isExcludedFromStats)
        }

    @Test
    fun repeatedDeliveryOfSameSmsDoesNotOverwriteEditedRecord() = runBlocking(Dispatchers.IO) {
        val sms = expense("sms")
        repository.insertIngested(sms)
        val edited = repository.getAllExpensesOnce().single().copy(memo = "사용자 메모")
        repository.update(edited)

        val result = repository.insertIngested(sms)

        assertEquals(ExpenseIngestionResult.Skipped, result)
        assertEquals(edited, repository.getAllExpensesOnce().single())
    }

    @Test
    fun concurrentSmsRedeliveryWithDriftedReceiveTimesKeepsOneRecord() = runBlocking(Dispatchers.IO) {
        repeat(30) { index ->
            val transactionAt = baseTime + index * 180_000L
            val first = smsExpense(receivedAt = transactionAt + 7_200_000L, transactionAt = transactionAt)
            val second = smsExpense(receivedAt = transactionAt + 7_202_000L, transactionAt = transactionAt)

            val results = concurrently(
                { repository.insertIngested(first) },
                { repository.insertIngested(second) }
            )

            assertEquals(1, results.count { it is ExpenseIngestionResult.Inserted })
            assertEquals(1, results.count { it == ExpenseIngestionResult.Skipped })
            assertEquals(1, repository.getExpensesByDateRangeOnce(transactionAt, transactionAt).size)
        }
        assertEquals(30, repository.getExpenseCount())
    }

    @Test
    fun concurrentBatchAndInstantSmsRedeliveryKeepOneRecord() = runBlocking(Dispatchers.IO) {
        val first = smsExpense(receivedAt = baseTime)
        val second = smsExpense(receivedAt = baseTime + 2_000L)

        val results = concurrently(
            { repository.insertAllIngested(listOf(first)).single() },
            { repository.insertIngested(second) }
        )

        assertEquals(1, results.count { it is ExpenseIngestionResult.Inserted })
        assertEquals(1, results.count { it == ExpenseIngestionResult.Skipped })
        assertEquals(1, repository.getExpenseCount())
    }

    @Test
    fun concurrentSameMinutePaymentsWithDifferentBalancesRemainSeparate() = runBlocking(Dispatchers.IO) {
        val first = smsExpense(receivedAt = baseTime + 10_000L)
        val second = smsExpense(
            receivedAt = baseTime + 50_000L,
            body = first.originalSms.replace("잔액100,000원", "잔액88,000원")
        )

        val results = concurrently(
            { repository.insertIngested(first) },
            { repository.insertIngested(second) }
        )

        assertEquals(2, results.count { it is ExpenseIngestionResult.Inserted })
        assertEquals(
            setOf(first.smsId, second.smsId),
            repository.getAllExpensesOnce().map { it.smsId }.toSet()
        )
    }

    @Test
    fun concurrentIdenticalMinutePaymentsWithoutBalanceRemainSeparate() = runBlocking(Dispatchers.IO) {
        val first = sameMinutePaymentWithoutBalance(baseTime)
        val second = sameMinutePaymentWithoutBalance(baseTime + 39_000L)
        assertEquals(first.dateTime, second.dateTime)
        assertEquals(first.originalSms, second.originalSms)

        val results = concurrently(
            { repository.insertIngested(first) },
            { repository.insertIngested(second) }
        )

        assertEquals(2, results.count { it is ExpenseIngestionResult.Inserted })
        assertEquals(2, repository.getExpenseCount())
    }

    @Test
    fun writerKeepsIdenticalMinutePaymentsWithoutBalanceInOneBatch() = runBlocking(Dispatchers.IO) {
        val first = sameMinutePaymentWithoutBalance(baseTime)
        val second = sameMinutePaymentWithoutBalance(baseTime + 20_000L)
        val parsed = listOf(parsedExpense(first, baseTime), parsedExpense(second, baseTime + 20_000L))
        val inputs = parsed.map { it.input }
        val snapshot = writer.buildExistingSmsSnapshot(inputs, baseTime to baseTime + 60_000L)

        assertEquals(inputs, writer.readAndFilterSms(inputs, emptyMap(), snapshot))
        val result = writer.write(parsed, emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        assertEquals(2, result.expenses.newCount)
        assertEquals(2, repository.getExpenseCount())
    }

    @Test
    fun writerKeepsRepeatedPaymentAndDoesNotCompleteAnotherPendingSms() = runBlocking(Dispatchers.IO) {
        val first = sameMinutePaymentWithoutBalance(baseTime)
        val second = sameMinutePaymentWithoutBalance(baseTime + 39_000L)
        repository.insertIngested(first)
        val firstInput = parsedExpense(first, baseTime).input
        val secondParsed = parsedExpense(second, baseTime + 39_000L)
        val snapshot = writer.buildExistingSmsSnapshot(
            listOf(secondParsed.input), baseTime to baseTime + 60_000L
        )
        val pending = writer.buildSmsIdCandidateIndex(setOf(first.smsId), snapshot)

        assertEquals(listOf(secondParsed.input), writer.readAndFilterSms(
            listOf(secondParsed.input), pending, snapshot
        ))
        assertTrue(writer.findMatchingSmsIds(secondParsed.input, pending).isEmpty())
        assertEquals(setOf(first.smsId), writer.findMatchingSmsIds(firstInput, pending))
        val result = writer.write(listOf(secondParsed), emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        assertEquals(1, result.expenses.newCount)
        assertEquals(2, repository.getExpenseCount())
    }

    @Test
    fun smsRedeliveryWindowUsesReceivedTimeInsteadOfTransactionMinute() = runBlocking(Dispatchers.IO) {
        repository.insertIngested(smsExpense(receivedAt = baseTime))

        val withinWindow = repository.insertIngested(smsExpense(receivedAt = baseTime + 60_000L))
        val outsideWindow = repository.insertIngested(smsExpense(receivedAt = baseTime + 60_001L))

        assertEquals(ExpenseIngestionResult.Skipped, withinWindow)
        assertTrue(outsideWindow is ExpenseIngestionResult.Inserted)
        assertEquals(2, repository.getExpenseCount())
    }

    @Test
    fun driftedSmsRedeliveryDoesNotOverwriteUserMetadata() = runBlocking(Dispatchers.IO) {
        repository.insertIngested(smsExpense(receivedAt = baseTime))
        val edited = repository.getAllExpensesOnce().single().copy(
            memo = "사용자 메모",
            category = "쇼핑",
            isFixed = true,
            isExcludedFromStats = true
        )
        repository.update(edited)

        val result = repository.insertIngested(smsExpense(receivedAt = baseTime + 2_000L))

        assertEquals(ExpenseIngestionResult.Skipped, result)
        assertEquals(edited, repository.getAllExpensesOnce().single())
    }

    @Test
    fun sameChannelRepeatedPaymentsWithSameAmountAndBodyRemainSeparate() =
        runBlocking(Dispatchers.IO) {
            repository.insertIngested(smsExpense(receivedAt = baseTime))
            repository.insertIngested(smsExpense(
                receivedAt = baseTime + 20_000L,
                transactionAt = baseTime + 20_000L
            ))
            repository.insertIngested(expense("app-1", app = true, time = baseTime + 180_000L))
            repository.insertIngested(expense("app-2", app = true, time = baseTime + 200_000L))

            assertEquals(4, repository.getExpenseCount())
        }

    @Test
    fun differentCardsAndDistinctTransactionsOutsideWindowRemainSeparate() =
        runBlocking(Dispatchers.IO) {
            repository.insertIngested(expense("sms"))
            repository.insertIngested(expense("other-card", app = true).copy(
                originalSms = "우리카드 5678 승인\n테스트상점\n12,000원"
            ))
            repository.insertIngested(expense("later-app", app = true, time = baseTime + 60_001L))

            assertEquals(3, repository.getExpenseCount())
        }

    @Test
    fun batchReconciliationUpdatesParsingAndKeepsLatestUserMetadata() =
        runBlocking(Dispatchers.IO) {
            val sms = expense("sms")
            repository.insertIngested(sms)
            val stored = repository.getAllExpensesOnce().single()
            repository.update(stored.copy(memo = "사용자 메모", isExcludedFromStats = true))

            repository.insertAllIngested(listOf(sms.copy(category = "식비")))

            val reconciled = repository.getAllExpensesOnce().single()
            assertEquals(stored.id, reconciled.id)
            assertEquals("식비", reconciled.category)
            assertEquals("사용자 메모", reconciled.memo)
            assertTrue(reconciled.isExcludedFromStats)
            assertFalse(reconciled.senderAddress.startsWith("app:"))
        }

    @Test
    fun writerReconcilesTimestampDriftWithoutLosingMemo() = runBlocking(Dispatchers.IO) {
        val sms = expense("unused").copy(originalSms = "우리카드 1234 승인\n테스트상점\n12,000원\n잔액100,000")
        val firstId = "${sms.senderAddress}_${baseTime}_${sms.originalSms.hashCode()}"
        repository.insertIngested(sms.copy(smsId = firstId, memo = "보존할 메모"))
        val existing = repository.getAllExpensesOnce().single()
        val providerId = "${sms.senderAddress}_${baseTime + 20_000L}_${sms.originalSms.hashCode()}"
        val parsed = parsedExpense(sms.copy(smsId = providerId), baseTime + 20_000L)
        val snapshot = writer.buildExistingSmsSnapshot(listOf(parsed.input), baseTime to baseTime + 60_000L)
        val pending = writer.buildSmsIdCandidateIndex(setOf(firstId), snapshot)

        assertEquals(setOf(firstId), writer.findMatchingSmsIds(parsed.input, pending))
        assertEquals(listOf(parsed.input), writer.readAndFilterSms(listOf(parsed.input), pending, snapshot))

        writer.write(
            expenses = listOf(parsed),
            incomes = emptyList(),
            registrationEpoch = requireNotNull(classificationState.captureRegistrationEpoch())
        )

        val reconciled = repository.getAllExpensesOnce().single()
        assertEquals(existing.id, reconciled.id)
        assertEquals(providerId, reconciled.smsId)
        assertEquals(existing.memo, reconciled.memo)
    }

    @Test
    fun filteredTimestampDriftStaysDeletedAfterTrackerReload() = runBlocking(Dispatchers.IO) {
        val original = smsExpense(baseTime)
        val provider = smsExpense(baseTime + 20_000L)
        val id = repository.insert(original)
        val input = parsedExpense(provider, baseTime + 20_000L).input
        val snapshot = writer.buildExistingSmsSnapshot(listOf(input), baseTime to baseTime + 60_000L)

        // Process restart loses pending reconciliation; the provider alias is filtered before the DAO.
        assertTrue(writer.readAndFilterSms(listOf(input), emptyMap(), snapshot).isEmpty())
        deleteTransaction(TransactionTarget.Expense(id))
        DeletedSmsTracker.init(trackerContext)

        val emptySnapshot = writer.buildExistingSmsSnapshot(listOf(input), baseTime to baseTime + 60_000L)
        assertTrue(writer.readAndFilterSms(listOf(input), emptyMap(), emptySnapshot).isEmpty())
        assertEquals(ExpenseIngestionResult.Skipped, repository.insertIngested(provider))
        assertTrue(DeletedSmsTracker.isDeleted(original.smsId))
        assertEquals(0, repository.getExpenseCount())
    }

    @Test
    fun currentBatchTimestampDriftStaysDeletedAfterTrackerReload() = runBlocking(Dispatchers.IO) {
        val original = smsExpense(baseTime)
        val provider = smsExpense(baseTime + 20_000L)
        val inputs = listOf(parsedExpense(original).input, parsedExpense(provider, baseTime + 20_000L).input)
        val filtered = writer.readAndFilterSms(inputs, emptyMap(), SmsIngestionWriter.ExistingSmsSnapshot())
        assertEquals(listOf(inputs.first()), filtered)
        writer.write(listOf(parsedExpense(original)), emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch()))
        deleteTransaction(TransactionTarget.Expense(repository.getAllExpensesOnce().single().id))
        DeletedSmsTracker.init(trackerContext)

        assertEquals(ExpenseIngestionResult.Skipped, repository.insertIngested(provider))
        assertEquals(0, repository.getExpenseCount())
    }

    @Test
    fun reconciledExpenseTimestampDriftStaysDeletedFromBothSources() = runBlocking(Dispatchers.IO) {
        val original = smsExpense(baseTime)
        val provider = smsExpense(baseTime + 20_000L)
        val id = repository.insert(original)
        writer.write(listOf(parsedExpense(provider, baseTime + 20_000L)), emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch()))
        assertEquals(provider.smsId, repository.getAllExpensesOnce().single().smsId)
        assertEquals(id, repository.getAllExpensesOnce().single().id)
        deleteTransaction(TransactionTarget.Expense(id))
        DeletedSmsTracker.init(trackerContext)

        assertEquals(ExpenseIngestionResult.Skipped, repository.insertIngested(original))
        assertEquals(ExpenseIngestionResult.Skipped, repository.insertIngested(provider))
        assertEquals(0, repository.getExpenseCount())
    }

    @Test
    fun reconciledIncomeTimestampDriftStaysDeletedFromBothSources() = runBlocking(Dispatchers.IO) {
        val body = "[Web발신]\n[우리은행]\n입금 12,000원\n테스트회사 → 입출금통장(1234)\n잔액 50,000원"
        val original = SmsInput("15889955_${baseTime}_${body.hashCode()}", body, "15889955", baseTime)
        val provider = original.copy(id = "15889955_${baseTime + 20_000L}_${body.hashCode()}", date = baseTime + 20_000L)
        val epoch = requireNotNull(classificationState.captureRegistrationEpoch())
        writer.write(emptyList(), listOf(original), epoch)
        val id = database.incomeDao().getAllIncomesOnce().single().id
        writer.write(emptyList(), listOf(provider), epoch)
        assertEquals(provider.id, database.incomeDao().getAllIncomesOnce().single().smsId)
        assertEquals(id, database.incomeDao().getAllIncomesOnce().single().id)
        deleteTransaction(TransactionTarget.Income(id))
        DeletedSmsTracker.init(trackerContext)

        writer.write(emptyList(), listOf(original, provider), epoch)
        assertTrue(DeletedSmsTracker.isDeleted(original.id))
        assertTrue(DeletedSmsTracker.isDeleted(provider.id))
        assertEquals(0, database.incomeDao().getIncomeCount())
    }

    @Test
    fun twoSameMinuteRefundsPairOneToOneDuringBatchAndReload() = runBlocking(Dispatchers.IO) {
        val first = kbRefund(bank = true)
        val second = kbRefund(bank = true, index = 1)
        val card = kbRefund(bank = false)
        val again = kbRefund(bank = false, index = 1)
        val rows = listOf(first, card, again, second)
        val result = writer.write(emptyList(), rows, requireNotNull(classificationState.captureRegistrationEpoch()))
        assertEquals(2, result.incomes.newCount)
        assertEquals(2, result.incomes.newRefundCount)
        val saved = database.incomeDao().getAllIncomesOnce()
        assertEquals(setOf(card.id, again.id), saved.map { it.smsId }.toSet())
        assertEquals(24_000, saved.sumOf { it.amount })
        DeletedSmsTracker.init(trackerContext)
        val snapshot = writer.buildExistingSmsSnapshot(rows, baseTime to baseTime + 60_000L)
        assertTrue(writer.readAndFilterSms(rows.reversed(), emptyMap(), snapshot, preview = true).isEmpty())
        assertEquals(0, IncomeRepository(database.incomeDao()).deleteDuplicates())
        DeletedSmsTracker.markDeleted(card.id)
        assertTrue(DeletedSmsTracker.isDeleted(first.id))
        assertFalse(DeletedSmsTracker.isDeleted(again.id))
        assertFalse(DeletedSmsTracker.isDeleted(second.id))
    }

    @Test
    fun twoSameMinuteRefundsSurviveInstantDeliveryOfBothBankMessagesFirst() = runBlocking(Dispatchers.IO) {
        val processor = instantProcessor()
        val rows = listOf(kbRefund(true), kbRefund(true, 1), kbRefund(false), kbRefund(false, 1))
        for (input in rows + rows.reversed()) {
            processor.processAndSave(input.address, input.body, input.date, showUserNotification = false)
        }
        val saved = database.incomeDao().getAllIncomesOnce()
        assertEquals(rows.takeLast(2).map { it.id }.toSet(), saved.map { it.smsId }.toSet())
        assertEquals(24_000, saved.sumOf { it.amount })
        assertTrue(saved.all { it.type == "환불" && it.source == "테스트상점" })
    }

    private fun kbRefund(bank: Boolean, index: Int = 0): SmsInput {
        val number = if (bank) "16449999" else "15881688"
        val body = if (bank) {
            "[KB]07/06 18:42\n123456**789\n출금취소\n12,000\n잔액${40000 + index * 12000}"
        } else {
            "KB국민체크1234\n승인취소\n12,000원\n테스트상점\n고객명\n홍*동님\n승인시각\n07/06 18:42"
        }
        val time = baseTime + index * 22_000L
        return SmsInput(SmsInput.key(number, body, time), body, number, time)
    }

    @Test
    fun writerKeepsPaymentAndItsCancellationInSeparateTables() = runBlocking(Dispatchers.IO) {
        val payment = expense("payment")
        val cancellation = SmsInput(
            id = "cancel",
            body = "12,000원 결제 취소 우리카드 | 테스트상점(일시불)",
            address = "15889955",
            date = baseTime + 120_000L
        )

        writer.write(
            listOf(parsedExpense(payment)),
            listOf(cancellation),
            requireNotNull(classificationState.captureRegistrationEpoch())
        )

        assertEquals(1, repository.getExpenseCount())
        val income = database.incomeDao().getAllIncomesOnce().single()
        assertEquals("cancel", income.smsId)
        assertEquals(12_000, income.amount)
        assertEquals("환불", income.type)
    }

    @Test
    fun writerRejectsRequestCreatedBeforeDataDeletion() = runBlocking(Dispatchers.IO) {
        val previousEpoch = requireNotNull(classificationState.captureRegistrationEpoch())
        classificationState.withRegistrationsPaused { }
        var cancelled = false
        try {
            writer.write(listOf(parsedExpense(expense("old-job"))), emptyList(), previousEpoch)
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(0, repository.getExpenseCount())
        assertEquals(0, database.incomeDao().getIncomeCount())
    }

    @Test
    fun writerReportsSmsReplacingAppAsReconciliation() = runBlocking(Dispatchers.IO) {
        repository.insertIngested(expense("app", app = true))

        val result = writer.write(
            listOf(parsedExpense(expense("sms"))), emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch())
        )

        assertEquals(0, result.expenses.newCount)
        assertEquals(1, result.expenses.reconciledCount)
        assertEquals(1, repository.getExpenseCount())
    }

    @Test
    fun writerReportsSkippedDuplicateAsHandled() = runBlocking(Dispatchers.IO) {
        repository.insertIngested(expense("sms"))

        val result = writer.write(
            listOf(parsedExpense(expense("app", app = true))), emptyList(),
            requireNotNull(classificationState.captureRegistrationEpoch())
        )

        assertEquals(0, result.expenses.newCount)
        assertEquals(0, result.expenses.reconciledCount)
        assertEquals(setOf("app"), result.handledSmsIds)
        assertEquals(1, repository.getExpenseCount())
    }

    @Test
    fun writerLeavesUnparsedIncomeUnhandled() = runBlocking(Dispatchers.IO) {
        val input = SmsInput("unparsed", "입금 알림", "15889955", baseTime)

        val result = writer.write(emptyList(), listOf(input),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        assertTrue(result.handledSmsIds.isEmpty())
        assertEquals(0, database.incomeDao().getIncomeCount())
    }

    @Test
    fun syncSummaryCountsOnlyNewRefundsAndDepositsAfterDeduplication() = runBlocking(Dispatchers.IO) {
        val epoch = requireNotNull(classificationState.captureRegistrationEpoch())
        val deposit = SmsInput(
            "ordinary", "[KB]07/06 18:50\n123456**789\n책 판매\n입금\n34,000\n잔액1,184,080",
            "16449999", baseTime + 480_000L
        )
        val removed = deposit.copy(id = "removed", body = "입금 41,000원\n잔액 75,000원")
        DeletedSmsTracker.markDeleted(removed.id)
        val rows = listOf(kbRefund(bank = true), kbRefund(bank = false), deposit, removed)
        val saved = writer.write(emptyList(), rows, epoch).incomes
        assertEquals(1, saved.newRefundCount)
        assertEquals(1, saved.newCount - saved.newRefundCount)
        assertEquals(2, database.incomeDao().getAllIncomesOnce().size)

        val repeated = writer.write(emptyList(), rows, epoch).incomes
        assertEquals(0, repeated.newCount)
        assertEquals(0, repeated.newRefundCount)
    }

    @Test
    fun writerStoresOrdinaryDepositWithoutAnExpense() = runBlocking(Dispatchers.IO) {
        val input = SmsInput(
            "deposit", "입금 100,000원\n테스터 → 입출금통장(1234)\n잔액 250,000원",
            "15889955", baseTime
        )

        val result = writer.write(emptyList(), listOf(input),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(100_000, stored.amount)
        assertEquals("테스터", stored.source)
        assertEquals("입금", stored.type)
        assertEquals(1, result.incomes.newCount)
        assertEquals(0, result.incomes.newRefundCount)
        assertEquals(setOf("deposit"), result.handledSmsIds)
        assertEquals(0, repository.getExpenseCount())
    }

    @Test
    fun smsCanonicalPurchaseKeepsTheExistingRefundLinkAndUndo() = runBlocking(Dispatchers.IO) {
        val app = expense("app", app = true)
        repository.insertIngested(app)
        val dao = database.incomeDao()
        val id = dao.insert(refundNotice().copy(refundExpenseSmsId = app.smsId))
        repository.insertIngested(expense("sms"))
        assertEquals("sms", dao.getIncomeById(id)?.refundExpenseSmsId)
        val canonical = repository.getAllExpensesOnce().single()
        database.expenseDao().insertIngested(canonical.copy(smsId = "canonical"), reconcileExisting = true)
        assertEquals("canonical", dao.getIncomeById(id)?.refundExpenseSmsId)
        dao.setRefundLink(id, null)
        database.expenseDao().insertIngested(canonical.copy(smsId = "another"), reconcileExisting = true)
        assertEquals(null, dao.getIncomeById(id)?.refundExpenseSmsId)
    }

    @Test
    fun rescanCannotReclassifyEitherSideOfAConfirmedRefundOrUndoPurchaseEdits() = runBlocking(Dispatchers.IO) {
        val payment = expense("payment").copy(amount = 17_000, memo = "금액 확인", category = "식비")
        val paymentId = database.expenseDao().insert(payment)
        val refund = refundNotice().copy(refundExpenseSmsId = payment.smsId)
        val refundId = database.incomeDao().insert(refund)
        val epoch = requireNotNull(classificationState.captureRegistrationEpoch())
        val wrongType = parsedExpense(expense(requireNotNull(refund.smsId)).copy(originalSms = requireNotNull(refund.originalSms)))
        writer.write(listOf(wrongType), emptyList(), epoch)
        writer.write(emptyList(), listOf(refundDeposit().copy(id = payment.smsId)), epoch)
        writer.write(listOf(parsedExpense(expense(payment.smsId))), emptyList(), epoch)

        assertEquals(payment.copy(id = paymentId), repository.getAllExpensesOnce().single())
        assertEquals(refund.copy(id = refundId), database.incomeDao().getIncomeById(refundId))
        assertEquals(1, IncomeRepository(database.incomeDao()).getAllIncomesOnce().size)
    }

    @Test
    fun delayedInboxRetainsSentIdsAndRecognizesOlderReceivedIdsAndDeletes() = runBlocking(Dispatchers.IO) {
        val first = expense("old")
        val sender = first.senderAddress
        val body = first.originalSms
        val broadcast = SmsInput.fromInbox(sender, body, baseTime + 89_494, baseTime)
        val older = SmsInput.fromInbox(sender, body, baseTime + 190_000, baseTime + 120_000)
        database.expenseDao().insert(first.copy(smsId = broadcast.id))
        val legacy = requireNotNull(older.previousId)
        database.expenseDao().insert(first.copy(smsId = legacy))
        val inputs = listOf(broadcast, older)
        val range = baseTime to (baseTime + 200_000)
        val snapshot = writer.buildExistingSmsSnapshot(inputs, range)
        assertTrue(writer.readAndFilterSms(inputs, emptyMap(), snapshot, preview = true).isEmpty())
        val fresh = SmsInput.fromInbox(sender, body, baseTime + 179_700, baseTime + 58_000)
        assertEquals(listOf(fresh), writer.readAndFilterSms(inputs + fresh, emptyMap(), snapshot))
        val id = requireNotNull(database.expenseDao().getExpenseBySmsId(legacy)).id
        deleteTransaction(TransactionTarget.Expense(id))
        val next = writer.buildExistingSmsSnapshot(inputs, range)
        assertTrue(writer.readAndFilterSms(inputs, emptyMap(), next, preview = true).isEmpty())
    }

    @Test
    fun staleSyncCannotRestoreUnlinkedRefundOrOverwriteNewerEdits() = runBlocking(Dispatchers.IO) {
        val dao = database.incomeDao()
        val linked = refundNotice().copy(refundExpenseSmsId = "payment")
        val id = dao.insert(linked)
        val stale = linked.copy(id = id)
        val edited = stale.copy(
            memo = "직접 수정", category = "생활", amount = 1_280,
            isRecurring = false, dateTime = baseTime - 60_000, refundExpenseSmsId = null
        )
        dao.update(edited)
        assertEquals(id, dao.insertIngested(stale))
        assertEquals(edited, dao.getIncomeById(id))
        dao.setRefundLink(id, "new-key")
        dao.insertIngested(stale)
        assertEquals("new-key", dao.getIncomeById(id)?.refundExpenseSmsId)
        dao.deleteById(id)
        assertEquals(null, dao.insertIngested(stale))
        assertEquals(0, dao.getIncomeCount())
    }

    @Test
    fun replacingTwoRefundSourcesRetainsTheLinkAndDoesNotDoubleCount() = runBlocking(Dispatchers.IO) {
        val dao = database.incomeDao()
        dao.insert(refundNotice().copy(refundExpenseSmsId = "payment"))
        val restoredId = dao.insert(restoredRefundDeposit())
        writer.write(emptyList(), listOf(refundDeposit()), requireNotNull(classificationState.captureRegistrationEpoch()))
        val row = dao.getAllIncomesOnce().single()
        assertEquals(restoredId, row.id)
        assertEquals("payment", row.refundExpenseSmsId)
        assertEquals("환불", row.type)
        assertEquals(0, dao.getTotalIncomeByDateRange(0, Long.MAX_VALUE) ?: 0)
    }

    @Test
    fun writerRefundReplacementPreservesNotificationTargetAndMetadata() = runBlocking(Dispatchers.IO) {
        val original = refundNotice()
        val originalId = database.incomeDao().insert(original)

        val result = writer.write(emptyList(), listOf(refundDeposit()),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(originalId, stored.id)
        assertEquals(original.memo, stored.memo)
        assertEquals(original.createdAt, stored.createdAt)
        assertEquals(original.recurringDay, stored.recurringDay)
        assertEquals(refundDeposit().body, stored.originalSms)
        assertEquals("refund-deposit", stored.smsId)
        assertEquals(0, result.incomes.newCount)
        assertEquals(0, result.incomes.newRefundCount)
        assertEquals(1, result.incomes.reconciledCount)
    }

    @Test
    fun writerRetainsRestoredIdAndDeletesOnlyDistinctRefundNotice() = runBlocking(Dispatchers.IO) {
        val noticeId = database.incomeDao().insert(refundNotice())
        val restored = restoredRefundDeposit()
        val restoredId = database.incomeDao().insert(restored)

        writer.write(emptyList(), listOf(refundDeposit()),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(restoredId, stored.id)
        assertEquals(restored.memo, stored.memo)
        assertEquals(restored.createdAt, stored.createdAt)
        assertEquals(null, database.incomeDao().getIncomeById(noticeId))
    }

    @Test
    fun writerRefundReplacementWithinBatchStillCreatesOnlyOneIncome() = runBlocking(Dispatchers.IO) {
        val notice = refundNotice()
        val noticeInput = SmsInput("refund-notice", requireNotNull(notice.originalSms), notice.senderAddress, baseTime)

        val result = writer.write(emptyList(), listOf(noticeInput, refundDeposit()),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals("refund-deposit", stored.smsId)
        assertEquals(1, result.incomes.newCount)
        assertEquals(1, result.incomes.newRefundCount)
    }

    @Test
    fun writerLaterNoticeCannotOverwriteRefundDepositAtRetainedId() = runBlocking(Dispatchers.IO) {
        val notice = refundNotice()
        val originalId = database.incomeDao().insert(notice)
        val noticeInput = SmsInput("refund-notice", requireNotNull(notice.originalSms), notice.senderAddress, baseTime)

        writer.write(emptyList(), listOf(refundDeposit(), noticeInput),
            requireNotNull(classificationState.captureRegistrationEpoch()))

        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(originalId, stored.id)
        assertEquals("refund-deposit", stored.smsId)
        assertEquals(refundDeposit().body, stored.originalSms)
    }

    @Test
    fun instantRefundReplacementPreservesNotificationTargetAndMetadata() = runBlocking(Dispatchers.IO) {
        val original = refundNotice()
        val originalId = database.incomeDao().insert(original)
        val input = refundDeposit()

        val result = instantProcessor().processAndSave(input.address, input.body, input.date, showUserNotification = false)

        assertTrue(result is SmsInstantProcessor.Result.Income)
        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(originalId, stored.id)
        assertEquals(originalId, (result as SmsInstantProcessor.Result.Income).entity.id)
        assertEquals(original.memo, stored.memo)
        assertEquals(original.createdAt, stored.createdAt)
        assertEquals(original.recurringDay, stored.recurringDay)
        assertEquals(input.body, stored.originalSms)
        SmsInstantProcessor.clearPendingReconciliationIds(listOf(requireNotNull(stored.smsId)))
    }

    @Test
    fun writerRefundReplacementDeletionBlocksNoticeAndDepositAfterReload() = runBlocking(Dispatchers.IO) {
        val notice = refundNotice()
        database.incomeDao().insert(notice)
        val noticeInput = SmsInput(requireNotNull(notice.smsId), requireNotNull(notice.originalSms), notice.senderAddress, baseTime)
        writer.write(emptyList(), listOf(refundDeposit()), requireNotNull(classificationState.captureRegistrationEpoch()))
        val stored = database.incomeDao().getAllIncomesOnce().single()
        database.incomeDao().deleteById(stored.id)
        DeletedSmsTracker.markDeleted(requireNotNull(stored.smsId))
        DeletedSmsTracker.init(trackerContext)
        writer.write(emptyList(), listOf(noticeInput, refundDeposit()), requireNotNull(classificationState.captureRegistrationEpoch()))
        assertEquals(0, database.incomeDao().getIncomeCount())
        assertTrue(DeletedSmsTracker.isDeleted(requireNotNull(notice.smsId)))
    }

    @Test
    fun writerSkippedRefundNoticeIsAlsoBlockedAfterDepositDeletion() = runBlocking(Dispatchers.IO) {
        writer.write(emptyList(), listOf(refundDeposit()), requireNotNull(classificationState.captureRegistrationEpoch()))
        val notice = refundNotice()
        val noticeInput = SmsInput(requireNotNull(notice.smsId), requireNotNull(notice.originalSms), notice.senderAddress, baseTime)
        writer.write(emptyList(), listOf(noticeInput), requireNotNull(classificationState.captureRegistrationEpoch()))
        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(refundDeposit().id, stored.smsId)
        database.incomeDao().deleteById(stored.id)
        DeletedSmsTracker.markDeleted(requireNotNull(stored.smsId))
        writer.write(emptyList(), listOf(noticeInput), requireNotNull(classificationState.captureRegistrationEpoch()))
        assertEquals(0, database.incomeDao().getIncomeCount())
        assertTrue(DeletedSmsTracker.isDeleted(requireNotNull(notice.smsId)))
    }

    @Test
    fun reprocessingOneOfTwoExistingRefundsDoesNotLinkTheirDeletion() = runBlocking(Dispatchers.IO) {
        val first = refundNotice().copy(smsId = "first-refund")
        val second = refundNotice().copy(smsId = "second-refund", dateTime = baseTime + 1_000L)
        val firstId = database.incomeDao().insert(first)
        val secondId = database.incomeDao().insert(second)
        val input = SmsInput(requireNotNull(first.smsId), requireNotNull(first.originalSms), first.senderAddress, baseTime)
        writer.write(emptyList(), listOf(input), requireNotNull(classificationState.captureRegistrationEpoch()))
        assertEquals(2, database.incomeDao().getIncomeCount())
        database.incomeDao().deleteById(firstId)
        DeletedSmsTracker.markDeleted(requireNotNull(first.smsId))
        DeletedSmsTracker.init(trackerContext)
        assertFalse(DeletedSmsTracker.isDeleted(requireNotNull(second.smsId)))
        assertEquals(secondId, database.incomeDao().getAllIncomesOnce().single().id)
    }

    @Test
    fun instantRestoredRefundDoesNotLinkAnotherPreservedRefund() = runBlocking(Dispatchers.IO) {
        val restored = refundNotice().copy(smsId = null)
        val other = refundNotice().copy(smsId = "other-refund", dateTime = baseTime + 1_000L)
        val restoredId = database.incomeDao().insert(restored)
        val otherId = database.incomeDao().insert(other)
        val body = requireNotNull(restored.originalSms)
        val result = instantProcessor().processAndSave(restored.senderAddress, body, baseTime, showUserNotification = false)
        assertTrue(result is SmsInstantProcessor.Result.Income)
        assertEquals(2, database.incomeDao().getIncomeCount())
        val saved = requireNotNull(database.incomeDao().getIncomeById(restoredId))
        database.incomeDao().deleteById(restoredId)
        DeletedSmsTracker.markDeleted(requireNotNull(saved.smsId))
        assertFalse(DeletedSmsTracker.isDeleted(requireNotNull(other.smsId)))
        assertEquals(otherId, database.incomeDao().getAllIncomesOnce().single().id)
        SmsInstantProcessor.clearPendingReconciliationIds(listOf(requireNotNull(saved.smsId)))
    }

    @Test
    fun instantIncomePausedBeforeFinalWriteCannotRestoreDeletedRefund() = runBlocking(Dispatchers.IO) {
        val original = refundNotice()
        val originalId = database.incomeDao().insert(original)
        val atFinalWrite = CompletableDeferred<Unit>()
        val resumeWrite = CompletableDeferred<Unit>()
        val actualDao = database.incomeDao()
        val controlledDao = object : IncomeDao by actualDao {
            override suspend fun insertIngested(income: IncomeEntity): Long? {
                atFinalWrite.complete(Unit)
                resumeWrite.await()
                return actualDao.insertIngested(income)
            }
        }
        val processor = instantProcessor(controlledDao)
        val input = refundDeposit()
        val pending = async {
            processor.processAndSave(input.address, input.body, input.date, showUserNotification = false)
        }
        try {
            withTimeout(5_000) { atFinalWrite.await() }
            val categories = CustomCategoryRepository(database.customCategoryDao())
            val service = TransactionQuickActionService(database, repository, IncomeRepository(actualDao),
                CategoryProvider(categories), categories, DataRefreshEvent())
            assertTrue(service.delete(TransactionTarget.Income(originalId)))
            resumeWrite.complete(Unit)
            assertEquals(SmsInstantProcessor.Result.Skipped, withTimeout(5_000) { pending.await() })
            assertEquals(0, database.incomeDao().getIncomeCount())
        } finally {
            resumeWrite.complete(Unit)
            pending.cancel()
        }
    }

    @Test
    fun instantRefundDeletionBlocksBothProviderSources() = runBlocking(Dispatchers.IO) {
        val notice = refundNotice()
        val noticeBody = requireNotNull(notice.originalSms)
        val noticeId = "${notice.senderAddress}_${baseTime}_${noticeBody.hashCode()}"
        database.incomeDao().insert(notice.copy(smsId = noticeId))
        val processor = instantProcessor()
        val deposit = refundDeposit()
        processor.processAndSave(deposit.address, deposit.body, deposit.date, showUserNotification = false)
        val stored = database.incomeDao().getAllIncomesOnce().single()
        database.incomeDao().deleteById(stored.id)
        DeletedSmsTracker.markDeleted(requireNotNull(stored.smsId))
        DeletedSmsTracker.init(trackerContext)
        assertEquals(SmsInstantProcessor.Result.Skipped,
            processor.processAndSave(notice.senderAddress, noticeBody, baseTime, showUserNotification = false))
        assertEquals(SmsInstantProcessor.Result.Skipped,
            processor.processAndSave(deposit.address, deposit.body, deposit.date, showUserNotification = false))
        assertEquals(0, database.incomeDao().getIncomeCount())
        SmsInstantProcessor.clearPendingReconciliationIds(listOf(requireNotNull(stored.smsId)))
    }

    @Test
    fun instantRestoredRefundReplacementNeverDeletesRetainedRow() = runBlocking(Dispatchers.IO) {
        // 복원 행 자체가 semantic duplicate로도 선택되는 경우 기존 코드는 갱신 직후 같은 ID를 삭제했다.
        val restored = refundNotice().copy(smsId = null)
        val restoredId = database.incomeDao().insert(restored)
        val input = SmsInput("restored-notice", requireNotNull(restored.originalSms), restored.senderAddress, baseTime)

        val result = instantProcessor().processAndSave(input.address, input.body, input.date, showUserNotification = false)

        assertTrue(result is SmsInstantProcessor.Result.Income)
        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(restoredId, stored.id)
        assertEquals(restored.memo, stored.memo)
        assertEquals(restored.createdAt, stored.createdAt)
        SmsInstantProcessor.clearPendingReconciliationIds(listOf(requireNotNull(stored.smsId)))
    }

    @Test
    fun instantRestoredDepositWinsOverDistinctRefundNotice() = runBlocking(Dispatchers.IO) {
        val noticeId = database.incomeDao().insert(refundNotice())
        val restored = restoredRefundDeposit()
        val restoredId = database.incomeDao().insert(restored)
        val input = refundDeposit()

        val result = instantProcessor().processAndSave(input.address, input.body, input.date, showUserNotification = false)

        assertTrue(result is SmsInstantProcessor.Result.Income)
        val stored = database.incomeDao().getAllIncomesOnce().single()
        assertEquals(restoredId, stored.id)
        assertEquals(restored.memo, stored.memo)
        assertEquals(null, database.incomeDao().getIncomeById(noticeId))
        SmsInstantProcessor.clearPendingReconciliationIds(listOf(requireNotNull(stored.smsId)))
    }

    @Test
    fun failedExpenseReplacementRestoresOriginalIncome() = runBlocking(Dispatchers.IO) {
        val sms = expense("reclassified")
        val original = IncomeEntity(
            smsId = sms.smsId, amount = sms.amount, type = "입금",
            description = "파싱 보정 대상", isRecurring = false,
            dateTime = sms.dateTime, originalSms = sms.originalSms, memo = "보존 메모"
        )
        database.incomeDao().insert(original)
        val stored = database.incomeDao().getAllIncomesOnce().single()
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_expense BEFORE INSERT ON expenses " +
                "BEGIN SELECT RAISE(ABORT, 'test write failure'); END"
        )

        assertWriteFails {
            writer.write(listOf(parsedExpense(sms)), emptyList(),
                requireNotNull(classificationState.captureRegistrationEpoch()))
        }

        assertEquals(stored, database.incomeDao().getAllIncomesOnce().single())
        assertEquals(0, repository.getExpenseCount())
    }

    @Test
    fun failedIncomeReplacementRestoresOriginalExpense() = runBlocking(Dispatchers.IO) {
        val original = expense("reclassified").copy(memo = "보존 메모")
        repository.insertIngested(original)
        val stored = repository.getAllExpensesOnce().single()
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_income BEFORE INSERT ON incomes " +
                "BEGIN SELECT RAISE(ABORT, 'test write failure'); END"
        )
        val cancellation = SmsInput(
            original.smsId, "12,000원 결제 취소 우리카드 | 테스트상점(일시불)",
            original.senderAddress, baseTime
        )

        assertWriteFails {
            writer.write(emptyList(), listOf(cancellation),
                requireNotNull(classificationState.captureRegistrationEpoch()))
        }

        assertEquals(stored, repository.getAllExpensesOnce().single())
        assertEquals(0, database.incomeDao().getIncomeCount())
    }

    private suspend fun assertWriteFails(operation: suspend () -> Unit) {
        var failed = false
        try {
            operation()
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            failed = true
        }
        assertTrue("Expected injected SQLite write failure", failed)
    }

    private suspend fun deleteTransaction(target: TransactionTarget) {
        val categories = CustomCategoryRepository(database.customCategoryDao())
        val service = TransactionQuickActionService(database, repository, IncomeRepository(database.incomeDao()),
            CategoryProvider(categories), categories, DataRefreshEvent())
        assertTrue(service.delete(target))
    }

    private fun refundDeposit() = SmsInput(
        "refund-deposit",
        "[Web발신]\n[우리은행]\n입금 12,000원\n테스트상점 → 입출금통장(1234)\n잔액 50,000원",
        "15889955", baseTime
    )

    private fun refundNotice() = IncomeEntity(
        smsId = "refund-notice", amount = 12_000, type = "환불", source = "테스트상점",
        description = "테스트상점 환불", isRecurring = false, recurringDay = 15,
        dateTime = baseTime, originalSms = "우리카드 12,000원 결제 취소 테스트상점",
        senderAddress = "15889955", memo = "환불 확인 메모", createdAt = baseTime - 100_000
    )

    private fun restoredRefundDeposit() = refundNotice().copy(
        smsId = null, type = "입금", description = "테스트상점에서 입금",
        originalSms = refundDeposit().body, memo = "복원한 사용자 메모", createdAt = baseTime - 200_000
    )

    private fun instantProcessor(
        incomeDao: IncomeDao = database.incomeDao(),
        categoryScheduler: SmsFallbackScheduler? = null
    ): SmsInstantProcessor {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = SettingsDataStore(context)
        val matcher = SmsRegexRuleMatcher(
            SmsRegexRuleRepository(database.smsRegexRuleDao()), database.smsPatternDao(),
            SmsTemplateEngine(SmsEmbeddingService()),
            SmsRuleCounters(null),
            SmsChannelProbeCollector(database.smsChannelProbeLogDao())
        )
        return SmsInstantProcessor(
            SmsPreFilter(), SmsIncomeFilter(), matcher, repository,
            IncomeRepository(incomeDao), StoreRuleRepository(database.storeRuleDao()),
            CategoryRepository(database.categoryMappingDao()),
            SmsExclusionRepository(database.smsExclusionKeywordDao()), OwnedCardRepository(database.ownedCardDao()),
            SmsNotificationManager(context), settings, dagger.Lazy { error("Unexpected live alert") },
            SmsBlockedSenderRepository(database.smsBlockedSenderDao()), categoryScheduler
        )
    }

    private suspend fun <T> concurrently(first: suspend () -> T, second: suspend () -> T): List<T> =
        coroutineScope {
            val start = CompletableDeferred<Unit>()
            val jobs = listOf(first, second).map { operation ->
                async(Dispatchers.IO) {
                    start.await()
                    operation()
                }
            }
            start.complete(Unit)
            jobs.awaitAll()
        }

    private fun smsExpense(
        receivedAt: Long,
        transactionAt: Long = baseTime,
        body: String = "우리카드 1234 승인\n테스트상점\n12,000원\n잔액100,000원"
    ): ExpenseEntity {
        val sms = expense("unused", time = transactionAt).copy(originalSms = body)
        return sms.copy(smsId = "${sms.senderAddress}_${receivedAt}_${body.hashCode()}")
    }

    private fun sameMinutePaymentWithoutBalance(receivedAt: Long): ExpenseEntity {
        val body = "우리카드 1234 승인\n테스트상점\n12,000원\n${DateUtils.formatDateTime(baseTime).substring(5)}"
        val transactionAt = DateUtils.parseDateTime(
            SmsTransactionDateResolver.extractDateTime(body, receivedAt)
        )
        return smsExpense(receivedAt, transactionAt, body)
    }

    private fun expense(
        smsId: String,
        app: Boolean = false,
        time: Long = baseTime
    ): ExpenseEntity = ExpenseEntity(
        amount = 12_000,
        storeName = "테스트상점",
        category = "기타",
        // SmsInstantProcessor가 DB에 저장하는 정규화된 카드사명과 동일하게 구성한다.
        cardName = "우리",
        dateTime = time,
        originalSms = "우리카드 1234 승인\n테스트상점\n12,000원",
        smsId = smsId,
        senderAddress = if (app) "app:com.wooricard.smartapp" else "15889955"
    )

    private fun parsedExpense(expense: ExpenseEntity, receivedAt: Long = expense.dateTime) =
        SmsParseResult(
            input = SmsInput(expense.smsId, expense.originalSms, expense.senderAddress, receivedAt),
            analysis = SmsAnalysisResult(
                expense.amount,
                expense.storeName,
                "식비",
                DateUtils.formatDateTime(expense.dateTime),
                expense.cardName
            ),
            tier = 2,
            confidence = 1f
        )

    private class LocalCategoryClassifier : CategoryClassifierService {
        override suspend fun initCategoryCache() = Unit
        override fun clearCategoryCache() = Unit
        override suspend fun flushPendingMappings() = Unit
        var localCategory = "식비"
        var availabilityChecks = 0
        var remoteAllowed: Boolean? = null
        var classified = emptyMap<String, String>()
        override suspend fun getCategory(storeName: String, originalSms: String, parsedCategory: String?) =
            parsedCategory?.takeUnless { it.isBlank() || it == "미분류" || it == "기타" } ?: localCategory
        override suspend fun classifyStoreNamesInMemory(
            storeNames: List<String>,
            allowRemote: Boolean,
            onStepProgress: (suspend (String, Int, Int) -> Unit)?
        ): Map<String, String> {
            remoteAllowed = allowRemote
            return classified.filterKeys { it in storeNames }
        }
        override suspend fun classifyUnclassifiedExpenses(
            onStepProgress: (suspend (String, Int, Int) -> Unit)?, maxStoreCount: Int?
        ) = 0
        override suspend fun updateExpenseCategory(expenseId: Long, storeName: String, newCategory: String) = Unit
        override suspend fun updateCategoryForAllSameStore(storeName: String, newCategory: String) = Unit
        override suspend fun hasGeminiApiKey() = false
        override suspend fun canAttemptGeminiClassification(): Boolean {
            availabilityChecks++
            return false
        }
        override suspend fun reclassifyLowConfidenceItems(confidenceThreshold: Float) = 0
        override suspend fun getUnclassifiedCount() = 0
        override suspend fun getVectorCacheCount() = 0
        override suspend fun classifyUnclassifiedIncomes(onStepProgress: (suspend (String, Int, Int) -> Unit)?) = 0
        override suspend fun getUnclassifiedIncomeCount() = 0
        override suspend fun classifyAllUntilComplete(
            onProgress: suspend (Int, Int, Int) -> Unit,
            onStepProgress: (suspend (String, Int, Int) -> Unit)?,
            maxRounds: Int
        ) = 0
    }
}
