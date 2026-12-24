package com.anychat.app.nativeui.data

import com.anychat.app.nativeui.network.ProviderApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

internal class SemanticMemory(private val api: ProviderApi, private val vault: ProviderKeyVault) {
    private data class CacheKey(val provider: String, val url: String, val model: String, val profile: String, val id: String, val revision: Long, val contentHash: Int)
    private val cache = LinkedHashMap<CacheKey, List<Double>>(64, .75f, true)
    private val lock = Mutex()

    suspend fun rank(config: ProviderConfig, model: String, notes: List<ProfileMemoryEntry>, query: String, limit: Int): List<ProfileMemoryEntry>? {
        if (notes.isEmpty() || query.isBlank() || config.wireFormat !in setOf(ProviderFormat.OPENAI, ProviderFormat.RESPONSES)) return null
        return try {
            lock.withLock {
                val candidates = notes.take(32)
                fun cacheKey(entry: ProfileMemoryEntry) = CacheKey(config.id, config.baseUrl, model, entry.profileId, entry.id, entry.updatedAt, 31 * entry.title.hashCode() + entry.content.hashCode())
                val missing = candidates.filter { cacheKey(it) !in cache }
                val secret = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
                val vectors = api.embeddings(config.copy(model = model), secret,
                    listOf(query.take(1800)) + missing.map { "${it.title}\n${it.content}".take(4000) })
                missing.zip(vectors.drop(1)).forEach { (entry, vector) -> cache[cacheKey(entry)] = vector }
                while (cache.size > 256) cache.remove(cache.keys.first())
                val target = vectors.first()
                candidates.map(::cacheKey).filter { cache[it]?.size != target.size }.forEach { cache.remove(it) }
                candidates.mapNotNull { note -> cache[cacheKey(note)]?.let { vector -> cosine(target, vector)?.let { note to it } } }
                    .filter { it.second >= .25 }.sortedByDescending { it.second }.take(limit).map { it.first }.takeIf { it.isNotEmpty() }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }

    companion object {
        fun cosine(a: List<Double>, b: List<Double>): Double? {
            if (a.size != b.size || a.isEmpty()) return null
            var dot = 0.0
            var aa = 0.0
            var bb = 0.0
            for (i in a.indices) { dot += a[i] * b[i]; aa += a[i] * a[i]; bb += b[i] * b[i] }
            return (dot / (sqrt(aa) * sqrt(bb))).takeIf { it.isFinite() }
        }
    }
}
