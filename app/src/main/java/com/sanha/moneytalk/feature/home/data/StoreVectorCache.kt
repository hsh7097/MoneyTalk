package com.sanha.moneytalk.feature.home.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt

/** 호출자가 정제한 거래처명으로만 조회한다. 기존 장부와 SMS 벡터는 읽거나 변경하지 않는다. */
internal class StoreVectorCache(context: Context) {
    private val file = File(context.noBackupFilesDir, "merchant-vectors.db")
    private val gate = gates.getOrPut(file.absolutePath) { Gate() }

    private class Gate {
        val resolve = Mutex()
        val disk = Mutex()
        @Volatile var generation = 0L
        @Volatile var retryAt = 0L

        fun coolDown() {
            retryAt = SystemClock.elapsedRealtime() + RETRY_DELAY_MS
        }
    }

    suspend fun resolve(
        names: List<String>,
        fetch: suspend (List<String>) -> List<FloatArray>
    ): Map<String, FloatArray> {
        val generation = gate.generation
        return withContext(Dispatchers.IO) {
            // 앞선 호출이 저장한 결과까지 읽고, 아직 없는 이름만 요청한다.
            gate.resolve.withLock {
                val unique = names.filter { it.isNotBlank() }.distinct()
                val known = read(unique).toMutableMap()
                val missing = unique.filterNot { it in known }
                for (batch in missing.chunked(BATCH_SIZE)) {
                    currentCoroutineContext().ensureActive()
                    if (generation != gate.generation) return@withContext emptyMap()
                    if (SystemClock.elapsedRealtime() < gate.retryAt) break
                    val vectors = try {
                        fetch(batch)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    currentCoroutineContext().ensureActive()
                    val valid = if (vectors.size == batch.size) vectors.mapNotNull(::normalized) else emptyList()
                    gate.disk.withLock {
                        // 외부 요청 중 초기화된 캐시는 이전 응답으로 다시 채우지 않는다.
                        if (generation != gate.generation) return@withContext emptyMap()
                        if (valid.size != batch.size) {
                            gate.coolDown()
                            return@withContext known
                        }
                        try {
                            save(batch, valid)
                        } catch (_: SQLiteException) {
                            gate.coolDown()
                            return@withContext known
                        }
                        batch.forEachIndexed { index, name -> known[name] = valid[index] }
                    }
                }
                if (generation == gate.generation) known else emptyMap()
            }
        }
    }

    suspend fun read(names: List<String>): Map<String, FloatArray> {
        val known = mutableMapOf<String, FloatArray>()
        lookup(names, includeVectors = true) { name, bytes ->
            if (bytes == null || bytes.size != VECTOR_BYTES) return@lookup
            val vector = FloatArray(DIMENSIONS)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(vector)
            normalized(vector)?.let { known[name] = it }
        }
        return known
    }

    suspend fun missing(names: List<String>): List<String> {
        val pending = names.filter { it.isNotBlank() }.toMutableSet()
        lookup(names, includeVectors = false) { name, _ -> pending.remove(name) }
        return pending.toList()
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) {
        gate.disk.withLock {
            if (!file.exists()) return@withContext 0
            var count = 0
            try {
                database { db ->
                    db.rawQuery("SELECT COUNT(*) FROM vectors WHERE $CURRENT", arrayOf(CONTRACT)).use {
                        if (it.moveToFirst()) count = it.getInt(0)
                    }
                }
            } catch (_: SQLiteException) {
                gate.coolDown()
            }
            count
        }
    }

    private suspend fun lookup(
        names: List<String>,
        includeVectors: Boolean,
        found: (String, ByteArray?) -> Unit
    ) = withContext(Dispatchers.IO) {
        val byDigest = names.asSequence().filter { it.isNotBlank() }.distinct().associateBy(::digest)
        gate.disk.withLock {
            if (byDigest.isEmpty() || !file.exists()) return@withContext
            try {
                database { db ->
                    val columns = if (includeVectors) "digest, vector" else "digest"
                    for (keys in byDigest.keys.chunked(500)) {
                        currentCoroutineContext().ensureActive()
                        val params = keys.joinToString(",") { "?" }
                        db.rawQuery(
                            "SELECT $columns FROM vectors WHERE $CURRENT AND digest IN ($params)",
                            (listOf(CONTRACT) + keys).toTypedArray()
                        ).use { rows ->
                            while (rows.moveToNext()) {
                                val name = byDigest[rows.getString(0)] ?: continue
                                found(name, if (includeVectors) rows.getBlob(1) else null)
                            }
                        }
                    }
                }
            } catch (_: SQLiteException) {
                gate.coolDown()
            }
        }
    }

    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        gate.disk.withLock {
            gate.generation++
            gate.retryAt = 0L
            if (file.exists()) database { it.delete("vectors", null, null) }
        }
    }

    private fun save(names: List<String>, vectors: List<FloatArray>) = database { db ->
        db.beginTransaction()
        try {
            db.compileStatement("INSERT OR REPLACE INTO vectors(digest, contract, vector) VALUES (?, ?, ?)").use { sql ->
                sql.bindString(2, CONTRACT)
                names.forEachIndexed { index, name ->
                    val bytes = ByteBuffer.allocate(VECTOR_BYTES).order(ByteOrder.LITTLE_ENDIAN)
                    bytes.asFloatBuffer().put(vectors[index])
                    sql.bindString(1, digest(name))
                    sql.bindBlob(3, bytes.array())
                    sql.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private inline fun database(block: (SQLiteDatabase) -> Unit) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS vectors (" +
                    "digest TEXT PRIMARY KEY, contract TEXT NOT NULL, vector BLOB NOT NULL)"
            )
            block(db)
        }
    }

    private fun digest(name: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    private fun normalized(vector: FloatArray): FloatArray? {
        if (vector.size != DIMENSIONS) return null
        val norm = sqrt(vector.sumOf { it.toDouble() * it })
        if (!norm.isFinite() || abs(norm - 1.0) > 0.01) return null
        return FloatArray(DIMENSIONS) { (vector[it] / norm).toFloat() }
    }

    private companion object {
        const val DIMENSIONS = 768
        const val VECTOR_BYTES = DIMENSIONS * Float.SIZE_BYTES
        const val CONTRACT = "text-embedding-3-large/$DIMENSIONS/merchant-v1"
        const val CURRENT = "contract = ? AND length(vector) = $VECTOR_BYTES"
        const val BATCH_SIZE = 48
        const val RETRY_DELAY_MS = 30_000L
        val gates = ConcurrentHashMap<String, Gate>()
    }
}
