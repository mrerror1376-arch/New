package ir.sarmayehyar.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.StockHunterCandidate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

private val StockDetailPanel = Color(0xFF101010)
private val StockDetailMuted = Color(0xFF929292)
private val StockDetailAccent = Color(0xFF00C878)

@Composable
fun NativeStockDetailsScreen(
    candidate: StockHunterCandidate,
    gateway: TsetmcAndroidGateway,
    codalGateway: CodalAndroidGateway,
    onBack: () -> Unit,
) {
    var instrument by remember(candidate.instrumentId) { mutableStateOf<InstrumentDetails?>(null) }
    var candles by remember(candidate.instrumentId) { mutableStateOf<List<MarketCandle>?>(null) }
    var clientHistory by remember(candidate.instrumentId) { mutableStateOf<List<ClientTypeDailyActivity>?>(null) }
    var quarterly by remember(candidate.instrumentId) { mutableStateOf<CodalQuarterlyFinancialHistory?>(null) }
    var errors by remember(candidate.instrumentId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember(candidate.instrumentId) { mutableStateOf(true) }
    var codalLoading by remember(candidate.instrumentId) { mutableStateOf(true) }

    LaunchedEffect(candidate.instrumentId) {
        val id = candidate.instrumentId
        val now = Instant.now()
        gateway.fetchInstrumentDetails(id) { result ->
            when (result) {
                is ProviderResult.Success -> instrument = result.value
                is ProviderResult.Failure -> errors = errors + ("مشخصات" to result.error.message)
            }
        }
        gateway.fetchDailyCandles(id, now.minus(400, ChronoUnit.DAYS), now) { result ->
            when (result) {
                is ProviderResult.Success -> candles = result.value.sortedBy { it.closeTime }
                is ProviderResult.Failure -> errors = errors + ("تاریخچه قیمت" to result.error.message)
            }
            loading = false
        }
        val today = LocalDate.now(ZoneId.of("Asia/Tehran"))
        gateway.fetchClientTypeHistory(id, today.minusDays(365), today) { result ->
            when (result) {
                is ProviderResult.Success -> clientHistory = result.value.sortedBy { it.tradingDate }
                is ProviderResult.Failure -> errors = errors + ("حقیقی و حقوقی" to result.error.message)
            }
        }
        codalGateway.loadQuarterlyFinancials(candidate.symbol) { result ->
            when (result) {
                is ProviderResult.Success -> quarterly = result.value
                is ProviderResult.Failure -> errors = errors + ("کدال" to result.error.message)
            }
            codalLoading = false
        }
    }

    val history = candles.orEmpty()
    val closes = history.map { it.close.toDouble() }.filter { it.isFinite() && it > 0.0 }
    val volumes = history.map { it.volume.toDouble() }
    val latest = history.lastOrNull()
    val price = latest?.lastTradePrice ?: latest?.close
    val peak50 = history.takeLast(51).dropLast(1).maxOfOrNull { it.high }
    val peakYear = history.takeLast(240).maxOfOrNull { it.high }

    fun returnAt(period: Int): Double? {
        if (closes.size <= period) return null
        val base = closes[closes.lastIndex - period]
        return if (base > 0.0) (closes.last() / base - 1.0) * 100.0 else null
    }
    val dailyReturns = closes.takeLast(61).zipWithNext { a, b -> b / a - 1.0 }
    val mean = dailyReturns.average().takeIf { dailyReturns.isNotEmpty() } ?: 0.0
    val volatility = if (dailyReturns.size >= 20) sqrt(dailyReturns.map { (it - mean) * (it - mean) }.average() * 240.0) * 100.0 else null
    var highWater = 0.0
    var maxDrawdown = 0.0
    closes.takeLast(240).forEach { value ->
        highWater = maxOf(highWater, value)
        if (highWater > 0.0) maxDrawdown = minOf(maxDrawdown, value / highWater - 1.0)
    }
    val rsi = stockRsi(closes)
    val averageVolume20 = volumes.dropLast(1).takeLast(20).takeIf { it.size == 20 }?.average()
    val volumeRatio = if (averageVolume20 != null && averageVolume20 > 0 && volumes.isNotEmpty()) volumes.last() / averageVolume20 else null
    val recentFlow = clientHistory?.lastOrNull()
    val monthFlow = clientHistory?.takeLast(30)?.fold(BigDecimal.ZERO) { acc, item -> acc + item.naturalNetValue }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Button(onClick = onBack, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF262626))) {
            Text("بازگشت به شکار سهم", color = Color.White)
        }
        Text(candidate.symbol + " · جزئیات سهم", color = Color.White, fontSize = 20.sp)
        Text(instrument?.fullName ?: "مشخصات کامل نماد از TSETMC", color = StockDetailMuted, fontSize = 11.sp)
        if (loading) CircularProgressIndicator(color = StockDetailAccent)
        StockDetailCard("قیمت و مشخصات") {
            Detail("قیمت آخرین معامله", price?.let { stockNumber(it) } ?: "ناموجود")
            Detail("قیمت پایانی", latest?.close?.let(::stockNumber) ?: "ناموجود")
            Detail("قله ۵۰ جلسه قبل", peak50?.let(::stockNumber) ?: "داده ناکافی")
            Detail("بیشترین قیمت یک‌سال", peakYear?.let(::stockNumber) ?: "داده ناکافی")
            Detail("تعداد سهام", instrument?.totalShares?.let(::stockNumber) ?: "ناموجود")
            Detail("حجم مبنا", instrument?.baseVolume?.toString() ?: "ناموجود")
            Detail("گروه صنعت", instrument?.sectorName ?: "ناموجود")
            Detail("بازار", instrument?.marketTitle ?: "ناموجود")
            Detail("EPS", instrument?.eps?.let(::stockNumber) ?: "ناموجود")
            Detail("P/E صنعت", instrument?.sectorPe?.let(::stockNumber) ?: "ناموجود")
            Detail("P/S", instrument?.priceToSales?.let(::stockNumber) ?: "ناموجود")
            Detail(
                "دامنه مجاز",
                if (instrument?.minimumPriceLimit != null && instrument?.maximumPriceLimit != null) {
                    "${stockNumber(instrument!!.minimumPriceLimit!!)} تا ${stockNumber(instrument!!.maximumPriceLimit!!)}"
                } else {
                    "ناموجود"
                },
            )
            Detail("شناسه ISIN", instrument?.isin ?: "ناموجود")
        }
        StockDetailCard("بازده و ریسک قیمت") {
            Detail("بازده ۱ هفته", returnAt(5)?.let { stockPercent(it) } ?: "داده ناکافی")
            Detail("بازده ۱ ماه", returnAt(20)?.let { stockPercent(it) } ?: "داده ناکافی")
            Detail("بازده ۳ ماه", returnAt(60)?.let { stockPercent(it) } ?: "داده ناکافی")
            Detail("بازده ۶ ماه", returnAt(120)?.let { stockPercent(it) } ?: "داده ناکافی")
            Detail("بازده ۱ سال", returnAt(240)?.let { stockPercent(it) } ?: "داده ناکافی")
            Detail("نوسان سالانه‌شده (۶۰ جلسه)", volatility?.let { stockPercent(it) } ?: "داده ناکافی")
            Detail("بیشترین افت از قله (۱ سال)", if (closes.size >= 20) stockPercent(maxDrawdown * 100.0) else "داده ناکافی")
            Detail("RSI (۱۴)", rsi?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی")
        }
        StockDetailCard("نمودار قیمت · ۱۲۰ جلسه") {
            if (closes.size >= 2) {
                StockPriceChart(history.takeLast(120).map { it.close.toFloat() })
            } else {
                Text("برای رسم نمودار، تاریخچه معتبر کافی دریافت نشد.", color = StockDetailMuted, fontSize = 11.sp)
            }
            Text(
                "نمودار بر پایه قیمت‌های دریافتی TSETMC است؛ میانگین‌ها و تعدیل شرکتی در این نما ادعا نشده‌اند.",
                color = StockDetailMuted,
                fontSize = 9.sp,
            )
        }
        StockDetailCard("حجم معاملات") {
            Detail("حجم آخرین جلسه", latest?.volume?.toString() ?: "ناموجود")
            Detail("میانگین ۲۰ جلسه قبل", averageVolume20?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی")
            Detail("حجم امروز نسبت به میانگین", volumeRatio?.let { "${"%.2f".format(java.util.Locale.US, it)} برابر" } ?: "داده ناکافی")
        }
        StockDetailCard("جریان پول حقیقی و حقوقی · منبع TSETMC") {
            if (recentFlow == null) {
                Text("تاریخچه جریان حقیقی و حقوقی در دسترس نیست.", color = StockDetailMuted, fontSize = 11.sp)
            } else {
                Detail("تاریخ آخرین داده", recentFlow.tradingDate.toString())
                Detail("خالص خرید حقیقی", stockMoney(recentFlow.naturalNetValue))
                Detail("خالص خرید حقوقی", stockMoney(recentFlow.legalNetValue))
                Detail("قدرت خریدار حقیقی", recentFlow.naturalBuyerPower?.let(::stockNumber) ?: "نامشخص")
                Detail("جریان پول حقیقی ۳۰ جلسه اخیر", monthFlow?.let(::stockMoney) ?: "ناموجود")
            }
        }
        StockDetailCard("بنیادی · کدال") {
            if (codalLoading) {
                Text("در حال دریافت گزارش‌های کدال...", color = StockDetailMuted, fontSize = 11.sp)
            } else if (quarterly == null) {
                Text("گزارش‌های بنیادی دریافت نشدند.", color = StockDetailMuted, fontSize = 11.sp)
            } else {
                Detail("وضعیت پوشش", if (quarterly!!.isComplete) "۸ فصل کامل" else "ناقص · ${quarterly!!.reports.size} گزارش")
                Detail(
                    "رشد EPS سال‌به‌سال",
                    quarterly!!.analysis.latestEpsYearOverYearGrowthPercent
                        ?.let { stockPercent(it.toDouble()) } ?: "نامشخص",
                )
                Detail("تعداد فصل‌های متوالی", quarterly!!.analysis.consecutiveQuarterCount.toString())
                quarterly!!.searchError?.let { Text("خطای تکمیل جست‌وجو: $it", color = Color(0xFFF04452), fontSize = 10.sp) }
            }
        }
        StockDetailCard("پرونده تحلیلی شکار · سناریوها و شروط") {
            val current = candidate.lastPrice.takeIf { it.isFinite() && it > 0.0 }
            val stop = candidate.suggestedStopPrice.takeIf { it.isFinite() && it > 0.0 }

            val resistanceTarget = candidate.resistance.takeIf { it.isFinite() && it > (current ?: 0.0) }
            val yearlyTarget = peakYear?.toDouble()?.takeIf { it.isFinite() && it > (current ?: 0.0) }
            val bullishTarget = yearlyTarget ?: resistanceTarget
            val neutralTarget = resistanceTarget

            fun scenarioReturn(target: Double?): String =
                if (current != null && target != null) {
                    stockPercent((target / current - 1.0) * 100.0)
                } else {
                    "سطح معتبر کافی نیست"
                }

            fun riskReward(target: Double?): String {
                if (current == null || stop == null || target == null || current <= stop) {
                    return "قابل محاسبه نیست"
                }
                val risk = current - stop
                if (risk <= 0.0) return "قابل محاسبه نیست"
                return String.format(java.util.Locale.US, "%.2f", (target - current) / risk)
            }
            Text(
                "این سناریوها نقشهٔ شرطی بر پایهٔ سطوح قیمت‌اند، نه پیش‌بینی قطعی یا احتمال موفقیت.",
                color = StockDetailMuted,
                fontSize = 10.sp,
            )
            Detail(
                "سناریوی صعودی · هدف تکنیکال",
                bullishTarget?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی",
            )
            Detail("بازده تا هدف صعودی", scenarioReturn(bullishTarget))
            Detail("نسبت بازده به ریسک صعودی", riskReward(bullishTarget))
            Detail(
                "سناریوی خنثی · مقاومت نزدیک",
                neutralTarget?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "مقاومت بالاتر معتبری موجود نیست",
            )
            Detail("بازده تا مقاومت", scenarioReturn(neutralTarget))
            Detail(
                "سناریوی نزولی · سطح کنترل ریسک",
                stop?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "حد ریسک موجود نیست",
            )
            Detail(
                "فاصله تا سطح کنترل ریسک",
                if (current != null && stop != null) {
                    stockPercent((stop / current - 1.0) * 100.0)
                } else {
                    "داده ناکافی"
                },
            )
            Detail(
                "شرط تأیید صعود",
                if (candidate.breakoutConfirmed && candidate.compressedBelowResistance) {
                    "شکست مقاومت همراه با تثبیت و حجم"
                } else {
                    "عبور معتبر از مقاومت و تثبیت لازم است"
                },
            )
            Detail(
                "شرط ابطال سناریوی صعود",
                stop?.let { "شکست سطح کنترل ریسک ${stockNumber(BigDecimal.valueOf(it))}" } ?: "پس از دریافت دادهٔ معتبر تعیین می‌شود",
            )
            Detail(
                "افق بررسی",
                if (history.size >= 120) "میان‌مدت · بازبینی با هر دادهٔ جدید" else "نامشخص · تاریخچه کافی نیست",
            )
            Detail(
                "عامل بنیادی کدال",
                quarterly?.let {
                    when (it.analysis.canSlimQuarterlyEpsGrowthPass) {
                        true -> "رشد EPS فصلی بالاتر از ۲۵٪"
                        false -> "رشد EPS فصلی پایین‌تر از ۲۵٪"
                        null -> "رشد EPS قابل ارزیابی نیست"
                    }
                } ?: "اطلاعات بنیادی هنوز دریافت نشده",
            )
            Text(
                "سطوح و شروط با به‌روزرسانی قیمت، تاریخچه و گزارش‌های کدال باید دوباره ارزیابی شوند؛ " +
                    "این خروجی توصیهٔ قطعی خرید یا فروش نیست.",
                color = StockDetailMuted,
                fontSize = 9.sp,
            )
        }
        StockDetailCard("داده‌های تکمیلی") {
            Text(
                "سهامداران عمده و ترکیب صندوق‌ها در این مرحله هنوز از منبع زنده به صفحه متصل نشده‌اند؛ عدد ساختگی نمایش داده نمی‌شود.",
                color = StockDetailMuted,
                fontSize = 10.sp,
            )
        }
        errors.forEach { (section, message) ->
            Text("خطای دریافت $section: $message", color = Color(0xFFF04452), fontSize = 9.sp)
        }
        Text(
            "منبع داده: TSETMC و Codal · آخرین داده‌ها ممکن است با تأخیر بازار منتشر شوند.",
            color = StockDetailMuted,
            fontSize = 9.sp,
        )
    }
}

@Composable
private fun StockDetailCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = StockDetailPanel), shape = RoundedCornerShape(13.dp)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp)
            content()
        }
    }
}

@Composable
private fun Detail(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = StockDetailMuted, fontSize = 10.sp)
        Text(value, color = Color.White, fontSize = 10.sp)
    }
}

@Composable
private fun StockPriceChart(values: List<Float>) {
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        if (values.size < 2) return@Canvas
        val low = values.minOrNull() ?: return@Canvas
        val high = values.maxOrNull() ?: return@Canvas
        val range = (high - low).takeIf { it > 0f } ?: 1f
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = size.width * index / (values.lastIndex).toFloat()
            val y = size.height - ((value - low) / range * (size.height - 12f)) - 6f
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, StockDetailAccent, style = Stroke(width = 3f))
    }
}

private fun stockRsi(
    values: List<Double>,
    period: Int = 14,
): Double? {
    if (values.size <= period) return null
    var gains = 0.0
    var losses = 0.0
    for (index in values.size - period until values.size) {
        val change = values[index] - values[index - 1]
        if (change > 0) gains += change else losses -= change
    }
    if (losses == 0.0) return if (gains > 0.0) 100.0 else null
    val rs = gains / period / (losses / period)
    return 100.0 - 100.0 / (1.0 + rs)
}

private fun stockNumber(value: BigDecimal): String = java.text.DecimalFormat("#,##0.##").format(value)

private fun stockPercent(value: Double): String = (if (value > 0.0) "+" else "") + String.format(java.util.Locale.US, "%.2f%%", value)

private fun stockMoney(value: BigDecimal): String {
    val toman = value.divide(BigDecimal.TEN, 0, java.math.RoundingMode.HALF_UP)
    return java.text.DecimalFormat("#,##0").format(toman) + " تومان"
}
