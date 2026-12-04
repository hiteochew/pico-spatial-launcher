package npc.bug.launcher.data

import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LauncherRepository @Inject constructor(
    private val appDao: AppDao,
    private val folderDao: FolderDao,
    private val tabDao: TabDao
) {
    // Apps
    fun getAllApps(): Flow<List<AppEntity>> = appDao.getAllApps()

    suspend fun getAllAppsOnce(): List<AppEntity> = appDao.getAllAppsOnce()

    suspend fun countApps(): Int = appDao.countApps()

    suspend fun searchAllApps(query: String): List<AppEntity> =
        appDao.getAllAppsOnce().filter { it.appName.contains(query, ignoreCase = true) }

    fun getAppsByTab(tabId: Long): Flow<List<AppEntity>> = appDao.getAppsByTab(tabId)

    fun getAppsByFolder(folderId: Long): Flow<List<AppEntity>> = appDao.getAppsByFolder(folderId)

    suspend fun getAppByPackage(packageName: String): AppEntity? = appDao.getAppByPackage(packageName)

    suspend fun getAppByPackageIncludeSoftDeleted(packageName: String): AppEntity? =
        appDao.getAppByPackageIncludeSoftDeleted(packageName)

    suspend fun restoreSoftDeletedApp(id: Long) = appDao.restoreSoftDeletedApp(id)

    suspend fun getAppById(id: Long): AppEntity? = appDao.getAppById(id)

    suspend fun insertApp(app: AppEntity): Long = appDao.insertApp(app)

    suspend fun updateApp(app: AppEntity) = appDao.updateApp(app)

    suspend fun deleteApp(app: AppEntity) = appDao.deleteApp(app)

    suspend fun updatePosition(id: Long, position: Int) = appDao.updatePosition(id, position)

    suspend fun moveToFolder(id: Long, folderId: Long, position: Int) = appDao.moveToFolder(id, folderId, position)

    suspend fun moveOutOfFolder(id: Long, tabId: Long, position: Int) = appDao.moveOutOfFolder(id, tabId, position)
    suspend fun moveAppToTab(id: Long, tabId: Long) = appDao.moveAppToTab(id, tabId)

    suspend fun hideApp(id: Long) = appDao.hideApp(id)

    suspend fun removeApp(id: Long) = appDao.removeApp(id)

    suspend fun getMaxPositionForTab(tabId: Long): Int? = appDao.getMaxPositionForTab(tabId)

    // Folders
    fun getFoldersByTab(tabId: Long): Flow<List<FolderEntity>> = folderDao.getFoldersByTab(tabId)

    suspend fun insertFolder(folder: FolderEntity): Long = folderDao.insertFolder(folder)

    suspend fun updateFolder(folder: FolderEntity) = folderDao.updateFolder(folder)

    suspend fun deleteFolder(folder: FolderEntity) = folderDao.deleteFolder(folder)

    suspend fun getFolderById(id: Long): FolderEntity? = folderDao.getFolderById(id)

    suspend fun deleteFolderById(id: Long) = folderDao.deleteFolderById(id)

    // Tabs
    fun getAllTabs(): Flow<List<TabEntity>> = tabDao.getAllTabs()

    suspend fun insertTab(tab: TabEntity): Long = tabDao.insertTab(tab)

    suspend fun updateTab(tab: TabEntity) = tabDao.updateTab(tab)

    suspend fun deleteTab(tab: TabEntity) = tabDao.deleteTab(tab)

    suspend fun getTabById(id: Long): TabEntity? = tabDao.getTabById(id)

    suspend fun reorderTabs(tabs: List<TabEntity>) {
        tabs.forEachIndexed { index, tab ->
            tabDao.updateTabOrder(tab.id, index)
        }
    }

    suspend fun getTabCount(): Int = tabDao.getTabCount()

    suspend fun moveTabAppsToTab(oldTabId: Long, tabId: Long) = appDao.moveTabAppsToTab(oldTabId, tabId)

    suspend fun moveFoldersToTab(oldTabId: Long, tabId: Long) = appDao.moveFoldersToTab(oldTabId, tabId)

    suspend fun moveAppsWithFolderToTab(oldTabId: Long, tabId: Long) = appDao.moveAppsWithFolderToTab(oldTabId, tabId)

    suspend fun moveFolderAppsToTab(folderId: Long, tabId: Long) = appDao.moveFolderAppsToTab(folderId, tabId)

    suspend fun moveFolderToTab(folderId: Long, tabId: Long) = folderDao.moveFolderToTab(folderId, tabId)
}
