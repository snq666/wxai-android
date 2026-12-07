package com.wxgate.app

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** 通知栏两个按钮：暂停/开启、看一眼屏幕。 */
class ActionReceiver : BroadcastReceiver() {

    companion object {
        const val TOGGLE = "com.wxgate.app.action.TOGGLE"
        const val DUMP = "com.wxgate.app.action.DUMP"
        const val RESET = "com.wxgate.app.action.RESET"
        const val CLICK = "com.wxgate.app.action.CLICK"
        const val FORCE = "com.wxgate.app.action.FORCE"
        const val DEBUG = "com.wxgate.app.action.DEBUG"
        const val ASK = "com.wxgate.app.action.ASK"
        const val PAIR = "com.wxgate.app.action.PAIR"
        const val CONNECT = "com.wxgate.app.action.CONNECT"
        const val SH = "com.wxgate.app.action.SH"
        const val SCAN = "com.wxgate.app.action.SCAN"
        const val CODE = "com.wxgate.app.action.CODE"
        const val PROMPT = "com.wxgate.app.action.PROMPT"
        const val A11YDUMP = "com.wxgate.app.action.A11YDUMP"
        const val EVOLVE = "com.wxgate.app.action.EVOLVE"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED -> {
                // 装完新版本 / 开机：开关是开的就把引擎拉起来，不用非得打开 App
                val p = Prefs.of(ctx)
                if (p.enabled) {
                    Log2.add("ui", "系统事件 ${intent.action}，拉起引擎")
                    RunnerService.start(ctx)
                }
            }
            TOGGLE -> {
                val p = Prefs.of(ctx)
                p.enabled = !p.enabled
                Log2.add("ui", if (p.enabled) "已开启自动回复" else "已暂停")
                if (p.enabled) RunnerService.start(ctx) else RunnerService.stop(ctx)
                Notif.update(ctx)
            }
            DUMP -> {
                val app = ctx.applicationContext
                Thread {
                    val msg = RunnerService.lookOnce(app)
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
            RESET -> {
                // 调试用：忘掉「这条已经回过了」，让它对最后一条再回一次
                val p = Prefs.of(ctx)
                p.lastKey = ""
                p.lastKeyAt = 0L
                Log2.add("ui", "已重置判重，下一条会重新回")
                Toast.makeText(ctx, "已重置判重", Toast.LENGTH_SHORT).show()
            }
            CLICK -> {
                // 调试用：用无障碍按文字点掉系统弹窗（微信自己的树是空的，但系统弹窗能读）
                val t = intent.getStringExtra("t") ?: ""
                val ok = WxAccessibilityService.instance?.clickByText(t) ?: false
                Log2.add("ui", "点「$t」" + if (ok) "成功" else "失败")
            }
            ASK -> {
                // 调试用：假装对方说了这句话，走正常接口 + 打字流程
                if (!RunnerService.running) RunnerService.start(ctx)
                RunnerService.debugAsk = intent.getStringExtra("t") ?: "在吗"
                RunnerService.forceNext = true
                RunnerService.wake()
                Log2.add("ui", "模拟对方：${RunnerService.debugAsk}")
            }
            DEBUG -> {
                if (!RunnerService.running) RunnerService.start(ctx)
                // 调试用：直接把一段固定的话打进输入框发出去，用来验证「等键盘 → 粘贴 → 停顿 → 发送」
                val t = intent.getStringExtra("t") ?: "测试消息"
                RunnerService.debugText = t
                RunnerService.forceNext = true
                RunnerService.wake()
                Log2.add("ui", "测试发送：$t")
            }
            FORCE -> {
                if (!RunnerService.running) RunnerService.start(ctx)
                // 调试用：无视「最后一条是我发的」，强制对当前会话再回一次
                RunnerService.forceNext = true
                RunnerService.wake()
                Log2.add("ui", "下一条强制回复")
                Toast.makeText(ctx, "下一条强制回复", Toast.LENGTH_SHORT).show()
            }
            A11YDUMP -> {
                // 调试用：把无障碍看到的「设置」窗口文字写到 files/a11y_dump.txt
                val svc = WxAccessibilityService.instance
                val txt = if (svc == null) "no service" else svc.settingsTexts().joinToString("\n")
                ctx.openFileOutput("a11y_dump.txt", Context.MODE_PRIVATE).use {
                    it.write(txt.toByteArray())
                }
                Log2.add("pw", "a11y 窗口文字 ${txt.length} 字")
            }
            EVOLVE -> {
                // 调试用：拿 transcript 立刻跑一次关系/心情整理
                val p = Prefs.of(ctx)
                val lines = p.transcript.lines().filter { it.length > 2 && (it.startsWith("u|") || it.startsWith("a|")) }
                val msgs = lines.map { val r = if (it.startsWith("a|")) "assistant" else "user"; ApiClient.Msg(r, it.substring(2)) }
                Thread {
                    val ok = Evolve.refresh(p, msgs, force = true)
                    Log2.add("ev", "手动整理 " + if (ok) "成功" else "失败")
                }.start()
            }
            PROMPT -> {
                // 调试用：直接弹出「填配对码」的通知，验证通知栏能不能原地输入
                Notif.pairPrompt(ctx)
                Log2.add("adb", "已弹出配对通知")
            }
            CODE -> {
                // 通知栏里就地输入的 6 位配对码（手机上的配对窗口还开着）
                val raw = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(Notif.CODE_KEY)
                    ?.toString()
                    ?: intent.getStringExtra(Notif.CODE_KEY)
                    ?: intent.getStringExtra("android.remoteinput.resultsData.${Notif.CODE_KEY}")
                val code = raw.orEmpty().filter { it.isDigit() }.take(6)
                Log2.add("adb", "通知收到码：${if (code.isEmpty()) "(空) raw=$raw" else code}")
                val app = ctx.applicationContext
                if (code.length != 6) {
                    Toast.makeText(ctx, "配对码要 6 位数字", Toast.LENGTH_SHORT).show()
                    return
                }
                Thread {
                    val ok = Pairer.pairAndConnect(app, code)
                    Log2.add("adb", "通知配对结果 $ok · " + Shell.describe())
                    if (ok) Notif.pairPromptDone(app)
                }.start()
            }
            PAIR -> {
                // 调试用：am broadcast -a com.wxgate.app.action.PAIR --es host 192.168.x.x --ei pport 41234 --es code 123456
                val h = intent.getStringExtra("host") ?: ""
                val pp = intent.getIntExtra("pport", 0)
                val code = intent.getStringExtra("code") ?: ""
                val app = ctx.applicationContext
                Thread {
                    val ok = Shell.pair(app, h, pp, code)
                    Log2.add("ui", "配对结果 $ok · " + Shell.describe())
                }.start()
            }
            CONNECT -> {
                // 调试用：am broadcast -a com.wxgate.app.action.CONNECT --es host 192.168.x.x --ei port 43210
                val h = intent.getStringExtra("host") ?: ""
                val pt = intent.getIntExtra("port", 0)
                val app = ctx.applicationContext
                Thread {
                    val p = Prefs.of(app)
                    val ok = Shell.connect(app, h, pt)
                    if (ok) {
                        p.adbHost = h
                        p.adbPort = pt
                    }
                    Log2.add("ui", "连接结果 $ok · " + Shell.describe())
                }.start()
            }
            SH -> {
                // 调试用：经自建 adb 通道跑一条命令
                val cmd = intent.getStringExtra("c") ?: "id"
                val app = ctx.applicationContext
                Thread {
                    val out = Shell.run(cmd, 30_000)
                    Log2.add("ui", "sh($cmd) => " + out.text.take(300))
                }.start()
            }
            SCAN -> {
                // 调试用：把当前屏幕 OCR 出的标题和气泡原样写进 files/last_scan.txt，方便用 adb 取回核对
                val app = ctx.applicationContext
                Thread {
                    val png = ScreenChat.capture()
                    val bmp = png?.let { ScreenChat.decode(it) }
                    val chat = bmp?.let { ScreenChat.read(it) }
                    val sb = StringBuilder()
                    if (chat == null) {
                        sb.append("read failed png=").append(png?.size ?: 0)
                    } else {
                        sb.append("title=").append(chat.title).append('\n')
                        for (b in chat.bubbles) sb.append(if (b.mine) "我: " else "对方: ").append(b.text).append(" @").append(b.top).append('\n')
                        sb.append("lastOther=").append(chat.lastOther?.text ?: "-").append('\n')
                        sb.append("lastMine=").append(chat.lastMine?.text ?: "-").append('\n')
                    }
                    app.openFileOutput("last_scan.txt", Context.MODE_PRIVATE).use {
                        it.write(sb.toString().toByteArray())
                    }
                    Log2.add("ui", "扫描已写入 last_scan.txt（${sb.length} 字）")
                }.start()
            }
        }
    }
}