package com.example.wifidoctor

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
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

@Composable
fun WifiScreen() {
    val context = LocalContext.current
    var result by remember { mutableStateOf<WifiResult?>(null) }
    var checked by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("طبيب الواي فاي", style = MaterialTheme.typography.headlineMedium)

        Button(
            onClick = {
                result = analyzeWifi(context)
                checked = true
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("افحص الشبكة الآن")
        }

        if (checked) {
            val r = result
            if (r == null) {
                Text("لا يوجد اتصال واي فاي نشط. تأكد من اتصالك بالشبكة.")
            } else {
                Text("قوة الإشارة: ${r.rssi} dBm")
                Text("النطاق: ${r.band}")
                Text("القناة: ${r.channel}")
                Text("سرعة الربط: ${r.speed} Mbps")

                if (r.problems.isEmpty()) {
                    Text("الشبكة تبدو جيدة ✅", style = MaterialTheme.typography.titleMedium)
                } else {
                    Text("المشاكل المكتشفة:", style = MaterialTheme.typography.titleMedium)
                    r.problems.forEach { Text("• $it") }
                }

                if (r.tips.isNotEmpty()) {
                    Text("الحلول المقترحة:", style = MaterialTheme.typography.titleMedium)
                    r.tips.forEach { Text("• $it") }
                }
            }
        }
    }
}
