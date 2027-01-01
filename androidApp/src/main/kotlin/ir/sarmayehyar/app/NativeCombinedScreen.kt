package ir.sarmayehyar.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.PeakRadar
import ir.sarmayehyar.domain.PeakRadarReport
import ir.sarmayehyar.domain.normalizeSymbol
import java.math.BigDecimal
import java.time.Instant

@Composable
fun NativeCombinedScreen(
    gateway: TsetmcAndroidGateway,
    codalGateway: CodalAndroidGateway,
) {
    var input by remember { mutableStateOf("") }
    var request by remember { mutableIntStateOf(0) }
    var radar by remember { mutableStateOf<PeakRadarReport?>(null) }
    var radarStatus by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf<CodalQuarterlyFinancialHistory?>(null) }
    var fundamentalStatus by remember { mutableStateOf<String?>(null) }

    fun run() {
        val symbol = normalizeSymbol(input)
        if (symbol.isEmpty()) return
        val token = ++request
        radar = null
        history = null
        radarStatus = "در حال دریافت قیمت‌ها..."
        fundamentalStatus = "در حال دریافت گزارش‌های کدال..."

        // Codal is keyed by the normalized symbol; do not make fundamentals
        // depend on MarketWatch lookup or TSETMC availability.
        try {
            codalGateway.loadQuarterlyFinancials(symbol) codal@{ result ->
                if (token != request) return@codal
                when (result) {
                    is ProviderResult.Success -> {
                        history = result.value
                        fundamentalStatus = null
                    }

                    is ProviderResult.Failure -> fundamentalStatus = result.error.message
                }
            }
        } catch (error: Exception) {
            if (token == request) {
                fundamentalStatus = error.message ?: "شروع دریافت گزارش‌های کدال ناموفق بود"
            }
        }

        // TSETMC is used only for price/radar analysis. Its failure must not
        // cancel or overwrite the independent Codal result.
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = false)) market@{ market ->
            if (token != request) return@market
            if (market is ProviderResult.Failure) {
                radarStatus = market.error.message
                return@market
            }
            val quote =
                (market as ProviderResult.Success).value
                    .singleOrNull { normalizeSymbol(it.symbol) == symbol }
            if (quote == null) {
                radarStatus = "نماد دقیق در فهرست TSETMC پیدا نشد"
                return@market
            }
            val now = Instant.now()
            gateway.fetchDailyCandles(
                quote.instrumentId,
                now.minusSeconds(430L * 86_400L),
                now,
            ) candles@{ result ->
                if (token != request) return@candles
                when (result) {
                    is ProviderResult.Success -> {
                        radar = PeakRadar.evaluate(result.value)
                        radarStatus =
                            if (radar == null) {
                                "سابقهٔ کافی یا کندل معتبر (۶۱ جلسه) موجود نیست"
                            } else {
                                null
                            }
                    }

                    is ProviderResult.Failure -> radarStatus = result.error.message
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            label = { Text("نماد، مثلاً فولاد") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = ::run) {
            Text("اجرای تحلیل بنیادی و رادار سقف")
        }

        Section("بنیاد") {
            fundamentalStatus?.let { Line(it) }
            history?.let { data ->
                val analysis = data.analysis
                Line(
                    "رشد سالانهٔ سود عملیاتی: " +
                        percent(analysis.latestOperatingProfitYearOverYearGrowthPercent),
                )
                Line(
                    "رشد سالانهٔ سود خالص: " +
                        percent(analysis.latestNetProfitYearOverYearGrowthPercent),
                )
                Line(
                    "رشد سالانهٔ EPS: " +
                        percent(analysis.latestEpsYearOverYearGrowthPercent),
                )
                if (!data.isComplete) Line("سری فصل‌ها کامل نیست؛ با احتیاط تفسیر شود.")
                data.searchError?.let { Line("جست‌وجوی کدال کامل نشد: $it") }
            }
        }

        Section("رادار سقف") {
            radarStatus?.let { Line(it) }
            radar?.let { report ->
                Line("آخرین قیمت دریافتی: " + "%,.0f".format(report.price))
                report.levels.forEach {
                    val label = if (it.sessions == 250) "یک‌ساله" else "${it.sessions} روزه"
                    Line(
                        "سقف $label: " +
                            "%,.0f".format(it.peakPrice) +
                            " · فاصله " +
                            "%.1f%%".format(it.changeFromPeakPercent),
                    )
                }
                Line("حمایت ۲۰ روزه: " + "%,.0f".format(report.support20))
                report.volumeRatio?.let {
                    Line("حجم نسبت به میانگین: " + "%.1f برابر".format(it))
                }
            }
        }
    }
}

@Composable
private fun Section(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Color(0xFF101010),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(title, color = Color(0xFF00C878), fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Line(text: String) {
    Text(text, color = Color.White, fontSize = 12.sp)
}

private fun percent(value: BigDecimal?): String {
    return value?.let { it.stripTrailingZeros().toPlainString() + "%" } ?: "—"
}
