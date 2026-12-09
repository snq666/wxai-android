package com.wxgate.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 语音回复：把一句合成的语音「喂」给微信的录音键。
 *
 * 微信语音是按住 MediaRecorder 录 MIC（AudioSource=1，没开回声消除），
 * 所以我们这边：切到语音模式 → 长按住「按住 说话」→ 同时外放 TTS →
 * 松手，微信就会把这一段当成本人说的语音发出去。
 */
object VoiceSender {

    private var cachedMode = false

    fun send(ctx: Context, user: Int, w: Int, h: Int, text: String): Boolean {
        val mp3 = EdgeTts.synth(text)
        if (mp3 == null) {
            Log2.add("[voice] 合成失败，这条改成打字")
            return false
        }
        val f = File(ctx.cacheDir, "reply.mp3")
        try {
            f.writeBytes(mp3)
        } catch (e: Throwable) {
            Log2.add("[voice] 写文件失败：${e.message}")
            return false
        }
        val durMs = durationOf(ctx, f)
        if (durMs <= 0) {
            Log2.add("[voice] 音频读不出来，改成打字")
            return false
        }

        val png = ScreenChat.capture()
        val pill = png?.let { ScreenChat.inputPill(it) }
        if (pill == null) {
            Log2.add("[voice] 没找到输入栏，改成打字")
            return false
        }
        val cx = pill[0]
        val cy = pill[1]

        // 1. 从文字模式切到语音模式（点左下角那个语音图标，键盘会收起来）
        if (!ensureVoiceMode(cx, cy)) {
            Log2.add("[voice] 没切到语音模式，改成打字")
            return false
        }

        // 2. 长按录音键，同时把声音放出来
        val holdMs = durMs + 800L
        val swiper = Thread {
            Shell.run("input swipe $cx $cy $cx $cy $holdMs", holdMs + 8000L)
        }
        swiper.start()
        Thread.sleep(420)
        play(ctx, f, durMs)
        swiper.join(holdMs + 9000)

        // 3. 退回文字模式，免得下一条打字时还停在语音键上
        Thread.sleep(500)
        tapToggle(w, h)
        Thread.sleep(260)
        cachedMode = false
        Log2.add("[voice] 语音已发（${durMs}ms）")
        return true
    }

    /** 判断当前是不是语音模式：点一下输入栏中间，会弹键盘的是文字模式。 */
    private fun ensureVoiceMode(cx: Int, cy: Int): Boolean {
        if (imeShown()) Shell.run("input keyevent 4", 6_000L)
        Thread.sleep(200)
        if (cachedMode) return true

        val pill = rePill() ?: return false
        val iconX = (pill[2] + 40).coerceAtLeast(24)
        for (attempt in 0 until 2) {
            Shell.run("input tap $iconX $cy", 6_000L)
            Thread.sleep(450)
            // 语音模式下点中间不会弹键盘
            Shell.run("input tap $cx $cy", 6_000L)
            Thread.sleep(320)
            if (!imeShown()) {
                cachedMode = true
                return true
            }
            // 还是文字模式，退回原位再来一次
            Shell.run("input keyevent 4", 6_000L)
            Thread.sleep(200)
        }
        return false
    }

    private fun tapToggle(w: Int, h: Int) {
        val pill = rePill() ?: return
        val iconX = (pill[2] + 40).coerceAtLeast(24)
        Shell.run("input tap $iconX ${pill[1]}", 6_000L)
    }

    private fun rePill(): IntArray? = ScreenChat.capture()?.let { ScreenChat.inputPill(it) }

    private fun imeShown(): Boolean =
        Shell.text("dumpsys input_method | grep -m1 mInputShown", 8_000L).contains("true")

    private fun durationOf(ctx: Context, f: File): Int {
        return try {
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.prepare()
            val d = mp.duration
            mp.release()
            d
        } catch (e: Throwable) {
            0
        }
    }

    /**
     * 播放合成音。
     *
     * 不用扬声器：扬声器是朝外放的，旁边的人一定听得见。
     * 这里把声音切到「听筒」通道（MODE_IN_COMMUNICATION + 关扬声器），
     * 声音从手机顶部那个贴着耳朵的小孔出来，一米外基本听不见，
     * 但手机自己的麦克风就在十几厘米外，能收到足够大的信号。
     */
    private fun play(ctx: Context, f: File, durMs: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxCall = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
        val beforeCall = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
        val beforeMode = am.mode
        val beforeSpk = am.isSpeakerphoneOn
        try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = false
            am.setStreamVolume(
                AudioManager.STREAM_VOICE_CALL,
                (maxCall * 0.92f).toInt().coerceAtLeast(1),
                0
            )

            val done = CountDownLatch(1)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            mp.prepare()
            mp.setVolume(1f, 1f)
            mp.setOnCompletionListener { done.countDown() }
            mp.setOnErrorListener { _, _, _ -> done.countDown(); true }
            mp.start()
            done.await(durMs + 3000L, TimeUnit.MILLISECONDS)
            try { mp.stop(); mp.release() } catch (_: Throwable) {}
            Log2.add("[voice] 走听筒播放 ${durMs}ms")
        } catch (e: Throwable) {
            Log2.add("[voice] 播放失败：${e.message}")
        } finally {
            try {
                am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, beforeCall, 0)
                am.isSpeakerphoneOn = beforeSpk
                am.mode = beforeMode
            } catch (_: Throwable) {}
        }
    }
}