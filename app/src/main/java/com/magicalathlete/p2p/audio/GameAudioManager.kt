package com.magicalathlete.p2p.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

enum class GameSound { DICE_ROLL, DICE_RESULT, RUNNER_STEP, RUNNER_FINISH, SPECIAL_POWER, GAME_START }

/**
 * Centralized low-latency effects player. Original placeholder WAV effects are
 * synthesized locally so the app does not depend on copyrighted game audio.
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
            val file = File(appContext.cacheDir, "audio_effects/${sound.name.lowercase()}.wav")
            if (writePlaceholderWav(file, sound)) {
                sounds[sound] = soundPool.load(file.absolutePath, 1)
            }
        }
    }

    fun isEnabled(): Boolean = preferences.getBoolean("enabled", true)
    fun setEnabled(enabled: Boolean) { preferences.edit().putBoolean("enabled", enabled).apply() }
    fun getDiceVolume(): Float = preferences.getFloat("dice_volume", 0.75f)
    fun setDiceVolume(value: Float) { preferences.edit().putFloat("dice_volume", value.coerceIn(0f, 1f)).apply() }
    fun getMovementVolume(): Float = preferences.getFloat("movement_volume", 0.65f)
    fun setMovementVolume(value: Float) { preferences.edit().putFloat("movement_volume", value.coerceIn(0f, 1f)).apply() }

    fun play(sound: GameSound) {
        if (released || !isEnabled()) return
        val sampleId = sounds[sound] ?: return
        val ready = synchronized(loaded) { sampleId in loaded }
        if (!ready) return
        val volume = when (sound) {
            GameSound.DICE_ROLL, GameSound.DICE_RESULT -> getDiceVolume()
            GameSound.RUNNER_STEP, GameSound.RUNNER_FINISH -> getMovementVolume()
            GameSound.SPECIAL_POWER, GameSound.GAME_START -> maxOf(getDiceVolume(), getMovementVolume())
        }
        if (volume > 0f) soundPool.play(sampleId, volume, volume, 1, 0, 1f)
    }

    fun release() {
        if (!released) {
            released = true
            soundPool.release()
            sounds.clear()
            synchronized(loaded) { loaded.clear() }
        }
    }

    private fun writePlaceholderWav(file: File, sound: GameSound): Boolean = runCatching {
        file.parentFile?.mkdirs()
        if (file.exists() && file.length() > 44) return@runCatching true
        val sampleRate = 22050
        val durationMs = when (sound) {
            GameSound.RUNNER_STEP -> 75
            GameSound.DICE_ROLL -> 180
            GameSound.DICE_RESULT -> 240
            GameSound.RUNNER_FINISH -> 520
            GameSound.SPECIAL_POWER -> 360
            GameSound.GAME_START -> 480
        }
        val count = sampleRate * durationMs / 1000
        val samples = ByteArray(count * 2)
        val baseFrequency = when (sound) {
            GameSound.DICE_ROLL -> 420.0
            GameSound.DICE_RESULT -> 880.0
            GameSound.RUNNER_STEP -> 150.0
            GameSound.RUNNER_FINISH -> 660.0
            GameSound.SPECIAL_POWER -> 520.0
            GameSound.GAME_START -> 740.0
        }
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val progress = i.toDouble() / count
            val envelope = when (sound) {
                GameSound.RUNNER_STEP -> (1.0 - progress) * (1.0 - progress)
                GameSound.DICE_ROLL -> 0.35 + 0.65 * (1.0 - progress)
                else -> minOf(1.0, progress * 12.0, (1.0 - progress) * 10.0)
            }
            val frequency = when (sound) {
                GameSound.DICE_ROLL -> baseFrequency + 420.0 * progress
                GameSound.RUNNER_FINISH, GameSound.GAME_START -> baseFrequency * (1.0 + progress * 0.35)
                else -> baseFrequency
            }
            val wave = sin(2.0 * PI * frequency * t) * envelope * 0.42
            val value = (wave * Short.MAX_VALUE).toInt().toShort().toInt()
            samples[i * 2] = (value and 0xff).toByte()
            samples[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        val dataSize = samples.size
        FileOutputStream(file).use { out ->
            fun writeInt(value: Int) {
                out.write(value and 0xff); out.write((value shr 8) and 0xff)
                out.write((value shr 16) and 0xff); out.write((value shr 24) and 0xff)
            }
            fun writeShort(value: Int) {
                out.write(value and 0xff); out.write((value shr 8) and 0xff)
            }
            out.write("RIFF".toByteArray()); writeInt(36 + dataSize); out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray()); writeInt(16); writeShort(1); writeShort(1)
            writeInt(sampleRate); writeInt(sampleRate * 2); writeShort(2); writeShort(16)
            out.write("data".toByteArray()); writeInt(dataSize); out.write(samples)
        }
        true
    }.getOrDefault(false)
}
