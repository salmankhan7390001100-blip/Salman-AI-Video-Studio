package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.LayoutInflater
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import java.io.File

/**
 * TextureView-backed Media3 PlayerView wrapper that replaces legacy SurfaceView-based VideoView
 * instances so Compose clipping, scrolling, and dialog dismissal do not free dequeued buffers
 * while a media decoder is still attached.
 */
@SuppressLint("InflateParams")
@OptIn(UnstableApi::class)
@Composable
fun SurfaceSafeVideoPlayer(
    file: File,
    modifier: Modifier = Modifier,
    isLooping: Boolean = true,
    autoPlay: Boolean = true
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val filePath = file.absolutePath

    val exoPlayer = remember(context.applicationContext) {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context.applicationContext)
            .setAudioAttributes(attrs, true)
            .build()
    }

    LaunchedEffect(exoPlayer, filePath, isLooping, autoPlay) {
        exoPlayer.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        val mediaItem = MediaItem.fromUri(Uri.fromFile(File(filePath)))
        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.playWhenReady = autoPlay
        exoPlayer.prepare()
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val playerListener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Keep playback failures non-fatal inside inline preview surfaces.
            }
        }
        exoPlayer.addListener(playerListener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                runCatching { exoPlayer.pause() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(playerListener)
            runCatching {
                exoPlayer.playWhenReady = false
                exoPlayer.stop()
                exoPlayer.clearVideoSurface()
            }
            exoPlayer.release()
        }
    }

    AndroidView(
        factory = { ctx ->
            val inflated = LayoutInflater.from(ctx)
                .inflate(R.layout.view_texture_player, null) as PlayerView
            inflated.apply {
                useController = true
                controllerShowTimeoutMs = 2500
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setKeepContentOnPlayerReset(false)
                setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                setBackgroundColor(AndroidColor.TRANSPARENT)
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                player = exoPlayer
            }
        },
        update = { pv ->
            if (pv.player !== exoPlayer) {
                pv.player = exoPlayer
            }
        },
        onRelease = { pv ->
            runCatching {
                val current = pv.player
                if (current != null) {
                    current.pause()
                    (pv.videoSurfaceView as? TextureView)?.let { tv ->
                        current.clearVideoTextureView(tv)
                    }
                    current.clearVideoSurface()
                }
                pv.player = null
            }
        },
        modifier = modifier
    )
}
