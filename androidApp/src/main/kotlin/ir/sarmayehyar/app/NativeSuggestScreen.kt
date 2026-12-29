package ir.sarmayehyar.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.Suggestion
import ir.sarmayehyar.domain.SuggestionScoring
import ir.sarmayehyar.domain.normalizeSymbol
import org.json.JSONArray
import java.time.Instant

private fun watchSymbols(context: Context): List<String> {
    return runCatching {
        val array =
            JSONArray(
                context.getSharedPreferences("watchlist", Context.MODE_PRIVATE)
                    .getString("items", "[]"),
            )
        List(array.length()) { array.getJSONObject(it).getString("symbol") }
    }.getOrDefault(emptyList())
}

@Composable
fun NativeSuggestScreen(
    gateway: TsetmcAndroidGateway,
    codalGateway: CodalAndroidGateway,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf(watchSymbols(context).joinToString("،")) }
    var results by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    val alive = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) {
        onDispose { alive[0] = false }
    }

    fun analyze(
        quotes: List<MarketWatchQuote>,
        index: Int,
        skipped: Int,
    ) {
        if (!alive[0]) return
        if (index >= quotes.size) {
            running = false
            status = "تمام شد. بررسی‌نشده: $skipped"
            return
        }
        val quote = quotes[index]
        status = "تحلیل ${index + 1} از ${quotes.size}: ${quote.symbol}"
        val now = Instant.now()
        gateway.fetchDailyCandles(
            quote.instrumentId,
            now.minusSeconds(430L * 86_400L),
            now,
        ) { candles ->
            if (candles !is ProviderResult.Success) {
                analyze(quotes, index + 1, skipped + 1)
            } else {
                gateway.fetchCurrentClientFlow(quote) { flow ->
                    codalGateway.loadQuarterlyFinancials(quote.symbol) { codal ->
                        val history =
                            (codal as? ProviderResult.Success)
                                ?.value
                                ?.takeIf { it.isComplete }
                        val suggestion =
                            SuggestionScoring.evaluate(
                                quote.symbol,
                                candles.value,
                                (flow as? ProviderResult.Success)?.value,
                                history?.analysis?.latestEpsYearOverYearGrowthPercent?.toDouble(),
                                history?.analysis?.latestNetProfitYearOverYearGrowthPercent?.toDouble(),
                            )
                        if (suggestion != null) {
                            results = (results + suggestion).sortedByDescending { it.score }
                        }
                        analyze(
                            quotes,
                            index + 1,
                            if (suggestion == null) skipped + 1 else skipped,
                        )
                    }
                }
            }
        }
    }

    fun start() {
        val names =
            input.split('،', ',')
                .map(::normalizeSymbol)
                .filter { it.isNotEmpty() }
                .distinct()
                .take(40)
        if (names.isEmpty()) {
            status = "نمادها را وارد کنید"
            return
        }
        running = true
        results = emptyList()
        status = "در حال دریافت تابلو..."
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = false)) { market ->
            when (market) {
                is ProviderResult.Success -> {
                    analyze(
                        market.value.filter { normalizeSymbol(it.symbol) in names },
                        0,
                        0,
                    )
                }

                is ProviderResult.Failure -> {
                    running = false
                    status = market.error.message
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("نمادها (با ویرگول)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = ::start, enabled = !running) {
            Text("ساخت پیشنهادها")
        }
        status?.let { Text(it, color = Color.Gray, fontSize = 11.sp) }
        Text(
            "امتیاز خودکار است و توصیهٔ خرید نیست.",
            color = Color.Gray,
            fontSize = 10.sp,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.symbol }) { item ->
                Surface(
                    Modifier.fillMaxWidth(),
                    color = Color(0xFF101010),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        val good = item.score >= 60 && item.coverage >= 70
                        Text(
                            "${item.symbol} — ${item.score} از ۱۰۰ · پوشش ${item.coverage}٪",
                            color = if (good) Color(0xFF00C878) else Color.White,
                        )
                        item.parts.forEach {
                            Text(
                                "${it.title}: ${it.passed} از ${it.known}",
                                color = Color.LightGray,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
