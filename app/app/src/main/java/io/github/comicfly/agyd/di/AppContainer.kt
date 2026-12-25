package io.github.comicfly.agyd.di

import android.content.Context
import io.github.comicfly.agyd.data.prefs.AppPreferencesRepository
import io.github.comicfly.agyd.data.runtime.DaemonWsClient
import io.github.comicfly.agyd.data.runtime.RootRuntimeManager
import io.github.comicfly.agyd.runtime.LiveStatusNotificationManager
import io.github.comicfly.agyd.state.AgydViewModel
import java.io.File

/**
 * Manual dependency container (per AGENTS.md: NO Hilt, NO Room).
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val runtimeJsonFile: File = File(appContext.filesDir, "runtime.json")
    val preferencesRepository: AppPreferencesRepository = AppPreferencesRepository(appContext)
    val wsClient: DaemonWsClient = DaemonWsClient(runtimeJsonFile)
    val runtimeManager: RootRuntimeManager = RootRuntimeManager(appContext, wsClient)

    val viewModel: AgydViewModel by lazy {
        AgydViewModel(
            preferencesRepository = preferencesRepository,
            wsClient = wsClient,
            runtimeManager = runtimeManager,
            runtimeJsonFile = runtimeJsonFile
        )
    }

    val liveNotificationManager: LiveStatusNotificationManager by lazy {
        LiveStatusNotificationManager(
            context = appContext,
            stateFlowProvider = { viewModel.state }
        )
    }
}
