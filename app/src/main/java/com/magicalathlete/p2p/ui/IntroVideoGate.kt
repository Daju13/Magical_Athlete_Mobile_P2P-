package com.magicalathlete.p2p.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

object IntroVideoPreferences {
    private const val PREFS_NAME = "magical_athlete_preferences"
    private const val KEY_PLAY_INTRO = "play_intro_video"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PLAY_INTRO, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAY_INTRO, enabled)
            .apply()
    }
}

/**
 * Plays res/raw/intro.mp4 before the app UI.
 *
 * The resource is intentionally optional: if intro.mp4 has not been added yet,
 * the normal app starts immediately without showing a blank screen.
 */
@Composable
fun IntroVideoGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val videoResId = remember(context) {
        context.resources.getIdentifier("intro", "raw", context.packageName)
    }
    val playIntro = remember(context) { IntroVideoPreferences.isEnabled(context) }
    var finished by remember(videoResId) { mutableStateOf(false) }

    if (videoResId == 0 || !playIntro || finished) {
        content()
    } else {
        IntroVideoPlayer(
            videoResId = videoResId,
            onFinished = { finished = true }
        )
    }
}

@Composable
private fun IntroVideoPlayer(
    videoResId: Int,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val player = remember(videoResId) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            volume = 1f
            setMediaItem(
                MediaItem.fromUri("android.resource://${context.packageName}/$videoResId")
            )
        }
    }

    DisposableEffect(activity) {
        val previousOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        (activity as? com.magicalathlete.p2p.MainActivity)?.setIntroImmersiveMode(true)
        onDispose {
            (activity as? com.magicalathlete.p2p.MainActivity)?.setIntroImmersiveMode(false)
            if (previousOrientation != null) {
                activity?.requestedOrientation = previousOrientation
            }
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) onFinished()
            }
        }
        player.addListener(listener)
        player.prepare()
        player.playWhenReady = true
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    val lifecycle = (context as? ComponentActivity)?.lifecycle
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> player.play()
                Lifecycle.Event.ON_STOP -> player.pause()
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(0.dp),
        contentAlignment = Alignment.BottomEnd
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                }
            },
            update = { it.player = player }
        )

        Surface(
            modifier = Modifier.padding(18.dp),
            color = Color.Black.copy(alpha = 0.55f),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
        ) {
            TextButton(onClick = onFinished) {
                Text(
                    text = "PULAR",
                    color = Color.White,
                    fontSize = 13.sp
                )
            }
        }
    }
}
