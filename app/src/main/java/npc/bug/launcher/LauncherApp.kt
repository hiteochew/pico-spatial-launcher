package npc.bug.launcher

import android.app.Application
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.launch
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}

fun mainApp(scope: SpatialAppScope) = with(scope) {
    DefaultWindowContainer {
        PicoTheme {
            LauncherScreenContent()
        }
    }
}
