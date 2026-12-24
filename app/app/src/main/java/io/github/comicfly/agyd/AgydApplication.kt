package io.github.comicfly.agyd

import android.app.Application
import com.topjohnwu.superuser.Shell
import io.github.comicfly.agyd.di.AppContainer

class AgydApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(15)
        )
        container = AppContainer(this)
    }
}
