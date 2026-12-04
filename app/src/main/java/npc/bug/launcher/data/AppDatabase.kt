package npc.bug.launcher.data

import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

@Database(entities = [AppEntity::class, FolderEntity::class, TabEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun appDao(): AppDao
    abstract fun folderDao(): FolderDao
    abstract fun tabDao(): TabDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                // 数据库文件存储到 /sdcard/Android/data/包名/files/ 目录
                val dbDir = getDatabaseDir(context)
                dbDir.mkdirs()

                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    File(dbDir, "launcher.db").absolutePath
                )
                    .addCallback(DatabaseCallback())
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }

        /**
         * 获取数据库存储目录：
         * 优先使用应用专属外部存储（/sdcard/Android/data/包名/files/），
         * 不需要存储权限，卸载时自动清除。
         */
        private fun getDatabaseDir(context: Context): File {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                // API 24+: 使用 getExternalDataDir
                context.dataDir?.let { File(it, "files") }
                    ?: File(context.filesDir, "database")
            } else {
                File(
                    Environment.getExternalStorageDirectory(),
                    "Android/data/${context.packageName}/files"
                )
            }
        }
    }

    private class DatabaseCallback : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            INSTANCE?.let { database ->
                CoroutineScope(Dispatchers.IO).launch {
                    val tabDao = database.tabDao()
                    // Create default tab
                    if (tabDao.getTabCount() == 0) {
                        tabDao.insertTab(TabEntity(name = "主屏幕", position = 0))
                    }
                }
            }
        }
    }
}
