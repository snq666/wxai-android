package com.wxgate.app

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 自己连手机的 adbd，以 shell 身份干活 —— 不再依赖 Shizuku。
 *
 * 为什么要 shell：微信 8.x 把自己的界面从无障碍树里摘干净了（实测整页只有一个 0×0 的空节点），
 * 无障碍的手势注入又只在本用户空间里有效（实测点分身微信没反应）。
 * 只剩下「截屏 + 按坐标点 + 输入法打字」，这三件事都要 shell 身份。
 *
 * 连接流程：开发者选项 → 无线调试 →「使用配对码配对设备」拿 6 位码 → 本 App 里填端口+码配对
 * → 再用无线调试页上的 IP:端口连接。
 */
object Shell {

    @Volatile
    var state: String = "未连接"
        internal set

    @Volatile
    private var mgr: Mgr? = null

    @Volatile
    var host: String = ""
        internal set

    @Volatile
    var port: Int = 0
        internal set

    @Volatile
    private var live: Boolean = false

    /* 只读一个布尔值：界面层（HomeFragment/SettingsFragment）每帧都会问一次，
       绝对不能在这里碰 socket —— libadb 的 isConnected 会走到连接对象里，
       主线程被它卡住就会被系统当成 ANR/无响应，表现就是「点开一片白」。 */
    fun connected(): Boolean = live

    /** 兼容旧调用：以前问的是「Shizuku 授权了吗」，现在问「adb 连上了吗」。 */
    fun granted(): Boolean = connected()

    fun available(): Boolean = connected()

    fun describe(): String = "connected=${connected()} host=$host port=$port state=$state"

    private class Mgr : AbsAdbConnectionManager() {
        var pk: PrivateKey? = null
        var cert: Certificate? = null
        var name: String = "wxgate"

        override fun getPrivateKey(): PrivateKey = pk!!
        override fun getCertificate(): Certificate = cert!!
        override fun getDeviceName(): String = name
    }

    /** RSA 私钥 + 自签证书，第一次用时生成并留在 filesDir/adb 里。 */
    private fun loadOrCreateKeys(ctx: Context): Pair<PrivateKey, Certificate> {
        val dir = File(ctx.filesDir, "adb").apply { mkdirs() }
        val keyFile = File(dir, "adbkey.pk8")
        val certFile = File(dir, "adbcert.der")
        if (keyFile.exists() && certFile.exists()) {
            try {
                val pk = KeyFactory.getInstance("RSA")
                    .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(certFile.inputStream())
                return pk to cert
            } catch (e: Throwable) {
                Log2.add("[adb] 旧密钥坏了，重新生成：" + e.message)
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val kp = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=wxgate")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now - 86400000L),
            Date(now + 3650L * 86400000L),
            subject,
            kp.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        keyFile.writeBytes(kp.private.encoded)
        certFile.writeBytes(cert.encoded)
        Log2.add("[adb] 已生成新的调试密钥")
        return kp.private to cert
    }

    private fun manager(ctx: Context): Mgr {
        mgr?.let { return it }
        val (pk, cert) = loadOrCreateKeys(ctx)
        val m = Mgr()
        m.pk = pk
        m.cert = cert
        m.name = (Build.MODEL ?: "wxgate").replace(' ', '-')
        m.setTimeout(25, TimeUnit.SECONDS)
        mgr = m
        return m
    }

    /** 配对：pairingPort 是「使用配对码配对设备」弹窗里那个端口，code 是 6 位码。 */
    fun pair(ctx: Context, host: String, pairingPort: Int, code: String): Boolean {
        return try {
            Log2.add("[adb] 开始配对 $host:$pairingPort")
            state = "配对中…"
            val m = manager(ctx)
            val ok = m.pair(host, pairingPort, code.trim())
            if (ok) {
                state = "已配对，接着连接"
                Log2.add("[adb] 配对成功")
            } else {
                state = "配对失败：手机没接受"
                Log2.add("[adb] 配对返回 false")
            }
            ok
        } catch (e: Throwable) {
            Log2.add("[adb] 配对失败：${e.javaClass.simpleName} ${e.message}")
            state = "配对失败：" + (e.message ?: e.javaClass.simpleName)
            false
        }
    }

    /** 连接调试端口（「无线调试」页上显示的 IP:端口）。第一次连手机可能弹「允许调试」。 */
    fun connect(ctx: Context, host: String, port: Int): Boolean {
        if (live && this.host == host && this.port == port) {
            state = "已连接 $host:$port"
            return true
        }
        return try {
            Log2.add("[adb] 连接 $host:$port")
            state = "连接中…"
            val m = manager(ctx)
            val ok = m.connect(host, port)
            if (ok) {
                this.host = host
                this.port = port
                live = true
                state = "已连接 $host:$port"
                Log2.add("[adb] 已连接 $host:$port")
                runCatching { Prefs.of(ctx).paired = true }
            } else {
                live = false
                state = "连接失败：手机没允许"
                Log2.add("[adb] connect 返回 false")
            }
            ok
        } catch (e: Throwable) {
            live = false
            Log2.add("[adb] 连接失败：${e.javaClass.simpleName} ${e.message}")
            state = "连接失败：" + (e.message ?: e.javaClass.simpleName)
            false
        }
    }

    fun disconnect() {
        try {
            mgr?.disconnect()
        } catch (_: Throwable) {
        }
        live = false
        state = "已断开"
    }

    /** 掉线后用上次记住的地址自动重连（Wi-Fi 变化/进程重启/手机重连都走这条）。 */
    fun ensureConnected(ctx: Context): Boolean {
        if (connected()) return true
        val p = Prefs.of(ctx)
        if (p.adbHost.isBlank() || p.adbPort <= 0) return false
        return connect(ctx, p.adbHost, p.adbPort)
    }

    /**
     * 自动连：先试记住的地址；不通就用 mDNS 问「无线调试」当前端口再连。
     * 无线调试每次打开端口都会变，写死地址必然过一阵就失效，所以要能自己找。
     */
    fun autoConnect(ctx: Context): Boolean {
        if (connected()) return true
        val p = Prefs.of(ctx)
        if (p.adbHost.isNotBlank() && p.adbPort > 0 && connect(ctx, p.adbHost, p.adbPort)) {
            return true
        }
        val found = mdnsConnect(ctx, 4000L) ?: return false
        if (connect(ctx, found.first, found.second)) {
            p.adbHost = found.first
            p.adbPort = found.second
            return true
        }
        return false
    }

    /** 用 mDNS 找调试端口，最多等 [waitMs]。找不到返回 null。 */
    private fun mdnsConnect(ctx: Context, waitMs: Long): Pair<String, Int>? {
        val ref = java.util.concurrent.atomic.AtomicReference<Pair<String, Int>?>(null)
        val latch = java.util.concurrent.CountDownLatch(1)
        val mdns = try {
            io.github.muntashirakon.adb.android.AdbMdns(
                ctx,
                io.github.muntashirakon.adb.android.AdbMdns.SERVICE_TYPE_TLS_CONNECT
            ) { addr, port ->
                val h = addr?.hostAddress
                if (port > 0 && h != null && ref.get() == null) {
                    ref.set(h to port)
                    latch.countDown()
                }
            }
        } catch (e: Throwable) {
            Log2.add("[adb] mDNS 不可用：${e.message}")
            return null
        }
        return try {
            mdns.start()
            latch.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            ref.get()
        } catch (e: Throwable) {
            Log2.add("[adb] mDNS 查找失败：${e.javaClass.simpleName}")
            null
        } finally {
            runCatching { mdns.stop() }
        }
    }

    data class Out(val code: Int, val bytes: ByteArray) {
        val text: String get() = String(bytes, Charsets.UTF_8)
    }

    /** 跑一条 sh 命令，返回 stdout 原始字节。
     *
     * adb 的 shell 流不会主动报 EOF（进程退了流还开着），所以命令末尾塞一个标记，
     * 读到标记就收工 —— 否则每条命令都要卡到超时。
     */
    fun run(cmd: String, timeoutMs: Long = 20_000): Out {
        val m = mgr ?: return Out(-1, ByteArray(0))
        if (!m.isConnected) return Out(-1, ByteArray(0))
        val marker = "__WXDONE__"
        val buf = ByteArrayOutputStream()
        val done = CountDownLatch(1)
        val t = Thread {
            var s: AdbStream? = null
            try {
                s = m.openStream("shell:($cmd) 2>&1; echo $marker")
                val chunk = ByteArray(64 * 1024)
                val markerBytes = marker.toByteArray()
                var tail = ByteArray(0)
                while (true) {
                    val n = s.read(chunk, 0, chunk.size)
                    if (n <= 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > 24 * 1024 * 1024) break
                    // 只在「上一块尾巴 + 这一块」里找标记，别整缓冲区反复转字符串（基64 有 5MB）
                    val probe = if (tail.isEmpty()) chunk.copyOf(n) else tail + chunk.copyOf(n)
                    if (String(probe, Charsets.UTF_8).contains(marker)) break
                    if (probe.size >= markerBytes.size) {
                        tail = probe.copyOfRange(probe.size - 64.coerceAtMost(probe.size), probe.size)
                    } else {
                        tail = probe
                    }
                }
            } catch (_: Throwable) {
                live = false
            } finally {
                try {
                    s?.close()
                } catch (_: Throwable) {
                }
                done.countDown()
            }
        }
        t.isDaemon = true
        t.start()
        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            live = false
            return Out(-1, buf.toByteArray())
        }
        val cut = buf.toString("UTF-8").indexOf(marker)
        val bytes = if (cut >= 0) buf.toString("UTF-8").substring(0, cut).toByteArray() else buf.toByteArray()
        return Out(0, bytes)
    }

    fun text(cmd: String, timeoutMs: Long = 20_000): String = run(cmd, timeoutMs).text

    /** 截屏：落盘 + base64 一次取回（一条命令，少一次往返）。 */
    fun png(timeoutMs: Long = 25_000): ByteArray? {
        val path = "/data/local/tmp/wxcap.png"
        val b64 = text("screencap -p $path; base64 -w0 $path", timeoutMs).trim()
            .substringAfterLast('\n').trim()
        if (b64.isEmpty()) return null
        return try {
            android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        } catch (e: Throwable) {
            null
        }
    }
}