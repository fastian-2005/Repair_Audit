package com.alpha.repairaudit.data.local.repository

import androidx.room.withTransaction
import com.alpha.repairaudit.core.model.SourceRecordType
import com.alpha.repairaudit.data.local.AppDatabase

/** Deletes evidence rows before their source observations; callers already hold a Room transaction. */
internal object RoomReferenceCleanup {
    suspend fun deleteEvidenceFor(db: AppDatabase, references: List<Pair<SourceRecordType, String>>): Int {
        val evidenceIds = references.flatMap { (type, id) ->
            db.evidenceReferences().evidenceByReference(type.name, id)
        }.toSet()
        if (evidenceIds.isEmpty()) return 0
        val ids = evidenceIds.toList()
        db.evidenceReferences().deleteForEvidenceBatched(ids)
        return db.evidence().deleteIdsBatched(ids)
    }
}
