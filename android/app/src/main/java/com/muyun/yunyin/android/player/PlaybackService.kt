package com.muyun.yunyin.android.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.muyun.yunyin.android.MainActivity
import com.muyun.yunyin.android.data.ServiceLocator

/**
 * 后台播放服务：ExoPlayer + MediaSession。
 *
 * 音频地址由 [SongUrlResolver] 在数据源层解析，因此队列里的每一项都能直接播放，
 * 通知栏 / 锁屏 / 蓝牙耳机的上一首、下一首、进度拖动都由 Media3 统一处理。
 */
class PlaybackService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var resolver: SongUrlResolver? = null

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)

        resolver = SongUrlResolver()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("YunYin-Android/1.0 (ExoPlayer)")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)

        val resolvingFactory = ResolvingDataSource.Factory(httpFactory, resolver!!)
        val mediaSourceFactory = DefaultMediaSourceFactory(resolvingFactory)

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        player = exoPlayer

        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            contentIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        session = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(pendingIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = player
        if (currentPlayer == null || !currentPlayer.playWhenReady || currentPlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        resolver?.clear()
        session?.run {
            player.release()
            release()
        }
        session = null
        player = null
        resolver = null
        super.onDestroy()
    }
}
