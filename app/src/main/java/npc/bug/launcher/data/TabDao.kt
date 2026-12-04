package npc.bug.launcher.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface TabDao {
    @Query("SELECT * FROM tabs ORDER BY position")
    fun getAllTabs(): Flow<List<TabEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTab(tab: TabEntity): Long

    @Update
    suspend fun updateTab(tab: TabEntity)

    @Delete
    suspend fun deleteTab(tab: TabEntity)

    @Query("SELECT * FROM tabs WHERE id = :id")
    suspend fun getTabById(id: Long): TabEntity?

    @Query("SELECT COUNT(*) FROM tabs")
    suspend fun getTabCount(): Int

    @Query("UPDATE tabs SET position = :position WHERE id = :id")
    suspend fun updateTabOrder(id: Long, position: Int)
}
