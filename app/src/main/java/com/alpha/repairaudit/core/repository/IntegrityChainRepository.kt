package com.alpha.repairaudit.core.repository

import com.alpha.repairaudit.core.model.*

interface IntegrityChainRepository {
    suspend fun appendChain(sessionId: String, entries: List<ChainEntry>): ChainAppendResult
    suspend fun getChain(sessionId: String): List<ChainEntry>
    suspend fun getHead(sessionId: String): ChainEntry?
    suspend fun saveSignedHead(head: SignedHead): SignedHeadSaveResult
    suspend fun getSignedHead(sessionId: String): SignedHead?
    suspend fun saveBaselineReceipt(receipt: BaselineReceipt): BaselineReceiptSaveResult
    suspend fun getBaselineReceipt(sessionId: String): BaselineReceipt?
}
