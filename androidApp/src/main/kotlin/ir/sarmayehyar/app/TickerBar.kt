package ir.sarmayehyar.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

private data class Tick(val title: String, val value: Double? = null, val percent: Double? = null)

private val emptyTicks = listOf("دلار", "طلای ۱۸ عیار", "سکه امامی", "انس جهانی", "شاخص کل").map { Tick(it) }

private fun getJson(address: String): JSONObject? =
    runCatching {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

private fun loadTicks(): List<Tick> {
    val current =
        getJson("https://call1.tgju.org/ajax.json?t=${System.currentTimeMillis()}")
            ?.optJSONObject("current")

    // قیمت‌های tgju به ریال است؛ divisor آن را به تومان تبدیل می‌کند
    fun tgju(
        title: String,
        key: String,
        divisor: Double,
    ): Tick {
        val item = current?.optJSONObject(key) ?: return Tick(title)
        val price = item.optString("p").replace(",", "").toDoubleOrNull() ?: return Tick(title)
        val percent =
            item.optString("dp").replace(",", "").toDoubleOrNull()
                ?.let { if (item.optString("dt") == "low") -abs(it) else abs(it) }
        return Tick(title, price / divisor, percent)
    }

    // آخرین مقدار منتشرشده شاخص از داده درون‌روزی TSETMC، نه تاریخچه روزانه.
    val index =
        runCatching {
            val rows =
                getJson("https://cdn.tsetmc.com/api/Index/GetIndexB1LastDay/32097828799138957")
                    ?.optJSONArray("indexB1")
                    ?: return@runCatching Tick("شاخص کل")
            val latest =
                (0 until rows.length())
                    .map { rows.getJSONObject(it) }
                    .maxByOrNull { it.optString("hEven").toIntOrNull() ?: 0 }
                    ?: return@runCatching Tick("شاخص کل")
            val value = latest.optDouble("xDrNivJIdx004", Double.NaN)
            val percent = latest.optDouble("xVarIdxJRfV", Double.NaN)
            if (!value.isFinite()) Tick("شاخص کل") else Tick("شاخص کل", value, percent.takeIf { it.isFinite() })
        }.getOrDefault(Tick("شاخص کل"))

    return listOf(
        tgju("دلار", "price_dollar_rl", 10.0),
        tgju("طلای ۱۸ عیار", "geram18", 10.0),
        tgju("سکه امامی", "sekee", 10.0),
        tgju("انس جهانی", "ons", 1.0),
        index,
    )
}

@Composable
fun TickerBar() {
    var ticks by remember { mutableStateOf(emptyTicks) }
    LaunchedEffect(Unit) {
        while (true) {
            val fresh = withContext(Dispatchers.IO) { loadTicks() }
            // اگر دریافت ناموفق بود، عدد قبلی به‌عنوان قیمت تازه نمایش داده نمی‌شود
            ticks = fresh
            delay(60_000)
        }
    }
    val format = remember { NumberFormat.getIntegerInstance(Locale("fa", "IR")) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        color = Color(0xFF101010),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFF262626)),
    ) {
        LazyRow(modifier = Modifier.padding(vertical = 9.dp, horizontal = 5.dp)) {
            items(ticks) { tick ->
                Column(
                    modifier = Modifier.width(94.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        tick.title,
                        color = Color(0xFFF4F4F4),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        tick.value?.let { format.format(it) } ?: "—",
                        color = Color(0xFFF4F4F4),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        tick.percent?.let {
                            (if (it < 0) "▼ " else "▲ ") + String.format(Locale.US, "%.2f%%", abs(it))
                        } ?: "",
                        color = if ((tick.percent ?: 0.0) < 0) Color(0xFFF04452) else Color(0xFF00C878),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
