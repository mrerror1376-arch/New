package ir.sarmayehyar.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.AperLookback
import ir.sarmayehyar.domain.AperPeakScanner
import ir.sarmayehyar.domain.InstrumentId
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class AperRange(val label: String, val lookback: AperLookback) {
    ONE_YEAR("۱ سال", AperLookback.ONE_YEAR),
    TWO_YEARS("۲ سال", AperLookback.TWO_YEARS),
    FULL_HISTORY("کل سابقه", AperLookback.FULL_HISTORY),
}

data class AperCandidate(
    val instrumentId: InstrumentId,
    val symbol: String,
    val fullName: String,
    val price: Double,
    val peakPrice: Double,
    val peakDate: LocalDate,
    val gapPercent: Double,
)

data class AperUiState(
    val loading: Boolean = false,
    val candidates: List<AperCandidate> = emptyList(),
    val marketCount: Int = 0,
    val scanned: Int = 0,
    val evaluated: Int = 0,
    val skipped: Int = 0,
    val error: String? = null,
)

class AperScanController(
    private val gateway: HunterScanGateway,
    private val onState: (AperUiState) -> Unit,
    private val clock: () -> Instant = Instant::now,
) {
    var parallelism: Int = 1
    var allowClosedMarket: Boolean = false

    private var generation = 0L
    private var disposed = false

    fun scan(range: AperRange) {
        if (disposed) return
        val token = ++generation
        publish(AperUiState(loading = true))
        try {
            gateway.fetchMarketWatch(MarketWatchQuery(showTraded = !allowClosedMarket)) market@{ market ->
                if (!current(token)) return@market
                when (market) {
                    is ProviderResult.Failure -> publish(AperUiState(error = market.error.message))
                    is ProviderResult.Success -> {
                        // Market=0 requests the combined market-watch universe (TSE + Fara Bourse).
                        // Only instruments with evidence of an actual trade in this session qualify.
                        // No cap: every eligible instrument is scanned.
                        val traded =
                            market.value.asSequence()
                                .filter { (it.tradedVolume ?: BigDecimal.ZERO).signum() > 0 }
                                .filter { (it.tradedValueRial ?: BigDecimal.ZERO).signum() > 0 }
                                .filter { (it.tradeCount ?: 0L) > 0L }
                                .filter {
                                    listOfNotNull(it.lastTradePrice, it.closingPrice)
                                        .any { price -> price.signum() > 0 }
                                }
                                .sortedByDescending { it.tradedValueRial }
                                .toList()
                        val closedMarket = allowClosedMarket && traded.isEmpty()
                        val quotes = if (closedMarket) market.value.distinctBy { it.instrumentId.value } else traded
                        if (quotes.isEmpty()) {
                            publish(AperUiState(error = "نماد دارای معامله و ارزش معاملات معتبر پیدا نشد"))
                            return@market
                        }
                        val now = clock()
                        val from =
                            when (range) {
                                AperRange.ONE_YEAR -> now.minusSeconds(430L * DAY_SECONDS)
                                AperRange.TWO_YEARS -> now.minusSeconds(800L * DAY_SECONDS)
                                AperRange.FULL_HISTORY ->
                                    LocalDate.of(2000, 1, 1)
                                        .atStartOfDay(TEHRAN).toInstant()
                            }
                        val matches = mutableListOf<AperCandidate>()
                        var evaluated = 0
                        var skipped = 0
                        var nextIndex = 0
                        var completed = 0

                        fun step(finishedOne: Boolean) {
                            if (!current(token)) return
                            if (finishedOne) {
                                completed++
                            } else if (nextIndex >= quotes.size) {
                                return
                            }
                            if (completed == quotes.size) {
                                publish(
                                    AperUiState(
                                        candidates = matches.sortedBy { it.gapPercent },
                                        marketCount = quotes.size,
                                        scanned = completed,
                                        evaluated = evaluated,
                                        skipped = skipped,
                                        error =
                                            if (matches.isEmpty()) {
                                                "در تاریخچه‌های معتبر، نمادی در محدودهٔ ۷٪ سقف پیدا نشد"
                                            } else {
                                                null
                                            },
                                    ),
                                )
                                return
                            }
                            if (nextIndex >= quotes.size) return
                            val quote = quotes[nextIndex++]
                            publish(
                                AperUiState(
                                    loading = true,
                                    candidates = matches.sortedBy { it.gapPercent },
                                    marketCount = quotes.size,
                                    scanned = completed + 1,
                                    evaluated = evaluated,
                                    skipped = skipped,
                                ),
                            )
                            try {
                                gateway.fetchDailyCandles(quote.instrumentId, from, now) candles@{ result ->
                                    if (!current(token)) return@candles
                                    when (result) {
                                        is ProviderResult.Failure -> skipped++
                                        is ProviderResult.Success -> {
                                            val candles = result.value
                                            val usableHistory =
                                                candles.count {
                                                    it.instrumentId == quote.instrumentId &&
                                                        it.interval == ir.sarmayehyar.domain.CandleInterval.ONE_DAY &&
                                                        it.volume > 0L
                                                } >= MINIMUM_USABLE_SESSIONS
                                            if (!usableHistory) {
                                                skipped++
                                            } else {
                                                val livePrice =
                                                    if (closedMarket) {
                                                        candles.maxByOrNull { it.closeTime }?.close
                                                    } else {
                                                        listOfNotNull(quote.lastTradePrice, quote.closingPrice)
                                                            .firstOrNull { it.signum() > 0 }
                                                    }
                                                val currentPrice = livePrice?.toDouble()
                                                val outsideSessionRange =
                                                    livePrice?.takeUnless { closedMarket }?.let { price ->
                                                        quote.minimumPrice?.let { price < it } == true ||
                                                            quote.maximumPrice?.let { price > it } == true
                                                    } == true
                                                if (currentPrice == null || !currentPrice.isFinite() ||
                                                    currentPrice <= 0.0 || outsideSessionRange
                                                ) {
                                                    skipped++
                                                } else {
                                                    val peak = AperPeakScanner.evaluate(candles, currentPrice, range.lookback)
                                                    evaluated++
                                                    if (peak != null && peak.instrumentId == quote.instrumentId) {
                                                        matches +=
                                                            AperCandidate(
                                                                quote.instrumentId, quote.symbol, quote.fullName,
                                                                peak.price, peak.peakPrice, peak.peakDate, peak.gapPercent,
                                                            )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    step(true)
                                }
                            } catch (_: Exception) {
                                skipped++
                                step(true)
                            }
                        }
                        repeat(minOf(parallelism, quotes.size)) { step(false) }
                    }
                }
            }
        } catch (_: Exception) {
            if (current(token)) publish(AperUiState(error = "دریافت اطلاعات بازار ناموفق بود"))
        }
    }

    fun dispose() {
        disposed = true
        generation++
    }

    private fun current(token: Long) = !disposed && generation == token

    private fun publish(state: AperUiState) {
        if (!disposed) onState(state)
    }

    private companion object {
        const val MINIMUM_USABLE_SESSIONS = 25
        const val DAY_SECONDS = 86_400L
        val TEHRAN = ZoneId.of("Asia/Tehran")
    }
}

private val AperPanel = Color(0xFF101010)
private val AperMuted = Color(0xFF929292)
private val AperAccent = Color(0xFF00C878)

@Composable
fun NativeAperScreen(gateway: TsetmcAndroidGateway) {
    var state by remember { mutableStateOf(AperUiState()) }
    var range by remember { mutableStateOf(AperRange.ONE_YEAR) }
    val controller =
        remember(gateway) {
            AperScanController(gateway, onState = { state = it }).also {
                it.parallelism = 6
                it.allowClosedMarket = true
            }
        }
    DisposableEffect(controller) { onDispose { controller.dispose() } }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = AperPanel),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(
                    "آپر · نمادهای نزدیک سقف",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "اسکن همهٔ نمادهای دارای معامله در بورس و فرابورس؛ نماد متوقف، بدون معامله یا " +
                        "فاقد حداقل تاریخچه کنار گذاشته می‌شود. فاصلهٔ حداکثر ۷٪ تا قله.",
                    color = AperMuted,
                    fontSize = 10.sp,
                    lineHeight = 17.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    AperRange.values().forEach { item ->
                        Button(
                            onClick = { range = item },
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = if (range == item) AperAccent else Color(0xFF262626),
                                    contentColor = if (range == item) Color(0xFF08110E) else Color.White,
                                ),
                            shape = RoundedCornerShape(9.dp),
                        ) {
                            Text(item.label, fontSize = 10.sp)
                        }
                    }
                }
                Button(
                    onClick = { controller.scan(range) },
                    enabled = !state.loading,
                    modifier = Modifier.fillMaxWidth(),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = AperAccent,
                            contentColor = Color(0xFF08110E),
                        ),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    if (state.loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(end = 7.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF08110E),
                        )
                    }
                    Text(if (state.loading) "در حال اسکن..." else "شروع اسکن")
                }
                if (state.loading) {
                    Text(
                        "تاریخچه‌ها به‌ترتیب دریافت می‌شوند؛ هیچ نمادی از سقف تعداد حذف نمی‌شود.",
                        color = AperMuted,
                        fontSize = 10.sp,
                    )
                }
                if (state.marketCount > 0 || state.scanned > 0) {
                    Text(
                        "بازار واجد شرایط ${faAper(state.marketCount)} · پیشرفت ${faAper(state.scanned)} از ${faAper(state.marketCount)}",
                        color = AperMuted,
                        fontSize = 10.sp,
                    )
                    Text(
                        "ارزیابی‌شده ${faAper(state.evaluated)} · ردشده ${faAper(state.skipped)}",
                        color = AperMuted,
                        fontSize = 10.sp,
                    )
                }
                state.error?.let { Text(it, color = Color(0xFFF04452), fontSize = 11.sp) }
            }
        }
        if (state.candidates.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(state.candidates, key = { it.instrumentId.value }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = AperPanel),
                        shape = RoundedCornerShape(11.dp),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.symbol, color = Color.White, fontWeight = FontWeight.Bold)
                                    Text(item.fullName, color = AperMuted, fontSize = 10.sp, maxLines = 1)
                                }
                                Text(
                                    "${faAper(String.format(Locale.US, "%.2f", item.gapPercent))}٪ تا سقف",
                                    color = AperAccent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                )
                            }
                            Text(
                                "قیمت: ${faAper(item.price)}  ·  قله: ${faAper(item.peakPrice)}  ·  " +
                                    "تاریخ قله: ${faAper(item.peakDate.toString())}",
                                color = Color.White,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
    }
}

private fun faAper(value: Any): String =
    value.toString().map { ch ->
        when (ch) {
            '0' -> '۰'
            '1' -> '۱'
            '2' -> '۲'
            '3' -> '۳'
            '4' -> '۴'
            '5' -> '۵'
            '6' -> '۶'
            '7' -> '۷'
            '8' -> '۸'
            '9' -> '۹'
            else -> ch
        }
    }.joinToString("")
