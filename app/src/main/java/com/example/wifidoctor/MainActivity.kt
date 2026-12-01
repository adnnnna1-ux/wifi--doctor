package com.example.wifidoctor

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private val mainHandler = Handler(Looper.getMainLooper())

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    WifiScreen()
                }
            }
        }
    }
}

// ---------- تحليل الواي فاي ----------

data class WifiResult(
    val rssi: Int,
    val band: String,
    val channel: Int,
    val speed: Int,
    val problems: List<String>,
    val tips: List<String>
)

fun analyzeWifi(context: Context): WifiResult? {
    val wm = context.applicationContext
        .getSystemService(Context.WIFI_SERVICE) as WifiManager
    val info = wm.connectionInfo ?: return null

    val rssi = info.rssi
    val freq = info.frequency
    val band = if (freq < 3000) "2.4 GHz" else "5 GHz"
    val channel = when {
        freq == 2484 -> 14
        freq < 3000 -> (freq - 2407) / 5
        else -> (freq - 5000) / 5
    }
    val speed = info.linkSpeed

    val problems = mutableListOf<String>()
    val tips = mutableListOf<String>()

    when {
        rssi < -80 -> {
            problems += "الإشارة ضعيفة جداً ($rssi dBm)"
            tips += "قرّب الهاتف من الراوتر أو قلّل العوائق مثل الجدران السميكة"
        }
        rssi < -70 -> {
            problems += "الإشارة ضعيفة ($rssi dBm)"
            tips += "ضع الراوتر في مكان مركزي ومرتفع بعيداً عن الأجهزة الكهربائية"
        }
    }

    if (speed in 1..20) {
        problems += "سرعة الربط منخفضة ($speed Mbps)"
    }

    if (band == "2.4 GHz") {
        tips += "إن أمكن، فعّل شبكة 5 GHz للأجهزة القريبة من الراوتر لسرعة أعلى"
        if (channel !in listOf(1, 6, 11)) {
            tips += "جرّب ضبط القناة على 1 أو 6 أو 11 من إعدادات الراوتر لتقليل التداخل"
        }
    }

    return WifiResult(rssi, band, channel, speed, problems, tips)
}

// ---------- فحص السرعة والاتصال ----------

data class NetResult(
    val pingMs: Long,
    val downloadMbps: Double,
    val problems: List<String>,
    val tips: List<String>
)

fun measurePing(host: String = "1.1.1.1", port: Int = 443): Long {
    val start = System.nanoTime()
    return try {
        Socket().use { it.connect(InetSocketAddress(host, port), 3000) }
        (System.nanoTime() - start) / 1_000_000
    } catch (e: Exception) {
        -1
    }
}

fun measureDownload(bytes: Int = 5_000_000): Double {
    return try {
        val conn = URL("https://speed.cloudflare.com/__down?bytes=$bytes")
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 15000
        val start = System.nanoTime()
        var total = 0L
        conn.inputStream.use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                total += n
            }
        }
        val seconds = (System.nanoTime() - start) / 1_000_000_000.0
        conn.disconnect()
        (total * 8 / 1_000_000.0) / seconds
    } catch (e: Exception) {
        -1.0
    }
}

fun runNetTest(): NetResult {
    val ping = measurePing()
    val speed = measureDownload()
    val problems = mutableListOf<String>()
    val tips = mutableListOf<String>()

    if (ping < 0) {
        problems += "لا يوجد اتصال بالإنترنت"
        tips += "تأكد من تشغيل الراوتر وأن الكابل أو الشريحة تعمل"
    } else if (ping > 100) {
        problems += "زمن الاستجابة مرتفع ($ping ms)"
        tips += "أعد تشغيل الراوتر، وأوقف التحميل أو التنزيل في الأجهزة الأخرى"
    }

    if (speed in 0.0..5.0) {
        problems += "سرعة التحميل منخفضة (${"%.1f".format(speed)} Mbps)"
        tips += "تحقق من الباقة مع مزود الخدمة، أو قرّب الهاتف من الراوتر"
    }

    return NetResult(ping, speed, problems, tips)
}

// ---------- الأجهزة المتصلة ----------

data class LanDevice(val ip: String, val mac: String?, val label: String)

fun ipToString(ip: Int): String =
    "${ip and 0xff}.${(ip shr 8) and 0xff}.${(ip shr 16) and 0xff}.${(ip shr 24) and 0xff}"

fun readArpTable(): Map<String, String> {
    val map = mutableMapOf<String, String>()
    try {
        File("/proc/net/arp").readLines().drop(1).forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size >= 4) {
                val mac = parts[3]
                if (mac != "00:00:00:00:00:00") map[parts[0]] = mac.uppercase()
            }
        }
    } catch (e: Exception) {
        // بعض إصدارات أندرويد تمنع قراءة هذا الملف
    }
    return map
}

fun scanLan(context: Context): List<LanDevice> {
    val wm = context.applicationContext
        .getSystemService(Context.WIFI_SERVICE) as WifiManager
    val dhcp = wm.dhcpInfo ?: return emptyList()

    val myIp = ipToString(dhcp.ipAddress)
    val gwIp = ipToString(dhcp.gateway)
    val prefix = myIp.substringBeforeLast('.')

    val alive = Collections.synchronizedSet(mutableSetOf<String>())
    val pool = Executors.newFixedThreadPool(64)

    for (i in 1..254) {
        pool.execute {
            try {
                val host = "$prefix.$i"
                if (InetAddress.getByName(host).isReachable(800)) alive.add(host)
            } catch (e: Exception) {
                // نتجاهل الأجهزة التي لا تستجيب
            }
        }
    }
    pool.shutdown()
    pool.awaitTermination(60, TimeUnit.SECONDS)

    val arp = readArpTable()
    val ips = (alive + arp.keys).filter { it.startsWith("$prefix.") }

    return ips
        .sortedBy { it.substringAfterLast('.').toIntOrNull() ?: 0 }
        .map { ip ->
            val label = when (ip) {
                myIp -> "هذا الهاتف"
                gwIp -> "الراوتر"
                else -> "جهاز"
            }
            LanDevice(ip, arp[ip], label)
        }
}

// ---------- الواجهة ----------

@Composable
fun WifiScreen() {
    val context = LocalContext.current

    var wifi by remember { mutableStateOf<WifiResult?>(null) }
    var wifiChecked by remember { mutableStateOf(false) }

    var net by remember { mutableStateOf<NetResult?>(null) }
    var netBusy by remember { mutableStateOf(false) }

    var devices by remember { mutableStateOf<List<LanDevice>?>(null) }
    var scanBusy by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("طبيب الواي فاي", style = MaterialTheme.typography.headlineMedium)

        // زر فحص الواي فاي
        Button(
            onClick = {
                wifi = analyzeWifi(context)
                wifiChecked = true
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("افحص الشبكة الآن")
        }

        val w = wifi
        if (wifiChecked) {
            if (w == null) {
                Text("لا يوجد اتصال واي فاي نشط. تأكد من اتصالك بالشبكة.")
            } else {
                Text("قوة الإشارة: ${w.rssi} dBm")
                Text("النطاق: ${w.band}")
                Text("القناة: ${w.channel}")
                Text("سرعة الربط: ${w.speed} Mbps")
                if (w.problems.isEmpty()) {
                    Text("الشبكة تبدو جيدة ✅", style = MaterialTheme.typography.titleMedium)
                } else {
                    Text("المشاكل المكتشفة:", style = MaterialTheme.typography.titleMedium)
                    w.problems.forEach { Text("• $it") }
                }
                if (w.tips.isNotEmpty()) {
                    Text("الحلول المقترحة:", style = MaterialTheme.typography.titleMedium)
                    w.tips.forEach { Text("• $it") }
                }
            }
        }

        HorizontalDivider()

        // زر فحص السرعة
        Button(
            enabled = !netBusy,
            onClick = {
                netBusy = true
                Thread {
                    val r = runNetTest()
                    mainHandler.post {
                        net = r
                        netBusy = false
                    }
                }.start()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (netBusy) "جارٍ الفحص..." else "فحص السرعة والاتصال")
        }

        val n = net
        if (n != null) {
            Text("زمن الاستجابة (Ping): ${if (n.pingMs < 0) "فشل" else "${n.pingMs} ms"}")
            Text("سرعة التحميل: ${"%.1f".format(n.downloadMbps)} Mbps")
            if (n.problems.isEmpty()) {
                Text("الاتصال جيد ✅", style = MaterialTheme.typography.titleMedium)
            } else {
                Text("المشاكل المكتشفة:", style = MaterialTheme.typography.titleMedium)
                n.problems.forEach { Text("• $it") }
                Text("الحلول المقترحة:", style = MaterialTheme.typography.titleMedium)
                n.tips.forEach { Text("• $it") }
            }
        }

        HorizontalDivider()

        // زر الأجهزة المتصلة
        Button(
            enabled = !scanBusy,
            onClick = {
                scanBusy = true
                Thread {
                    val list = scanLan(context)
                    mainHandler.post {
                        devices = list
                        scanBusy = false
                    }
                }.start()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (scanBusy) "جارٍ البحث، انتظر قليلاً..." else "الأجهزة المتصلة")
        }

        val d = devices
        if (d != null) {
            if (d.isEmpty()) {
                Text("لم يتم العثور على أجهزة. تأكد أنك متصل بالواي فاي.")
            } else {
                Text("الأجهزة المكتشفة (${d.size}):", style = MaterialTheme.typography.titleMedium)
                d.forEach { dev ->
                    Text("• ${dev.label}: ${dev.ip}  ${dev.mac ?: "MAC مخفي"}")
                }
                Text("ملاحظة: أسماء الأجهزة وعناوين MAC الكاملة تظهر في صفحة الراوتر، وسنضيف الحظر لاحقاً.")
            }
        }
    }
}
