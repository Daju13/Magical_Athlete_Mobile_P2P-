package com.magicalathlete.p2p.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

enum class GameSound {
    DICE_ROLL,
    DICE_RESULT,
    RUNNER_STEP,
    RUNNER_FINISH,
    SPECIAL_POWER,
    GAME_START,
    WARP
}

/**
 * Centralized low-latency effects player.
 *
 * Add custom audio files to app/src/main/res/raw/ using these exact names:
 * dice_roll.wav, dice_result.wav, runner_step.wav, runner_finish.wav,
 * special_power.wav, game_start.wav and warp.wav.
 *
 * WAV and OGG are supported by Android. Missing files are skipped, allowing
 * the project to compile before the user adds the audio assets.
 */
class GameAudioManager(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("game_audio", Context.MODE_PRIVATE)
    private val soundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val sounds = mutableMapOf<GameSound, Int>()
    private val loaded = mutableSetOf<Int>()
    private var released = false

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) synchronized(loaded) { loaded.add(sampleId) }
        }

        GameSound.values().forEach { sound ->
            val resourceName = sound.name.lowercase()
            val resourceId = appContext.resources.getIdentifier(
                resourceName,
                "raw",
                appContext.packageName
            )
            if (resourceId != 0) {
                sounds[sound] = soundPool.load(appContext, resourceId, 1)
            }
        }
    }

    fun isEnabled(): Boolean = preferences.getBoolean("enabled", true)

    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("enabled", enabled).apply()
    }

    fun getDiceVolume(): Float = preferences.getFloat("dice_volume", 0.75f)

    fun setDiceVolume(value: Float) {
        preferences.edit().putFloat("dice_volume", value.coerceIn(0f, 1f)).apply()
    }

    fun getMovementVolume(): Float = preferences.getFloat("movement_volume", 0.65f)

    fun setMovementVolume(value: Float) {
        preferences.edit().putFloat("movement_volume", value.coerceIn(0f, 1f)).apply()
    }

    fun getWarpVolume(): Float = preferences.getFloat("warp_volume", 0.70f)

    fun setWarpVolume(value: Float) {
        preferences.edit().putFloat("warp_volume", value.coerceIn(0f, 1f)).apply()
    }

    fun play(sound: GameSound) {
        if (released || !isEnabled()) return
        val sampleId = sounds[sound] ?: return
        val ready = synchronized(loaded) { sampleId in loaded }
        if (!ready) return

        val volume = when (sound) {
            GameSound.DICE_ROLL, GameSound.DICE_RESULT -> getDiceVolume()
            GameSound.RUNNER_STEP, GameSound.RUNNER_FINISH -> getMovementVolume()
            GameSound.WARP -> getWarpVolume()
            GameSound.SPECIAL_POWER, GameSound.GAME_START ->
                maxOf(getDiceVolume(), getMovementVolume())
        }

        if (volume > 0f) {
            soundPool.play(sampleId, volume, volume, 1, 0, 1f)
        }
    }

    fun release() {
        if (!released) {
            released = true
            soundPool.release()
            sounds.clear()
            synchronized(loaded) { loaded.clear() }
        }
    }
}
