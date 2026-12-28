package com.sproutmemo.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.sproutmemo.android.appupdate.SproutAppUpdateHolder
import com.sproutmemo.android.ui.components.AppUpdateHost
import com.sproutmemo.android.ui.components.SproutToastHost
import com.sproutmemo.android.ui.navigation.AppNavigation

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.ui.theme.SproutMemoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val tokenManager = ApiClient.getTokenManager(applicationContext)
        com.sproutmemo.android.data.remote.NetworkProbeManager.init(applicationContext)
        com.sproutmemo.android.data.remote.SessionMetadataRepository.init(applicationContext)
        com.sproutmemo.android.data.sync.NoteSyncManager.init(applicationContext)
        val appUpdateManager = SproutAppUpdateHolder.init(applicationContext)

        setContent {
            val themeId by tokenManager.themeIdFlow.collectAsState(initial = 18)
            SproutMemoTheme(themeId = themeId) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AppNavigation()
                        AppUpdateHost(appUpdateManager = appUpdateManager)
                        SproutToastHost()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SproutAppUpdateHolder.getManager(applicationContext).onAppForegroundChanged(true)
    }

    override fun onStop() {
        SproutAppUpdateHolder.getManager(applicationContext).onAppForegroundChanged(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        com.sproutmemo.android.data.remote.NetworkProbeManager.probeAndSelectBestUrlOnResume(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        com.sproutmemo.android.data.remote.NetworkProbeManager.stopMonitoring()
    }
}
