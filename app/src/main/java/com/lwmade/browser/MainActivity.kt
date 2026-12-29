package com.lwmade.browser

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.lwmade.browser.ui.BrowserApp
import com.lwmade.browser.ui.viewmodel.BrowserViewModel

/**
 * Single-activity entry point. All screens are Compose destinations inside
 * [BrowserApp]; the ViewModel is retained across configuration changes.
 * WebViews pause/resume with the activity lifecycle (idle CPU stays ~0).
 */
class MainActivity : ComponentActivity() {

    private val graph: AppGraph
        get() = (application as LwmadeApplication).graph

    private val viewModel: BrowserViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return BrowserViewModel(graph.toDependencies()) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BrowserApp(viewModel)
        }
    }

    override fun onPause() {
        super.onPause()
        viewModel.pauseWebViews()
        viewModel.flushBlockingStats()
    }

    override fun onResume() {
        super.onResume()
        viewModel.resumeWebViews()
    }
}
