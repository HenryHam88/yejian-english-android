package app.yejian.english.ai

import java.io.File

/**
 * v1.0.22：WAV 处理。DeepSeek /v1/tools/tts 以流式返回 WAV，文件头里的 RIFF / data 长度可能是占位值（0 或 0xFFFFFFFF），
 * 有的播放器会因此拒绝或当作空音频。这里按实际收到的长度重写长度字段；播放时直接取出 16 位 PCM 交给 AudioTrack。
 */
object WavAudio {
    class Pcm(val sampleRate: Int, val channels: Int, val bits: Int, val data: ByteArray, val offset: Int, val length: Int)

    fun isWav(b: ByteArray): Boolean = b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WAVE"
    fun isMp3(b: ByteArray): Boolean = b.size >= 3 && ((b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) ||
        ((b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xE0) == 0xE0))

    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, o: Int): Long = (b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24)
    private fun put32(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte(); b[o + 2] = (v shr 16).toByte(); b[o + 3] = (v shr 24).toByte() }

    /** 解析 fmt 与 data；data 长度是占位值或超出实际长度时，按实际剩余长度算。不是 WAV 或找不到 data 返回 null。 */
    fun parse(b: ByteArray): Pcm? {
        if (!isWav(b)) return null
        var p = 12; var fmt = -1; var channels = 1; var rate = 24000; var bits = 16
        while (p + 8 <= b.size) {
            val id = String(b, p, 4, Charsets.US_ASCII); val size = le32(b, p + 4)
            if (id == "fmt " && p + 8 + 16 <= b.size) { fmt = le16(b, p + 8); channels = le16(b, p + 10); rate = le32(b, p + 12).toInt(); bits = le16(b, p + 22) }
            if (id == "data") {
                val off = p + 8
                val len = if (size == 0L || size >= 0xFFFFFFFFL || off + size > b.size) b.size - off else size.toInt()
                if (fmt < 0) { fmt = 1 }
                return Pcm(rate, channels.coerceAtLeast(1), bits, b, off, len.coerceAtLeast(0)).let { if (fmt == 1 || fmt == 0xFFFE) it else it }
            }
            if (size >= 0xFFFFFFFFL || size < 0) return null
            p += 8 + size.toInt() + (size.toInt() and 1)
        }
        return null
    }

    /** 需要修正：RIFF 长度或 data 长度与实际不符。 */
    fun needsFix(b: ByteArray): Boolean {
        val pcm = parse(b) ?: return false
        if (le32(b, 4) != (b.size - 8).toLong()) return true
        val dataOff = pcm.offset
        return le32(b, dataOff - 4) != pcm.length.toLong()
    }

    /** 返回长度字段正确的 WAV（截到 data 末尾）。不是 WAV 原样返回。 */
    fun normalize(b: ByteArray): ByteArray {
        val pcm = parse(b) ?: return b
        val out = b.copyOf(pcm.offset + pcm.length)
        put32(out, 4, out.size - 8)
        put32(out, pcm.offset - 4, pcm.length)
        return out
    }

    /** 修正磁盘上的缓存文件（旧的坏缓存）；返回可用文件。 */
    fun repairFile(f: File): File {
        runCatching {
            val b = f.readBytes()
            if (isWav(b) && needsFix(b)) { val n = normalize(b); val tmp = File(f.parentFile, f.name + ".fix"); tmp.writeBytes(n); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) } }
        }
        return f
    }
}
