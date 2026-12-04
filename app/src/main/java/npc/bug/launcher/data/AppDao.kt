package npc.bug.launcher.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    @Query("SELECT * FROM apps WHERE isHidden = 0 AND isDeleted = 0 ORDER BY tabId, folderId IS NOT NULL, position")
    fun getAllApps(): Flow<List<AppEntity>>

    @Query("SELECT * FROM apps WHERE isHidden = 0 AND isDeleted = 0")
    suspend fun getAllAppsOnce(): List<AppEntity>

    @Query("SELECT COUNT(*) FROM apps WHERE isDeleted = 0")
    suspend fun countApps(): Int

    @Query("SELECT * FROM apps WHERE tabId = :tabId AND isHidden = 0 AND isDeleted = 0 ORDER BY folderId IS NOT NULL, position")
    fun getAppsByTab(tabId: Long): Flow<List<AppEntity>>

    @Query("SELECT * FROM apps WHERE folderId = :folderId AND isHidden = 0 AND isDeleted = 0 ORDER BY position")
    fun getAppsByFolder(folderId: Long): Flow<List<AppEntity>>

    @Query("SELECT * FROM apps WHERE packageName = :packageName AND isDeleted = 0 AND isHidden = 0 LIMIT 1")
    suspend fun getAppByPackage(packageName: String): AppEntity?

    @Query("SELECT * FROM apps WHERE packageName = :packageName LIMIT 1")
    suspend fun getAppByPackageIncludeSoftDeleted(packageName: String): AppEntity?

    @Query("SELECT * FROM apps WHERE id = :id")
    suspend fun getAppById(id: Long): AppEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertApp(app: AppEntity): Long

    @Update
    suspend fun updateApp(app: AppEntity)

    @Delete
    suspend fun deleteApp(app: AppEntity)

    @Query("UPDATE apps SET position = :position WHERE id = :id")
    suspend fun updatePosition(id: Long, position: Int)

    @Query("UPDATE apps SET folderId = :folderId, position = :position WHERE id = :id")
    suspend fun moveToFolder(id: Long, folderId: Long, position: Int)

    @Query("UPDATE apps SET folderId = NULL, tabId = :tabId, position = :position WHERE id = :id")
    suspend fun moveOutOfFolder(id: Long, tabId: Long, position: Int)

    @Query("UPDATE apps SET tabId = :tabId, folderId = NULL WHERE id = :id")
    suspend fun moveAppToTab(id: Long, tabId: Long)

    @Query("UPDATE apps SET isHidden = 1 WHERE id = :id")
    suspend fun hideApp(id: Long)

    @Query("UPDATE apps SET isDeleted = 1 WHERE id = :id")
    suspend fun removeApp(id: Long)

    @Query("SELECT MAX(position) FROM apps WHERE tabId = :tabId AND folderId IS NULL")
    suspend fun getMaxPositionForTab(tabId: Long): Int?
    @Query("UPDATE apps SET isDeleted = 0, isHidden = 0 WHERE id = :id")
    suspend fun restoreSoftDeletedApp(id: Long)

    @Query("UPDATE apps SET tabId = :tabId WHERE tabId = :oldTabId AND folderId IS NULL")
    suspend fun moveTabAppsToTab(oldTabId: Long, tabId: Long)

    @Query("UPDATE folders SET tabId = :tabId WHERE tabId = :oldTabId")
    suspend fun moveFoldersToTab(oldTabId: Long, tabId: Long)

    @Query("UPDATE apps SET tabId = :tabId WHERE tabId = :oldTabId AND folderId IS NOT NULL")
    suspend fun moveAppsWithFolderToTab(oldTabId: Long, tabId: Long)

    @Query("UPDATE apps SET tabId = :tabId WHERE folderId = :folderId")
    suspend fun moveFolderAppsToTab(folderId: Long, tabId: Long)
}
