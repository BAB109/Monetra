package com.expenseflow.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.expenseflow.core.database.converter.SyncState
import com.expenseflow.core.database.entity.SyncMetadataEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncMetadataDao {

    @Query("SELECT * FROM sync_metadata WHERE local_expense_id = :localExpenseId LIMIT 1")
    suspend fun getByLocalExpenseId(localExpenseId: String): SyncMetadataEntity?

    @Query("SELECT * FROM sync_metadata WHERE sync_state != :syncedState")
    fun observePendingSync(syncedState: SyncState = SyncState.SYNCED): Flow<List<SyncMetadataEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(metadata: SyncMetadataEntity)

    @Query("DELETE FROM sync_metadata WHERE local_expense_id = :localExpenseId")
    suspend fun deleteByLocalExpenseId(localExpenseId: String): Int
}
