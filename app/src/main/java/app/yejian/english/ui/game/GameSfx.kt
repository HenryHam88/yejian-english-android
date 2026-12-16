package app.yejian.english.ui.game

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * 音效：程序生成的几段短音（不打包音频文件，APK 不变大）。拼对 / 拼错 / 升关 / 通关各一个。
 * 开局前在后台线程生成好（AudioTrack 静态模式），玩的时候只是重放。
 */
class GameSfx {
    enum class Sfx { CORRECT, WRONG, LEVEL, CLEAR }
    private val rate = 22050
    @Volatile private var tracks: Array<AudioTrack?>? = null
    /** v1.0.19：播放放到专用线程（AudioTrack 的 stop / reloadStaticData / play 是同步的系统调用，在主线程上会让卡片卡一下）。 */
    private val thread = android.os.HandlerThread("game-sfx", android.os.Process.THREAD_PRIORITY_AUDIO).apply { start() }
    private val handler = android.os.Handler(thread.looper)
    @Volatile private var released = false

    /** 在音效线程上生成；可以在任何线程调用。 */
    fun prepareAsync() { if (!released) handler.post { prepare() } }
    fun prepare() { if (tracks != null || released) return
        tracks = runCatching { arrayOf<AudioTrack?>(
            track(tones(floatArrayOf(880f, 1320f), 0.07f, 0.35f)),
            track(tones(floatArrayOf(196f), 0.14f, 0.30f, square = true)),
            track(tones(floatArrayOf(660f, 880f, 1100f), 0.07f, 0.30f)),
            track(tones(floatArrayOf(523f, 659f, 784f, 1047f), 0.09f, 0.30f)),
        ) }.getOrNull() }
    /** 只是把播放投递到音效线程，主线程上不做任何 AudioTrack 调用。 */
    fun play(s: Sfx) { if (released) return; handler.post { playNow(s) } }
    private fun playNow(s: Sfx) { val t = tracks?.getOrNull(s.ordinal) ?: return
        runCatching { if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.pause(); t.setPlaybackHeadPosition(0); t.play() }
            .onFailure { runCatching { t.stop(); t.reloadStaticData(); t.play() } } }
    fun release() { if (released) return; released = true
        handler.post { tracks?.forEach { runCatching { it?.release() } }; tracks = null }
        thread.quitSafely() }

    private fun tones(freqs: FloatArray, each: Float, vol: Float, square: Boolean = false): ShortArray {
        val per = (rate * each).toInt(); val out = ShortArray(per * freqs.size)
        freqs.forEachIndexed { k, f -> for (i in 0 until per) { val tt = i.toFloat() / rate
            val env = min(1f, i / (rate * 0.005f)) * (1f - i.toFloat() / per)
            var v = sin(2 * PI * f * tt).toFloat(); if (square) v = if (v >= 0) 0.6f else -0.6f
            out[k * per + i] = (v * env * vol * Short.MAX_VALUE).toInt().toShort() } }
        return out
    }
    private fun track(pcm: ShortArray): AudioTrack {
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(pcm.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        t.write(pcm, 0, pcm.size); return t
    }
}
