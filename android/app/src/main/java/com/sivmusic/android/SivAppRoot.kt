package com.sivmusic.android

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sivmusic.android.data.repository.Load
import com.sivmusic.android.ui.components.AuroraBackground
import com.sivmusic.android.ui.components.LocalContainer
import com.sivmusic.android.ui.components.LocalMotion
import com.sivmusic.android.ui.components.LocalNav
import com.sivmusic.android.ui.components.LocalSnackbar
import com.sivmusic.android.ui.components.LocalSnackbarScope
import com.sivmusic.android.ui.components.SivBottomBar
import com.sivmusic.android.ui.components.SivNavigator
import com.sivmusic.android.ui.screens.AlbumScreen
import com.sivmusic.android.ui.screens.ArtistScreen
import com.sivmusic.android.ui.screens.DownloadsScreen
import com.sivmusic.android.ui.screens.EqualizerScreen
import com.sivmusic.android.ui.screens.HistoryScreen
import com.sivmusic.android.ui.screens.HomeScreen
import com.sivmusic.android.ui.screens.ImportScreen
import com.sivmusic.android.ui.screens.LibraryScreen
import com.sivmusic.android.ui.screens.ListenTogetherScreen
import com.sivmusic.android.ui.screens.LocalFilesScreen
import com.sivmusic.android.ui.screens.LocalPlaylistScreen
import com.sivmusic.android.ui.screens.LyricsScreen
import com.sivmusic.android.ui.screens.MoodScreen
import com.sivmusic.android.ui.screens.PlayerScreen
import com.sivmusic.android.ui.screens.PlaylistScreen
import com.sivmusic.android.ui.screens.QueueScreen
import com.sivmusic.android.ui.screens.SearchScreen
import com.sivmusic.android.ui.screens.SettingsScreen
import com.sivmusic.android.ui.screens.SmartMixScreen
import com.sivmusic.android.ui.screens.SmartEditorScreen
import com.sivmusic.android.ui.screens.StatsScreen
import com.sivmusic.android.ui.screens.WrappedScreen
import com.sivmusic.android.ui.screens.playAndOpen
import com.sivmusic.android.ui.theme.LocalSivMotion
import com.sivmusic.android.ui.theme.sivNavTransition
import com.sivmusic.android.ui.theme.sivNowPlayingEnter
import com.sivmusic.android.ui.theme.sivNowPlayingExit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

sealed interface DeepLink {
    data class PlayVideo(val videoId: String) : DeepLink
    data class OpenPlaylist(val browseId: String) : DeepLink
    data class Search(val query: String) : DeepLink
}

@Composable
fun SivAppRoot(
    deepLinks: StateFlow<DeepLink?>,
    onDeepLinkConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as SivApp).container }
    val navController = rememberNavController()
    val navigator = remember(navController) { SivNavigator(navController) }
    val snackbarHostState = remember { SnackbarHostState() }
    val appScope = rememberCoroutineScope()
    val motion = LocalSivMotion.current
    val backStackEntry by navController.currentBackStackEntryAsState()
    val topRoute = backStackEntry?.destination?.route?.substringBefore('?')?.substringBefore('/') ?: "home"
    val showBottomBar = topRoute in setOf("home", "search", "library")
    val hasQueue by remember(container) {
        container.controller.state.map { it.queue.isNotEmpty() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(false)

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    var askedNotifications by remember { mutableStateOf(false) }
    LaunchedEffect(hasQueue) {
        if (hasQueue && !askedNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Box(Modifier.fillMaxSize()) {
        AuroraBackground()
        CompositionLocalProvider(
            LocalContainer provides container,
            LocalSnackbar provides snackbarHostState,
            LocalSnackbarScope provides appScope,
            LocalNav provides navigator,
            LocalMotion provides motion,
        ) {
            LaunchedEffect(Unit) {
                deepLinks.collect { link ->
                    if (link == null) return@collect
                    try {
                        when (link) {
                            is DeepLink.PlayVideo -> {
                                when (val result = container.repository.next(link.videoId)) {
                                    is Load.Ok -> {
                                        val songs = result.value.items
                                        if (songs.isEmpty()) {
                                            snackbarHostState.showSnackbar("No playable track found for that link.")
                                        } else {
                                            val index = songs.indexOfFirst { it.videoId == link.videoId }.coerceAtLeast(0)
                                            playAndOpen(container, navigator, songs, index, sourceName = "Shared link")
                                        }
                                    }
                                    is Load.Err -> snackbarHostState.showSnackbar(result.message)
                                }
                            }
                            is DeepLink.OpenPlaylist -> {
                                val id = if (link.browseId.startsWith("VL")) link.browseId else "VL${link.browseId}"
                                navigator.openPlaylist(id)
                            }
                            is DeepLink.Search -> navigator.openSearch(link.query)
                        }
                    } finally {
                        onDeepLinkConsumed()
                    }
                }
            }

            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (showBottomBar) {
                        SivBottomBar(currentRoute = topRoute) { route -> navigator.openTopLevel(route) }
                    }
                },
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { inner ->
                NavHost(
                    navController = navController,
                    startDestination = "home",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(inner)
                        .then(if (showBottomBar) Modifier else Modifier.navigationBarsPadding()),
                    enterTransition = {
                        if (targetState.destination.route == "player") {
                            sivNowPlayingEnter(motion).targetContentEnter
                        } else {
                            sivNavTransition(true, motion).targetContentEnter
                        }
                    },
                    exitTransition = {
                        if (targetState.destination.route == "player") {
                            sivNowPlayingEnter(motion).initialContentExit
                        } else {
                            sivNavTransition(true, motion).initialContentExit
                        }
                    },
                    popEnterTransition = {
                        if (initialState.destination.route == "player") {
                            sivNowPlayingExit(motion).targetContentEnter
                        } else {
                            sivNavTransition(false, motion).targetContentEnter
                        }
                    },
                    popExitTransition = {
                        if (initialState.destination.route == "player") {
                            sivNowPlayingExit(motion).initialContentExit
                        } else {
                            sivNavTransition(false, motion).initialContentExit
                        }
                    },
                ) {
                    composable("home") {
                        HomeScreen()
                    }
                    composable(
                        route = "search?q={q}",
                        arguments = listOf(navArgument("q") { type = NavType.StringType; defaultValue = "" }),
                    ) { entry ->
                        SearchScreen(initialQuery = entry.arguments?.getString("q").orEmpty())
                    }
                    composable("library") {
                        LibraryScreen()
                    }
                    composable(
                        route = "album/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { entry ->
                        AlbumScreen(browseId = entry.arguments?.getString("id").orEmpty())
                    }
                    composable(
                        route = "artist/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { entry ->
                        ArtistScreen(browseId = entry.arguments?.getString("id").orEmpty())
                    }
                    composable(
                        route = "playlist/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { entry ->
                        PlaylistScreen(browseId = entry.arguments?.getString("id").orEmpty())
                    }
                    composable(
                        route = "localPlaylist/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.StringType }),
                    ) { entry ->
                        LocalPlaylistScreen(playlistId = entry.arguments?.getString("id").orEmpty())
                    }
                    composable(
                        route = "mood/{title}?params={params}",
                        arguments = listOf(
                            navArgument("title") { type = NavType.StringType },
                            navArgument("params") { type = NavType.StringType; defaultValue = "" },
                        ),
                    ) { entry ->
                        MoodScreen(
                            title = entry.arguments?.getString("title").orEmpty(),
                            params = entry.arguments?.getString("params").orEmpty(),
                        )
                    }
                    composable("player") { PlayerScreen() }
                    composable("queue") { QueueScreen() }
                    composable("lyrics") { LyricsScreen() }
                    composable("equalizer") { EqualizerScreen() }
                    composable("downloads") { DownloadsScreen() }
                    composable("history") { HistoryScreen() }
                    composable("settings") { SettingsScreen() }
                    composable("local") { LocalFilesScreen() }
                    composable("stats") { StatsScreen() }
                    composable(
                        route = "wrapped?year={year}",
                        arguments = listOf(navArgument("year") { type = NavType.IntType; defaultValue = -1 }),
                    ) { entry ->
                        WrappedScreen(year = entry.arguments?.getInt("year") ?: -1)
                    }
                    composable("import") { ImportScreen() }
                    composable("listenTogether") { ListenTogetherScreen() }
                    composable(
                        route = "smart/{key}",
                        arguments = listOf(navArgument("key") { type = NavType.StringType }),
                    ) { entry ->
                        SmartMixScreen(key = entry.arguments?.getString("key").orEmpty())
                    }
                    composable(
                        route = "smartEditor?id={id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType; defaultValue = -1L }),
                    ) { entry ->
                        SmartEditorScreen(editId = entry.arguments?.getLong("id") ?: -1L)
                    }
                }
            }
        }
    }
}
