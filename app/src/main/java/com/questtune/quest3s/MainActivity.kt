package com.questtune.quest3s

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import com.questtune.quest3s.apply.HttpAdbBridgeClient
import com.questtune.quest3s.apply.PerformanceApplier
import com.questtune.quest3s.capabilities.Quest3SCapabilityDetector
import com.questtune.quest3s.library.AndroidAppLauncher
import com.questtune.quest3s.library.PackageManagerAppLibraryRepository
import com.questtune.quest3s.storage.JsonFileProfileStorage
import com.questtune.quest3s.ui.QuestTuneApp
import com.questtune.quest3s.ui.QuestTuneViewModel
import com.questtune.quest3s.ui.theme.QuestTuneTheme
import java.io.File

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val storage = JsonFileProfileStorage(File(filesDir, "questtune_state"))
        val bridgeClient = HttpAdbBridgeClient()
        val capabilityDetector = Quest3SCapabilityDetector(bridgeClient)
        val applier = PerformanceApplier(bridgeClient, storage)
        val libraryRepository = PackageManagerAppLibraryRepository(applicationContext)
        val appLauncher = AndroidAppLauncher(applicationContext)

        val factory = QuestTuneViewModel.Factory(
            libraryRepository = libraryRepository,
            appLauncher = appLauncher,
            storage = storage,
            capabilityDetector = capabilityDetector,
            applier = applier
        )
        val viewModel = ViewModelProvider(this, factory)[QuestTuneViewModel::class.java]

        setContent {
            QuestTuneTheme {
                QuestTuneApp(viewModel = viewModel)
            }
        }
    }
}
