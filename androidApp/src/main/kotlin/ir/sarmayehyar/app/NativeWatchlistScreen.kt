package ir.sarmayehyar.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.AlertDirection
import ir.sarmayehyar.domain.normalizeSymbol
import ir.sarmayehyar.domain.priceAlertReached
import org.json.JSONArray
import org.json.JSONObject

private data class WatchItem(
    val symbol: String,
    val target: Double?,
    val direction: AlertDirection,
)

private const val WATCH_PREFS = "watchlist"
private const val WATCH_KEY = "items"

private fun loadWatch(context: Context): List<WatchItem> {
    return runCatching {
        val array =
            JSONArray(
                context.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE)
                    .getString(WATCH_KEY, "[]"),
            )
        List(array.length()) { index ->
            val json = array.getJSONObject(index)
            WatchItem(
                json.getString("symbol"),
                json.optDouble("target").takeIf { it.isFinite() && it > 0.0 },
                AlertDirection.valueOf(json.optString("direction", AlertDirection.ABOVE.name)),
            )
        }
    }.getOrDefault(emptyList())
}

private fun saveWatch(
    context: Context,
    items: List<WatchItem>,
) {
    val array = JSONArray()
    items.forEach { item ->
        val json =
            JSONObject()
                .put("symbol", item.symbol)
                .put("direction", item.direction.name)
        item.target?.let { json.put("target", it) }
        array.put(json)
    }
    context.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE).edit()
        .putString(WATCH_KEY, array.toString())
        .apply()
}

@Composable
fun NativeWatchlistScreen(gateway: TsetmcAndroidGateway) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(loadWatch(context)) }
    var quotes by remember { mutableStateOf<Map<String, MarketWatchQuote>>(emptyMap()) }
    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    fun update(next: List<WatchItem>) {
        items = next
        saveWatch(context, next)
    }

    fun refresh() {
        if (loading) return
        loading = true
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = false)) { result ->
            loading = false
            when (result) {
                is ProviderResult.Success -> {
                    quotes = result.value.associateBy { normalizeSymbol(it.symbol) }
                    status = "زمان دریافت: ${result.receivedAt}"
                }

                is ProviderResult.Failure -> status = result.error.message
            }
        }
    }

    LaunchedEffect(gateway) {
        refresh()
    }

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            label = { Text("نماد، مثلاً فولاد") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val symbol = normalizeSymbol(input)
                    when {
                        symbol.isEmpty() -> status = "نام نماد را وارد کنید"
                        items.any { it.symbol == symbol } -> status = "این نماد قبلاً اضافه شده است"
                        symbol !in quotes -> status = "نماد در تابلوی دریافت‌شده پیدا نشد"
                        else -> {
                            update(items + WatchItem(symbol, null, AlertDirection.ABOVE))
                            input = ""
                        }
                    }
                },
            ) {
                Text("افزودن")
            }
            OutlinedButton(onClick = ::refresh, enabled = !loading) {
                Text("به‌روزرسانی")
            }
        }
        Text(
            "هشدار فقط هنگام باز بودن این صفحه و پس از به‌روزرسانی بررسی می‌شود.",
            color = Color.Gray,
            fontSize = 10.sp,
        )
        status?.let { Text(it, color = Color.Gray, fontSize = 11.sp) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.symbol }) { item ->
                val quote = quotes[item.symbol]
                val price = (quote?.lastTradePrice ?: quote?.closingPrice)?.toDouble()
                WatchRow(
                    item,
                    price,
                    onSave = { target, direction ->
                        update(
                            items.map {
                                if (it.symbol == item.symbol) {
                                    it.copy(target = target, direction = direction)
                                } else {
                                    it
                                }
                            },
                        )
                    },
                    onRemove = { update(items.filterNot { it.symbol == item.symbol }) },
                )
            }
        }
    }
}

@Composable
private fun WatchRow(
    item: WatchItem,
    price: Double?,
    onSave: (Double?, AlertDirection) -> Unit,
    onRemove: () -> Unit,
) {
    var target by remember {
        mutableStateOf(item.target?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: "")
    }
    var direction by remember { mutableStateOf(item.direction) }
    val reached =
        price != null && item.target != null &&
            priceAlertReached(price, item.target, item.direction)

    Surface(
        Modifier.fillMaxWidth(),
        color = Color(0xFF101010),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                item.symbol + " · " +
                    (price?.let { "%,.0f ریال".format(it) } ?: "قیمت نامشخص"),
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
            if (reached) {
                Text("⚠ قیمت به حد هشدار رسید", color = Color(0xFFD8B45A), fontSize = 12.sp)
            }
            OutlinedTextField(
                value = target,
                onValueChange = { target = it },
                singleLine = true,
                label = { Text("حد هشدار (ریال)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = {
                        direction =
                            if (direction == AlertDirection.ABOVE) {
                                AlertDirection.BELOW
                            } else {
                                AlertDirection.ABOVE
                            }
                    },
                ) {
                    Text(if (direction == AlertDirection.ABOVE) "بالاتر از" else "پایین‌تر از")
                }
                TextButton(
                    onClick = {
                        onSave(target.toDoubleOrNull()?.takeIf { it > 0.0 }, direction)
                    },
                ) {
                    Text("ذخیره")
                }
                TextButton(onClick = onRemove) {
                    Text("حذف")
                }
            }
        }
    }
}
