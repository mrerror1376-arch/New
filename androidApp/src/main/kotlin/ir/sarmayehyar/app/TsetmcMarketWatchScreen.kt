package ir.sarmayehyar.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

private val MarketWatchSymbols =
    setOf(
        "فولاد", "فملی", "شپنا", "شتران", "خودرو",
        "خساپا", "وبملت", "وتجارت", "شستا", "فارس",
    )

@Composable
fun TsetmcMarketWatchScreen(
    gateway: TsetmcAndroidGateway,
    watchlistOnly: Boolean,
) {
    var quotes by remember { mutableStateOf<List<MarketWatchQuote>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var receivedAt by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        if (loading) return
        loading = true
        error = null
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = false)) { result ->
            loading = false
            when (result) {
                is ProviderResult.Success -> {
                    quotes = result.value
                    receivedAt = result.receivedAt.toString()
                    if (result.value.isEmpty()) error = "داده‌ای از بازار دریافت نشد"
                }
                is ProviderResult.Failure -> error = result.error.message
            }
        }
    }

    LaunchedEffect(gateway) { refresh() }

    val visibleQuotes =
        remember(quotes, watchlistOnly) {
            val selected = if (watchlistOnly) quotes.filter { it.symbol in MarketWatchSymbols } else quotes
            selected.sortedWith(
                compareByDescending<MarketWatchQuote> { it.tradedValueRial ?: BigDecimal.ZERO }
                    .thenBy { it.symbol },
            )
        }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    if (watchlistOnly) "دیده‌بان نمادها" else "نقشه بازار",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                )
                Text(
                    if (watchlistOnly) "۱۰ نماد منتخب · منبع TSETMC" else "نمادهای دارای معامله · منبع TSETMC",
                    color = Color.Gray,
                    fontSize = 11.sp,
                )
            }
            Button(onClick = ::refresh, enabled = !loading) { Text("به‌روزرسانی") }
        }

        receivedAt?.let {
            Text("دریافت داده: $it", color = Color.Gray, fontSize = 10.sp)
        }
        if (loading && quotes.isEmpty()) CircularProgressIndicator()
        error?.let { Text(it, color = Color(0xFFF04452), fontSize = 12.sp) }
        if (!loading && visibleQuotes.isEmpty() && error == null) {
            Text("برای این بخش نماد معتبری دریافت نشد.", color = Color.Gray)
        }

        if (visibleQuotes.isNotEmpty()) {
            val gainers =
                visibleQuotes.count { quote ->
                    val close = quote.closingPrice
                    val previous = quote.previousClose
                    close != null && previous != null && close > previous
                }
            val losers =
                visibleQuotes.count { quote ->
                    val close = quote.closingPrice
                    val previous = quote.previousClose
                    close != null && previous != null && close < previous
                }
            val totalValue =
                visibleQuotes.mapNotNull { it.tradedValueRial }
                    .fold(BigDecimal.ZERO, BigDecimal::add)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                MarketSummaryCell("نماد", visibleQuotes.size.toString(), Modifier.weight(1f))
                MarketSummaryCell("مثبت", gainers.toString(), Modifier.weight(1f))
                MarketSummaryCell("منفی", losers.toString(), Modifier.weight(1f))
                MarketSummaryCell("ارزش (ریال)", formatMarketValue(totalValue), Modifier.weight(1.6f))
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            items(visibleQuotes, key = { it.instrumentId.value }) { quote ->
                MarketWatchQuoteRow(quote)
            }
        }
    }
}

@Composable
private fun MarketSummaryCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = Color(0xFF101010),
        shape = MaterialTheme.shapes.small,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(label, color = Color.Gray, fontSize = 9.sp, maxLines = 1)
            Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun MarketWatchQuoteRow(quote: MarketWatchQuote) {
    val changePercent =
        remember(quote.closingPrice, quote.previousClose) {
            val close = quote.closingPrice
            val previous = quote.previousClose
            if (close == null || previous == null || previous.signum() <= 0) {
                null
            } else {
                close.subtract(previous)
                    .multiply(BigDecimal("100"))
                    .divide(previous, 2, RoundingMode.HALF_UP)
            }
        }
    val changeColor =
        when {
            changePercent == null || changePercent.signum() == 0 -> Color.Gray
            changePercent.signum() > 0 -> Color(0xFF00C878)
            else -> Color(0xFFF04452)
        }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF101010),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(quote.symbol, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
                    Text(quote.fullName, color = Color.Gray, fontSize = 10.sp, maxLines = 1)
                }
                Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    Text(formatMarketValue(quote.closingPrice), color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        changePercent?.let { "%${it.toPlainString()}" } ?: "درصد نامشخص",
                        color = changeColor,
                        fontSize = 11.sp,
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("آخرین: ${formatMarketValue(quote.lastTradePrice)}", color = Color.LightGray, fontSize = 10.sp)
                Text("ارزش: ${formatMarketValue(quote.tradedValueRial)} ریال", color = Color.LightGray, fontSize = 10.sp)
            }
        }
    }
}

private fun formatMarketValue(value: BigDecimal?): String {
    if (value == null) return "—"
    return NumberFormat.getNumberInstance(Locale.forLanguageTag("fa-IR")).format(value)
}
