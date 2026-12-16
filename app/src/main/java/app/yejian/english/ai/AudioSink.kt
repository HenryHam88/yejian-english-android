package app.yejian.english.ai

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import java.io.File

/** v1.0.22：播放出口。生产用 AndroidAudioSink；测试注入替身，检查送到出口的 PCM 是否有效。 */
interface AudioSink {
    /** 开始播放。成功开始返回 null，否则返回失败原因（中文）。播放结束（或出错）时调用 onDone。 */
    fun play(file: File, speed: Float, onDone: (error: String?) -> Unit): String?
    fun stop()
    /** 当前媒体音量是否为 0（提示用户）。 */
    fun mediaVolumeZero(): Boolean = false
}

/** 给裸 PCM（DeepSeek format=pcm：24 kHz、16 位、单声道）加上正确的 WAV 头。 */
fun pcmToWav(pcm: ByteArray, rate: Int = 24000, channels: Int = 1, bits: Int = 16): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val d = java.io.DataOutputStream(out)
    fun le32(v: Int) { d.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())) }
    fun le16(v: Int) { d.write(byteArrayOf(v.toByte(), (v shr 8).toByte())) }
    d.writeBytes("RIFF"); le32(36 + pcm.size); d.writeBytes("WAVE"); d.writeBytes("fmt "); le32(16); le16(1); le16(channels)
    le32(rate); le32(rate * channels * bits / 8); le16(channels * bits / 8); le16(bits); d.writeBytes("data"); le32(pcm.size); d.write(pcm)
    return out.toByteArray()
}

/** 合成结果整理成可播放的文件内容：WAV 修正长度；裸 PCM 加 WAV 头；mp3 等原样。 */
fun normalizeAudio(bytes: ByteArray): ByteArray = when {
    WavAudio.isWav(bytes) -> WavAudio.normalize(bytes)
    WavAudio.isMp3(bytes) -> bytes
    bytes.size >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp" -> bytes
    bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "OggS" -> bytes
    else -> pcmToWav(bytes) // DeepSeek format=pcm 的裸数据
}

/** v1.0.22：约 8 ms 的线性淡入 / 淡出，避免开头、结尾和中途停止时的咔哒声。就地修改 16 位小端 PCM。 */
const val FADE_MS = 8

fun fadeFrameCount(sampleRate: Int, ms: Int = FADE_MS): Int = (sampleRate * ms / 1000).coerceAtLeast(1)

private fun scaleFrame(b: ByteArray, frameStart: Int, channels: Int, g: Float) {
    for (c in 0 until channels) {
        val i = frameStart + c * 2
        if (i + 1 >= b.size) return
        val v = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort().toInt()
        val o = (v * g).toInt().coerceIn(-32768, 32767)
        b[i] = (o and 0xff).toByte(); b[i + 1] = ((o shr 8) and 0xff).toByte()
    }
}

/** 对 [offset, offset+length) 内的 PCM 做开头淡入、结尾淡出。 */
fun fadePcmEdges(data: ByteArray, offset: Int, length: Int, sampleRate: Int, channels: Int, ms: Int = FADE_MS) {
    val ch = channels.coerceAtLeast(1); val fb = 2 * ch
    val frames = length / fb
    if (frames < 2) return
    val fade = fadeFrameCount(sampleRate, ms).coerceAtMost(frames / 2)
    for (f in 0 until fade) {
        val g = f.toFloat() / fade
        scaleFrame(data, offset + f * fb, ch, g)
        scaleFrame(data, offset + (frames - 1 - f) * fb, ch, g)
    }
}

class AndroidAudioSink(private val ctx: android.content.Context) : AudioSink {
    @Volatile private var track: AudioTrack? = null
    @Volatile private var mp: MediaPlayer? = null
    @Volatile private var writer: Thread? = null
    @Volatile private var stopped = false

    override fun mediaVolumeZero(): Boolean = runCatching {
        val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0
    }.getOrDefault(false)

    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    override fun play(file: File, speed: Float, onDone: (String?) -> Unit): String? {
        stop(); stopped = false
        val bytes = runCatching { file.readBytes() }.getOrElse { return "读不到语音文件" }
        if (bytes.isEmpty()) return "语音文件是空的"
        val pcm = if (WavAudio.isWav(bytes)) WavAudio.parse(bytes) else null
        return if (pcm != null && pcm.bits == 16) playPcm(pcm, speed, onDone) else playMedia(file, speed, onDone)
    }

    private fun playPcm(pcm: WavAudio.Pcm, speed: Float, onDone: (String?) -> Unit): String? {
        if (pcm.length < 2) return "语音数据是空的"
        // 淡入淡出：复制一份再改，不动缓存文件读出的原始数据
        val audio = pcm.data.copyOf()
        fadePcmEdges(audio, pcm.offset, pcm.length, pcm.sampleRate, pcm.channels)
        val mask = if (pcm.channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(pcm.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val t = try {
            AudioTrack.Builder().setAudioAttributes(attrs)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(pcm.sampleRate).setChannelMask(mask).build())
                .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        } catch (e: Throwable) { return "打不开音频输出（" + (e.message ?: e.javaClass.simpleName) + "）" }
        if (t.state != AudioTrack.STATE_INITIALIZED) { runCatching { t.release() }; return "音频输出初始化失败" }
        if (speed != 1f) runCatching { t.playbackParams = t.playbackParams.setSpeed(speed.coerceIn(0.5f, 2f)) }
        try { t.play() } catch (e: Throwable) { runCatching { t.release() }; return "播放失败（" + (e.message ?: "") + "）" }
        track = t
        val frames = pcm.length / (2 * pcm.channels)
        writer = Thread {
            var off = pcm.offset; val end = pcm.offset + pcm.length
            try {
                while (off < end && !stopped) {
                    val n = t.write(audio, off, minOf(min, end - off))
                    if (n <= 0) break
                    off += n
                }
                // 等缓冲区里的数据播完
                val deadline = System.currentTimeMillis() + 60_000
                while (!stopped && t.playState == AudioTrack.PLAYSTATE_PLAYING && t.playbackHeadPosition < frames && System.currentTimeMillis() < deadline) Thread.sleep(20)
            } catch (e: Throwable) { /* 停止时写入会中断 */ }
            val finished = !stopped
            if (track === t) track = null
            runCatching { t.pause(); t.flush(); t.release() }
            if (finished) onDone(null)
        }.also { it.start() }
        return null
    }

    private fun playMedia(file: File, speed: Float, onDone: (String?) -> Unit): String? {
        val p = try { MediaPlayer() } catch (e: Throwable) { return "打不开播放器" }
        return try {
            p.setAudioAttributes(attrs)
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { onDone(null); runCatching { it.release() }; if (mp === it) mp = null }
            p.setOnErrorListener { _, what, extra -> onDone("播放出错（" + what + "/" + extra + "）"); true }
            p.prepare()
            if (speed != 1f) runCatching { p.playbackParams = p.playbackParams.setSpeed(speed.coerceIn(0.5f, 2f)) }
            runCatching { p.setVolume(0f, 0f) }
            p.start(); mp = p
            Thread { for (k in 1..4) { try { Thread.sleep(2) } catch (e: InterruptedException) { break }; if (stopped || mp !== p) break; runCatching { p.setVolume(k / 4f, k / 4f) } } }.start()
            null
        } catch (e: Exception) { runCatching { p.release() }; "播放器无法播放这段语音（" + (e.message ?: e.javaClass.simpleName) + "）" }
    }

    /** 停止前把音量在约 8 ms 内降到 0，再暂停清空，避免中途截断的咔哒声。 */
    private fun fadeOutVolume(set: (Float) -> Unit) {
        for (k in 3 downTo 0) { runCatching { set(k / 4f) }; try { Thread.sleep(2) } catch (e: InterruptedException) { break } }
    }

    override fun stop() {
        stopped = true
        track?.let { t -> fadeOutVolume { v -> t.setVolume(v) }; runCatching { t.pause(); t.flush() } }
        runCatching { writer?.join(300) }; writer = null
        mp?.let { p -> fadeOutVolume { v -> p.setVolume(v, v) }; runCatching { p.stop() }; runCatching { p.release() } }; mp = null
    }
}
