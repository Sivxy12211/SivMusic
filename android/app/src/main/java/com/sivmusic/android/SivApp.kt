package com.sivmusic.android

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sivmusic.android.data.db.LibraryStore
import com.sivmusic.android.data.db.SivDatabase
import com.sivmusic.android.data.download.DownloadManager
import com.sivmusic.android.data.innertube.ClientRegistry
import com.sivmusic.android.data.innertube.InnerTube
import com.sivmusic.android.data.live.ListenTogetherClient
import com.sivmusic.android.data.local.LocalMediaStore
import com.sivmusic.android.data.repository.MusicRepository
import com.sivmusic.android.data.settings.SettingsStore
import com.sivmusic.android.playback.EqualizerProcessor
import com.sivmusic.android.playback.PlayerController
import com.sivmusic.android.playback.TrackResolver
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

class SivApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx)
                .components {
                    add(OkHttpNetworkFetcherFactory(callFactory = { container.mediaHttp }))
                }
                .build()
        }
    }
}

/**
 * Manual dependency graph for the single-module app. One OkHttp connection pool backs the API
 * client, media client and WebSocket client; metadata calls get a hard call timeout while streams
 * and sockets are allowed to stay open.
 */
class AppContainer(app: Context) {
    private val context: Context = app.applicationContext

    val settings = SettingsStore(context)

    private val apiHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** No call timeout: long media streams and chunked downloads outlive metadata calls. */
    val mediaHttp: OkHttpClient = apiHttp.newBuilder()
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val listenHttp: OkHttpClient = mediaHttp.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val innerTube = InnerTube(apiHttp, ClientRegistry.fromAssets(context))
    private val database = SivDatabase(context)
    private val store = LibraryStore(database)

    private val downloads = DownloadManager(
        context = context,
        http = mediaHttp,
        innerTube = innerTube,
        store = store,
        highQuality = { settings.current.downloadHighQuality },
        isWifiConnected = { isWifiOrEthernet(context) },
    )
    private val localMedia = LocalMediaStore(context, store)
    val listen = ListenTogetherClient(listenHttp)
    val repository = MusicRepository(innerTube, store, downloads, localMedia, listen)
    val equalizer = EqualizerProcessor()

    private val resolver: TrackResolver = TrackResolver(
        store = store,
        downloads = downloads,
        innerTube = innerTube,
        lowQuality = { settings.current.lowQuality },
        onLoudness = { videoId, db -> controller.onLoudnessResolved(videoId, db) },
    )

    val controller: PlayerController by lazy {
        val dataSourceFactory = TrackResolver.dataSourceFactory(context, mediaHttp, resolver)
        PlayerController(context, repository, settings, listen, equalizer, dataSourceFactory)
    }

    private fun isWifiOrEthernet(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}
