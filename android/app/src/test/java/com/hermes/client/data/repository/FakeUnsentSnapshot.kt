package com.hermes.client.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory [UnsentSnapshot] for tests, applying the store's own rules ([putUnsent], [removeUnsent])
 * so a test exercises the real one-record-per-conversation semantics rather than a mock's idea of
 * them. The sibling of [FakeDraftSnapshot], deliberately shaped the same way.
 */
class FakeUnsentSnapshot(
    initial: List<UnsentRecord> = emptyList(),
    /** Hold [read] open, to model a disk read still in flight while the screen is already up. */
    private val readGate: kotlinx.coroutines.Deferred<Unit>? = null,
) : UnsentSnapshot {
    private val records = MutableStateFlow(initial)
    var readAfterSnapshotGate: kotlinx.coroutines.Deferred<Unit>? = null
    var removeFailure: Exception? = null
    var acknowledgeGate: kotlinx.coroutines.Deferred<Unit>? = null
    var removeGate: kotlinx.coroutines.Deferred<Unit>? = null
    var modelFailureWriteGate: kotlinx.coroutines.Deferred<Unit>? = null
    var saves = 0
        private set

    override val tokens: Flow<Set<String>> =
        records.map { list -> list.filter { it.composer?.withdrawn != true && !it.deliveryUnconfirmed }.mapTo(mutableSetOf()) { it.token } }

    override suspend fun read(token: String): UnsentRecord? {
        readGate?.await()
        return records.value.filter { it.token == token }.maxByOrNull { it.updatedAt }
    }

    override suspend fun readAll(token: String): List<UnsentRecord> {
        readGate?.await()
        val snapshot = records.value.filter { it.token == token }
        readAfterSnapshotGate?.await()
        return snapshot
    }

    override suspend fun save(record: UnsentRecord) {
        if (record.code == "HR-MODEL-005") modelFailureWriteGate?.await()
        saves++
        records.value = putUnsent(records.value, record)
    }

    override suspend fun updateFirstModel(token: String, accountId: String, provider: String, model: String) {
        records.value = records.value.map { it.withFirstModel(token, accountId, provider, model) }
    }

    override suspend fun clear(token: String) {
        records.value = removeUnsent(records.value, token)
    }

    override suspend fun clearMessage(token: String, messageId: String) {
        records.value = records.value.filterNot { it.token == token && it.messageId == messageId }
    }

    override suspend fun clearAcknowledged(token: String, messageId: String) {
        acknowledgeGate?.await()
        clearMessage(token, messageId)
    }

    override suspend fun removeUnknownNotice(token: String, messageId: String) {
        removeGate?.await()
        removeFailure?.let { throw it }
        records.value = records.value.filterNot {
            it.token == token && it.messageId == messageId && it.deliveryUnconfirmed
        }
    }

    fun peek(token: String): UnsentRecord? = records.value.filter { it.token == token }.maxByOrNull { it.updatedAt }
}
