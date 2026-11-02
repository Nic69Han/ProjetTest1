package com.linkgrabber.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linkgrabber.app.R
import com.linkgrabber.app.data.DownloadStatus

@Composable
fun MainScreen(vm: MainViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val active = downloads.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == Tab.GRABBER, onClick = { vm.selectTab(Tab.GRABBER) },
                    icon = { Icon(Icons.Filled.Link, null) }, label = { Text(stringResource(R.string.tab_grabber)) },
                )
                NavigationBarItem(
                    selected = tab == Tab.DOWNLOADS, onClick = { vm.selectTab(Tab.DOWNLOADS) },
                    icon = { Icon(Icons.Filled.CloudDownload, null) },
                    label = { Text(stringResource(R.string.tab_downloads) + if (active > 0) " ($active)" else "") },
                )
                NavigationBarItem(
                    selected = tab == Tab.SETTINGS, onClick = { vm.selectTab(Tab.SETTINGS) },
                    icon = { Icon(Icons.Filled.Settings, null) }, label = { Text(stringResource(R.string.tab_settings)) },
                )
            }
        },
    ) { pad ->
        when (tab) {
            Tab.GRABBER -> GrabberScreen(vm, Modifier.padding(pad))
            Tab.DOWNLOADS -> DownloadsScreen(vm, Modifier.padding(pad))
            Tab.SETTINGS -> SettingsScreen(vm, Modifier.padding(pad))
        }
    }
}
