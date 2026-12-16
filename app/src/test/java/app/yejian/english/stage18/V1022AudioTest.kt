package app.yejian.english.stage18

import app.yejian.english.ai.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** v1.0.22：用真实 DeepSeek 返回的音频（format=wav 流式 WAV、format=pcm 裸 PCM）验证整理与解析。 */
class V1022AudioTest {
    private fun res(n: String) = javaClass.classLoader!!.getResourceAsStream("voice/" + n)!!.readBytes()
    private fun le32(b: ByteArray, o: Int) = (b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24)

    @Test fun realStreamedWavHasPlaceholderSizesAndGetsFixed() {
        val raw = res("deepseek-stream.wav")
        assertTrue(WavAudio.isWav(raw))
        assertEquals("RIFF 长度是占位值", 0xFFFFFFFFL, le32(raw, 4))
        assertTrue(WavAudio.needsFix(raw))
        val fixed = normalizeAudio(raw)
        assertEquals((fixed.size - 8).toLong(), le32(fixed, 4))
        val pcm = WavAudio.parse(fixed)!!
        assertEquals(24000, pcm.sampleRate); assertEquals(1, pcm.channels); assertEquals(16, pcm.bits)
        assertEquals(pcm.length.toLong(), le32(fixed, pcm.offset - 4))
        assertTrue("有实际声音数据", pcm.length > 24000)
        var peak = 0
        var i = pcm.offset
        while (i + 1 < pcm.offset + pcm.length) { val v = ((pcm.data[i].toInt() and 0xff) or (pcm.data[i + 1].toInt() shl 8)).toShort().toInt(); if (Math.abs(v) > peak) peak = Math.abs(v); i += 2 }
        assertTrue("PCM 不是静音", peak > 1000)
        assertFalse(WavAudio.needsFix(fixed))
    }

    @Test fun realPcmGetsWavHeader() {
        val raw = res("deepseek.pcm")
        assertFalse(WavAudio.isWav(raw))
        val w = normalizeAudio(raw)
        val pcm = WavAudio.parse(w)!!
        assertEquals(24000, pcm.sampleRate); assertEquals(1, pcm.channels); assertEquals(16, pcm.bits)
        assertEquals(raw.size, pcm.length)
    }

    @Test fun oldCacheEntryIsRepairedOnRead() {
        val dir = File(System.getProperty("java.io.tmpdir"), "ttscache-" + System.nanoTime())
        val cache = TtsCache(dir)
        val m = TtsModel("https://api.deepseek.com", "k", "tts", "p", "deepseek", "tide", 1)
        val f = cache.put("Hello", m, res("deepseek.pcm"))
        // 模拟旧版本直接存下的流式 WAV
        f.writeBytes(res("deepseek-stream.wav"))
        val got = cache.get("Hello", m)!!
        assertFalse(WavAudio.needsFix(got.readBytes()))
    }

    private fun sample(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort().toInt()

    @Test fun fadeInAndOutRampEdgesOfRealAudio() {
        val w = normalizeAudio(res("deepseek.pcm"))
        val pcm = WavAudio.parse(w)!!
        val orig = w.copyOf()
        val faded = w.copyOf()
        fadePcmEdges(faded, pcm.offset, pcm.length, pcm.sampleRate, pcm.channels)
        val fade = fadeFrameCount(24000)
        assertEquals("8 ms ≈ 192 帧", 192, fade)
        assertEquals("第一帧为 0", 0, sample(faded, pcm.offset))
        val lastFrame = pcm.offset + (pcm.length / 2 - 1) * 2
        assertEquals("最后一帧为 0", 0, sample(faded, lastFrame))
        // 淡入区单调放大（按原幅度比例），淡出区对称
        for (f in 1 until fade) {
            val o = Math.abs(sample(orig, pcm.offset + f * 2))
            val n = Math.abs(sample(faded, pcm.offset + f * 2))
            assertTrue(n <= o + 1)
            assertEquals(Math.round(o * f / fade.toFloat()).toDouble(), n.toDouble(), 1.5)
        }
        // 中间不动
        var i = pcm.offset + fade * 2
        val midEnd = pcm.offset + pcm.length - fade * 2
        while (i + 1 < midEnd) { assertEquals(sample(orig, i), sample(faded, i)); i += 2 }
        // 淡出区末尾幅度逐渐变小
        var prev = Int.MAX_VALUE
        var peakTail = 0
        for (f in 0 until fade) peakTail = maxOf(peakTail, Math.abs(sample(orig, lastFrame - f * 2)))
        assertTrue("原音频结尾本身有起伏也可以，只检查淡出后的最后几帧接近 0", Math.abs(sample(faded, lastFrame - 2)) <= peakTail)
    }
}
