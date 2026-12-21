package com.sanha.moneytalk.feature.home.data

import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

class StoreVectorCacheInstrumentedTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(base.noBackupFilesDir, "merchant-test-${UUID.randomUUID()}").apply {
        check(mkdirs())
    }
    private val context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir(): File = directory
    }
    private val file = File(directory, "merchant-vectors.db")
    private val cache = StoreVectorCache(context)

    @After
    fun close() {
        if (file.exists()) SQLiteDatabase.deleteDatabase(file)
        directory.delete()
    }

    private fun vector(index: Int = 0) = FloatArray(768).apply { this[index] = 1f }

    @Test
    fun deduplicatesAndPersistsOnlyDigestsAndVersionedBinaryVectors() = runBlocking(Dispatchers.IO) {
        val name = "테스트상점"
        val names = listOf(name, "", name)
        val result = cache.resolve(names) { batch ->
            assertEquals(listOf(name), batch)
            listOf(vector(7))
        }
        result.getValue(name)[7] = 0f
        val reopened = StoreVectorCache(context)
        val cached = reopened.resolve(names) { throw AssertionError("unexpected fetch") }
        assertArrayEquals(vector(7), cached.getValue(name), 0f)
        assertEquals(listOf("신규"), reopened.missing(names + listOf("신규", "신규")))
        assertEquals(1, reopened.count())
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.rawQuery("SELECT * FROM vectors", null).use { row ->
                assertEquals(listOf("digest", "contract", "vector"), row.columnNames.toList())
                assertTrue(row.moveToFirst())
                val hash = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
                assertEquals(Base64.encodeToString(hash, Base64.NO_WRAP), row.getString(0))
                assertEquals("text-embedding-3-large/768/merchant-v1", row.getString(1))
                assertEquals(768 * 4, row.getBlob(2).size)
            }
        }
    }

    @Test
    fun overlappingCallsOnlyRequestStillMissingNames() = runBlocking(Dispatchers.IO) {
        withTimeout(10_000L) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val first = async {
                cache.resolve(listOf("A", "B")) {
                    started.complete(Unit)
                    finish.await()
                    listOf(vector(1), vector(2))
                }
            }
            started.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                StoreVectorCache(context).resolve(listOf("B", "C")) { batch ->
                    assertEquals(listOf("C"), batch)
                    listOf(vector(3))
                }
            }
            finish.complete(Unit)
            assertEquals(2, first.await().size)
            val result = second.await()
            assertArrayEquals(vector(2), result.getValue("B"), 0f)
            assertArrayEquals(vector(3), result.getValue("C"), 0f)
        }
    }

    @Test
    fun previousModelWithSameDimensionsIsAMissUntilRebuilt() = runBlocking(Dispatchers.IO) {
        val names = listOf("상점")
        cache.resolve(names) { listOf(vector()) }
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL("UPDATE vectors SET contract = 'old-model/768/merchant-v1'")
        }
        assertTrue(cache.read(names).isEmpty())
        assertEquals(0, cache.count())
        assertEquals(names, cache.missing(names))
        cache.resolve(names) { listOf(vector(4)) }
        assertEquals(1, cache.count())
        assertArrayEquals(vector(4), cache.read(names).getValue("상점"), 0f)
    }

    @Test
    fun cancellationKeepsCompletedChunkAndRetryFetchesOnlyRemainder() = runBlocking(Dispatchers.IO) {
        val names = (1..51).map { "상점$it" }
        try {
            cache.resolve(names) { batch ->
                if (batch.size == 3) throw CancellationException()
                assertEquals(48, batch.size)
                batch.map { vector() }
            }
            throw AssertionError("cancellation swallowed")
        } catch (_: CancellationException) {
            assertEquals(48, cache.count())
        }
        val result = StoreVectorCache(context).resolve(names) { batch ->
            assertEquals(names.takeLast(3), batch)
            batch.map { vector(1) }
        }
        assertEquals(51, result.size)
    }

    @Test
    fun invalidOrPartialBatchIsAtomicAndFailuresDoNotTriggerRepeatedRequests() = runBlocking(Dispatchers.IO) {
        val names = listOf("A", "B", "C")
        val invalid = listOf(
            emptyList(), listOf(vector()), listOf(vector(), FloatArray(13)),
            listOf(vector(), FloatArray(768)), listOf(vector(), vector().apply { this[0] = Float.NaN }),
            listOf(vector(), vector().apply { this[0] = 1.5f })
        )
        for (response in invalid) {
            cache.clear()
            cache.resolve(listOf("A")) { listOf(vector()) }
            assertEquals(setOf("A"), cache.resolve(names) { response }.keys)
            assertEquals(setOf("A"), cache.resolve(names) { throw AssertionError("retry loop") }.keys)
            assertEquals(1, cache.count())
        }
        cache.clear()
        val many = (1..49).map { "상점$it" }
        val result = cache.resolve(many) { batch ->
            if (batch.size == 1) throw IOException()
            batch.map { vector() }
        }
        assertEquals(48, result.size)
        assertEquals(many.takeLast(1), cache.missing(many))
    }

    @Test
    fun clearFencesInflightAndWaitingRequestsWithoutBlockingOnFetch() = runBlocking(Dispatchers.IO) {
        withTimeout(10_000L) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            cache.resolve(listOf("A")) { listOf(vector()) }
            val request = async {
                cache.resolve(listOf("A", "B")) {
                    started.complete(Unit)
                    finish.await()
                    listOf(vector())
                }
            }
            started.await()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                cache.resolve(listOf("C")) { throw AssertionError("stale request") }
            }
            StoreVectorCache(context).clear()
            finish.complete(Unit)
            assertTrue(request.await().isEmpty())
            assertTrue(waiting.await().isEmpty())
            assertEquals(0, cache.count())
            assertEquals(1, cache.resolve(listOf("C")) { listOf(vector()) }.size)
        }
    }
}
