package npc.bug.launcher.di

import android.content.Context
import android.content.pm.PackageManager
import androidx.lifecycle.ViewModelProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import npc.bug.launcher.data.AppDao
import npc.bug.launcher.data.AppDatabase
import npc.bug.launcher.data.FolderDao
import npc.bug.launcher.data.LauncherRepository
import npc.bug.launcher.data.TabDao
import npc.bug.launcher.manager.AppManager
import npc.bug.launcher.manager.EmbeddedAppManager
import npc.bug.launcher.manager.FloatingWindowManager
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        return AppDatabase.getDatabase(context)
    }

    @Provides
    fun provideAppDao(database: AppDatabase): AppDao {
        return database.appDao()
    }

    @Provides
    fun provideFolderDao(database: AppDatabase): FolderDao {
        return database.folderDao()
    }

    @Provides
    fun provideTabDao(database: AppDatabase): TabDao {
        return database.tabDao()
    }

    @Provides
    @Singleton
    fun providePackageManager(@ApplicationContext context: Context): PackageManager {
        return context.packageManager
    }

    /**
     * 提供 LauncherViewModel 的 ViewModelProvider.Factory。
     * 因为 MainActivity 是 SpatialLaunchActivity（非 ComponentActivity），
     * 无法使用 @AndroidEntryPoint + hiltViewModel()，所以通过 EntryPoint
     * 在 Compose 层手动取 Factory 传给 viewModel()。
     */
    @Provides
    fun provideLauncherViewModelFactory(
        repository: LauncherRepository,
        appManager: AppManager,
        embeddedAppManager: EmbeddedAppManager,
        floatingWindowManager: FloatingWindowManager,
        @ApplicationContext context: Context
    ): LauncherViewModelFactory {
        return LauncherViewModelFactory(repository, appManager, embeddedAppManager, floatingWindowManager, context)
    }
}
