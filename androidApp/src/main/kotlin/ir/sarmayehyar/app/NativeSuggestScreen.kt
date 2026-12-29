package ir.sarmayehyar.app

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.Suggestion
import ir.sarmayehyar.domain.SuggestionScoring
import ir.sarmayehyar.domain.normalizeSymbol
import java.time.Instant

private const val MAX_PARALLEL_SYMBOLS = 4

@Composable
fun NativeSuggestScreen(
    gateway: TsetmcAndroidGateway,
    codalGateway: CodalAndroidGateway,
) {
    var input by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    val alive = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) {
        onDispose { alive[0] = false }
    }

    fun analyzeAll(quotes: List<MarketWatchQuote>) {
        if (quotes.isEmpty()) {
            running = false
            status = "نماد واجد شرایطی برای تحلیل پیدا نشد"
            return
        }
        var nextIndex = 0
        var completed = 0
        var active = 0
        var skipped = 0
        var launchNext: () -> Unit = {}

        fun finish(suggestion: Suggestion?) {
            if (!alive[0]) return
            if (suggestion != null) {
                results = (results + suggestion).sortedByDescending { it.score }
            } else {
                skipped++
            }
            completed++
            active--
            status = "تحلیل $completed از ${quotes.size}"
            if (completed >= quotes.size) {
                running = false
                status = "تمام شد. بررسی‌نشده: $skipped"
            } else {
                launchNext()
            }
        }

        fun process(quote: MarketWatchQuote) {
            val now = Instant.now()
            gateway.fetchDailyCandles(
                quote.instrumentId,
                now.minusSeconds(430L * 86_400L),
                now,
            ) candles@{ candles ->
                if (!alive[0]) return@candles
                if (candles !is ProviderResult.Success) {
                    finish(null)
                    return@candles
                }
                gateway.fetchCurrentClientFlow(quote) flow@{ flow ->
                    if (!alive[0]) return@flow
                    codalGateway.loadQuarterlyFinancials(quote.symbol) codal@{ codal ->
                        if (!alive[0]) return@codal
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
                        finish(suggestion)
                    }
                }
            }
        }

        launchNext = {
            while (alive[0] && active < MAX_PARALLEL_SYMBOLS && nextIndex < quotes.size) {
                val quote = quotes[nextIndex++]
                active++
                process(quote)
            }
        }
        launchNext()
    }

    fun start() {
        val names =
            input.split('،', ',')
                .map(::normalizeSymbol)
                .filter { it.isNotEmpty() }
                .distinct()
        running = true
        results = emptyList()
        status = "در حال دریافت تابلو..."
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = false)) market@{ market ->
            if (!alive[0]) return@market
            when (market) {
                is ProviderResult.Success -> {
                    val quotes =
                        market.value.asSequence()
                            .filter { it.symbol.isNotBlank() && (it.tradedVolume ?: java.math.BigDecimal.ZERO).signum() > 0 }
                            .filter { names.isEmpty() || normalizeSymbol(it.symbol) in names }
                            .distinctBy { it.instrumentId.value }
                            .sortedByDescending { it.tradedVolume ?: java.math.BigDecimal.ZERO }
                            .toList()
                    status = "شروع تحلیل ${quotes.size} نماد واجد شرایط"
                    analyzeAll(quotes)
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
            label = { Text("فیلتر اختیاری نمادها؛ خالی = کل بازار") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = ::start, enabled = !running) {
            Text("شروع تحلیل بنیادی کل بازار")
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
