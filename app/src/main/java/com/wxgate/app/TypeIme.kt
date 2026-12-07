package com.wxgate.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView

/**
 * 一个只有「交字」功能的输入法。
 *
 * 为什么需要它：Android 上想让微信的输入框出现「一个一个字打进去」的效果，
 * 只能由输入法调用 InputConnection.commitText() —— 那才是真正的输入事件。
 * 剪贴板粘贴虽然快，但对面看不到「对方正在输入…」的过程。
 *
 * 用法：系统把当前输入法临时切到本服务 → 收到广播（Base64 的正文）
 * → 逐字 commitText → 发完再切回用户原来的输入法。
 */
class TypeIme : InputMethodService() {

    companion object {
        const val ACTION_TYPE = "com.wxgate.app.action.TYPE"
        const val ID = "com.wxgate.app/.TypeIme"

        /** 最近一次提交是否真的把字打下去了（0 = 还没开始，>0 = 已提交的字数）。 */
        @Volatile
        var committed = 0
    }

    private val main = Handler(Looper.getMainLooper())
    private var conn: android.view.inputmethod.InputConnection? = null

    private val recv = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val b64 = intent.getStringExtra("b64") ?: return
            val text = try {
                String(Base64.decode(b64, Base64.NO_WRAP), Charsets.UTF_8)
            } catch (e: Exception) {
                return
            }
            typeOut(text)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val f = IntentFilter(ACTION_TYPE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(recv, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(recv, f)
    }

    override fun onDestroy() {
        try { unregisterReceiver(recv) } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        conn = currentInputConnection
    }

    override fun onFinishInput() {
        conn = null
        super.onFinishInput()
    }

    override fun onCreateInputView(): View {
        val v = TextView(this)
        v.text = "微信 AI 正在替你打字"
        v.textSize = 12f
        v.setPadding(28, 20, 28, 20)
        return v
    }

    private fun typeOut(text: String) {
        committed = 0
        val len = text.length
        // 停顿次数按长度定：短句一口气打完，长句中间歇一两下，最多五下
        val pauses = when {
            len <= 12 -> 0
            else -> (len / 14).coerceIn(1, 5)
        }
        // 停顿点均匀分布，但每个点各自加几十毫秒的随机偏移，免得像节拍器
        val stops = IntArray(pauses) { i -> len * (i + 1) / (pauses + 1) }
        Thread {
            var stop = 0
            for (i in 0 until len) {
                val c = conn ?: break
                val ch = text[i]
                main.post {
                    try {
                        c.commitText(ch.toString(), 1)
                        committed++
                    } catch (_: Exception) {
                    }
                }
                Thread.sleep(42L + (Math.random() * 42).toLong())
                // 到停顿点了：停一下，像在想下一句
                if (stop < stops.size && i + 1 >= stops[stop]) {
                    Thread.sleep(180L + (Math.random() * 240).toLong())
                    stop++
                }
            }
        }.start()
    }
}