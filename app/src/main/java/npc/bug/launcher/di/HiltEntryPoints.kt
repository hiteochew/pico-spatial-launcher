package npc.bug.launcher.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import npc.bug.launcher.data.LauncherRepository
import npc.bug.launcher.manager.AppManager
import npc.bug.launcher.manager.EmbeddedAppManager
import npc.bug.launcher.manager.FloatingWindowManager
import npc.bug.launcher.ui.viewmodel.LauncherViewModel

/**
 * EntryPoint 用于从 Application 级别的 Hilt 组件中获取依赖。
 *
 * 因为 MainActivity 继承的是 PICO 的 SpatialLaunchActivity（不是 ComponentActivity），
 * 所以不能使用 @AndroidEntryPoint。ViewModels 也因此无法直接用 hiltViewModel()。
 * 我们通过 EntryPoint 在 Composable 层手动构造 Factory，传给 viewModel()。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ViewModelFactoryEntryPoint {
    fun launcherViewModelFactory(): LauncherViewModelFactory
}

/**
 * 手动构造 LauncherViewModel 的 Factory。从 SingletonComponent 中拿到所有构造参数。
 */
class LauncherViewModelFactory(
    private val repository: LauncherRepository,
    private val appManager: AppManager,
    private val embeddedAppManager: EmbeddedAppManager,
    private val floatingWindowManager: FloatingWindowManager,
    private val appContext: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(LauncherViewModel::class.java)) {
            "Unknown ViewModel class: ${modelClass.name}"
        }
        return LauncherViewModel(repository, appManager, embeddedAppManager, floatingWindowManager, appContext) as T
    }
}

/**
 * 便捷函数：从任意 Context（建议是 applicationContext）拿到 LauncherViewModel 的 Factory。
 */
fun getLauncherViewModelFactory(context: Context): ViewModelProvider.Factory {
    val appContext = context.applicationContext
    val entryPoint = EntryPointAccessors.fromApplication(
        appContext,
        ViewModelFactoryEntryPoint::class.java
    )
    return entryPoint.launcherViewModelFactory()
}
