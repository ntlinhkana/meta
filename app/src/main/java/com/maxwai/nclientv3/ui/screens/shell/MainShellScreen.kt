package com.maxwai.nclientv3.ui.screens.shell

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.GallerySummary
import com.maxwai.nclientv3.core.model.LocalGalleryItem
import com.maxwai.nclientv3.ui.components.FloatingMonetActionButton
import com.maxwai.nclientv3.ui.components.FluentBottomNavBar
import com.maxwai.nclientv3.ui.components.MainShellTab
import com.maxwai.nclientv3.ui.theme.LocalFluentColors

@Composable
fun MainShellScreen(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenRandomGallery: () -> Unit,
    onOpenRandomFavorite: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenApiKey: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit,
    onOpenManageTags: () -> Unit,
    onOpenStatusViewer: () -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenOnboarding: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val activeTab by viewModel.activeTab.collectAsState()
    val downloadedState by viewModel.downloadedState.collectAsState()
    val searchFabVisible by viewModel.searchFabVisible.collectAsState()
    val toastMsg by viewModel.toastMessage.collectAsState()

    LaunchedEffect(toastMsg) {
        val msg = toastMsg ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        viewModel.consumeToast()
    }

    BackHandler(enabled = downloadedState.selectionMode || activeTab != MainShellTab.HOME) {
        when {
            downloadedState.selectionMode -> viewModel.clearDownloadedSelection()
            activeTab != MainShellTab.HOME -> viewModel.selectTab(MainShellTab.HOME)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Crossfade(
            targetState = activeTab,
            animationSpec = tween(durationMillis = 130),
            label = "mainShellCrossfade",
            modifier = Modifier.fillMaxSize()
        ) { tab ->
            when (tab) {
                MainShellTab.HOME -> HomeTab(
                    viewModel = viewModel,
                    onOpenGallery = onOpenGallery
                )
                MainShellTab.FAVORITE -> FavoriteTab(
                    viewModel = viewModel,
                    onOpenGallery = onOpenGallery,
                    onOpenRandomFavorite = onOpenRandomFavorite
                )
                MainShellTab.DOWNLOADED -> DownloadedTab(
                    viewModel = viewModel,
                    onOpenLocalGallery = onOpenLocalGallery,
                    onOpenOriginalGallery = onOpenGalleryById
                )
                MainShellTab.SETTINGS -> SettingsTab(
                    viewModel = viewModel,
                    onOpenLogin = onOpenLogin,
                    onOpenApiKey = onOpenApiKey,
                    onOpenUserProfile = onOpenUserProfile,
                    onOpenManageTags = onOpenManageTags,
                    onOpenStatusViewer = onOpenStatusViewer,
                    onOpenStatusManager = onOpenStatusManager,
                    onOpenHistory = onOpenHistory,
                    onOpenOnboarding = onOpenOnboarding
                )
            }
        }

        FloatingMonetActionButton(
            visible = searchFabVisible && !downloadedState.selectionMode,
            iconRes = R.drawable.ic_search,
            contentDescription = "Search",
            onClick = onOpenSearch,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 78.dp)
        )

        FluentBottomNavBar(
            activeTab = activeTab,
            onSelectTab = { viewModel.selectTab(it) },
            onRandomClick = onOpenRandomGallery,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
