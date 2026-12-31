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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.tsetmc.TsetmcBestLimitUpdate
import ir.sarmayehyar.data.tsetmc.TsetmcBestLimitsHistoryFeed
import ir.sarmayehyar.domain.AltmanZone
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
    var bestLimitUpdates by remember(candidate.instrumentId) { mutableStateOf<List<TsetmcBestLimitUpdate>?>(null) }
    var bestLimitsHistory by remember(candidate.instrumentId) { mutableStateOf<TsetmcBestLimitsHistoryFeed?>(null) }
    var bestLimitsHistoryLoading by remember(candidate.instrumentId) { mutableStateOf(true) }
    var errors by remember(candidate.instrumentId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember(candidate.instrumentId) { mutableStateOf(true) }
    var codalLoading by remember(candidate.instrumentId) { mutableStateOf(true) }

    LaunchedEffect(candidate.instrumentId) {
        val id = candidate.instrumentId
        val now = Instant.now()
        gateway.fetchBestLimits(id) { result ->
            when (result) {
                is ProviderResult.Success -> bestLimitUpdates = result.value.updates.sortedBy { it.levelNumber }
                is ProviderResult.Failure -> errors = errors + ("عرضه و تقاضا" to result.error.message)
            }
        }
        val orderBookDate =
            candidate.provenance?.clientFlowTradingDate
                ?: LocalDate.now(ZoneId.of("Asia/Tehran"))
        gateway.fetchBestLimitsHistory(id, orderBookDate) { result ->
            when (result) {
                is ProviderResult.Success -> bestLimitsHistory = result.value
                is ProviderResult.Failure -> errors = errors + ("تاریخچه عرضه و تقاضا" to result.error.message)
            }
            bestLimitsHistoryLoading = false
        }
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

    val history = candles.orEmpty().filter { it.volume > 0 }.sortedBy { it.closeTime }
    val rawCloses = history.map { it.close.toDouble() }
    val adjustedCloses = MutableList(rawCloses.size) { 0.0 }
    val adjustedHighs = MutableList(rawCloses.size) { 0.0 }
    var adjustmentFactor = 1.0
    for (index in history.indices.reversed()) {
        adjustedCloses[index] = rawCloses[index] * adjustmentFactor
        adjustedHighs[index] = history[index].high.toDouble() * adjustmentFactor
        if (index > 0) {
            val previousClose = history[index].previousClose?.toDouble()
            val priorRawClose = rawCloses[index - 1]
            if (previousClose != null && previousClose.isFinite() && previousClose > 0.0 && priorRawClose > 0.0) {
                adjustmentFactor *= previousClose / priorRawClose
            }
        }
    }
    val closes = adjustedCloses.filter { it.isFinite() && it > 0.0 }
    val volumes = history.map { it.volume.toDouble() }
    val latest = history.lastOrNull()
    val price = candidate.lastPrice.takeIf { it.isFinite() && it > 0.0 }
    val peak50 = adjustedHighs.takeLast(51).dropLast(1).maxOrNull()
    val peakYear = adjustedHighs.takeLast(240).maxOrNull()

    fun returnAt(period: Int): Double? {
        if (closes.size <= period || price == null) return null
        val base = closes[closes.lastIndex - period]
        return if (base > 0.0) (price / base - 1.0) * 100.0 else null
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
    val recentFlowDate = recentFlow?.tradingDate
    val monthStartDate = recentFlowDate?.minusMonths(1)
    val recentFlowHistory =
        if (recentFlowDate != null && monthStartDate != null) {
            clientHistory.orEmpty().filter { item ->
                !item.tradingDate.isBefore(monthStartDate) && !item.tradingDate.isAfter(recentFlowDate)
            }
        } else {
            emptyList()
        }
    val monthFlow = recentFlowHistory.fold(BigDecimal.ZERO) { acc, item -> acc + item.naturalNetValue }
    val monthLegalFlow = recentFlowHistory.fold(BigDecimal.ZERO) { acc, item -> acc + item.legalNetValue }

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
            StockDetailRow("قیمت آخرین معامله", price?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "ناموجود")
            StockDetailRow("قیمت پایانی", latest?.close?.let(::stockNumber) ?: "ناموجود")
            StockDetailRow("قله ۵۰ جلسه قبل", peak50?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی")
            StockDetailRow("بیشترین قیمت یک‌سال", peakYear?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی")
            StockDetailRow("تعداد سهام", instrument?.totalShares?.let(::stockNumber) ?: "ناموجود")
            StockDetailRow("حجم مبنا", instrument?.baseVolume?.toString() ?: "ناموجود")
            StockDetailRow("گروه صنعت", instrument?.sectorName ?: "ناموجود")
            StockDetailRow("بازار", instrument?.marketTitle ?: "ناموجود")
            StockDetailRow("EPS", instrument?.eps?.let(::stockNumber) ?: "ناموجود")
            StockDetailRow("P/E صنعت", instrument?.sectorPe?.let(::stockNumber) ?: "ناموجود")
            StockDetailRow("P/S", instrument?.priceToSales?.let(::stockNumber) ?: "ناموجود")
            StockDetailRow(
                "دامنه مجاز",
                if (instrument?.minimumPriceLimit != null && instrument?.maximumPriceLimit != null) {
                    "${stockNumber(instrument!!.minimumPriceLimit!!)} تا ${stockNumber(instrument!!.maximumPriceLimit!!)}"
                } else {
                    "ناموجود"
                },
            )
            StockDetailRow("شناسه ISIN", instrument?.isin ?: "ناموجود")
        }
        StockDetailCard("امتیاز شکار · تفکیک ۸ مؤلفه") {
            StockDetailRow("امتیاز کل", "${candidate.score} از ۱۰۰")
            StockDetailRow("برآورد جریان حقیقی · ۲۵٪", stockScore(candidate.breakdown.flow, 25))
            StockDetailRow("روش محاسبهٔ جریان لحظه‌ای", "حجم حقیقی × قیمت جاری؛ مقدار تخمینی")
            StockDetailRow("قدرت حجم · ۱۲٪", stockScore(candidate.breakdown.volume, 12))
            StockDetailRow("قدرت نسبی · ۱۲٪", stockScore(candidate.breakdown.relativeStrength, 12))
            StockDetailRow("کیفیت شکست · ۱۲٪", stockScore(candidate.breakdown.breakout, 12))
            StockDetailRow("مومنتوم RSI و MACD · ۱۲٪", stockScore(candidate.breakdown.rsiMacd, 12))
            StockDetailRow("ایچیموکو · ۱۰٪", stockScore(candidate.breakdown.ichimoku, 10))
            StockDetailRow("ارزش معاملات · ۱۰٪", stockScore(candidate.breakdown.turnover, 10))
            StockDetailRow("بنیادی کدال · ۷٪", stockScore(candidate.breakdown.fundamentalNeutral, 7))
        }
        StockDetailCard("بازده و ریسک قیمت") {
            StockDetailRow("بازده ۱ هفته", returnAt(5)?.let { stockPercent(it) } ?: "داده ناکافی")
            StockDetailRow("بازده ۱ ماه", returnAt(20)?.let { stockPercent(it) } ?: "داده ناکافی")
            StockDetailRow("بازده ۳ ماه", returnAt(60)?.let { stockPercent(it) } ?: "داده ناکافی")
            StockDetailRow("بازده ۶ ماه", returnAt(120)?.let { stockPercent(it) } ?: "داده ناکافی")
            StockDetailRow("بازده ۱ سال", returnAt(240)?.let { stockPercent(it) } ?: "داده ناکافی")
            StockDetailRow("نوسان سالانه‌شده (۶۰ جلسه)", volatility?.let { stockPercent(it) } ?: "داده ناکافی")
            StockDetailRow("بیشترین افت از قله (۱ سال)", if (closes.size >= 20) stockPercent(maxDrawdown * 100.0) else "داده ناکافی")
            StockDetailRow("RSI (۱۴)", rsi?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی")
        }
        StockDetailCard("نمودار قیمت · ۱۲۰ جلسه") {
            if (closes.size >= 2) {
                StockPriceChart(adjustedCloses.takeLast(120).map { it.toFloat() })
            } else {
                Text("برای رسم نمودار، تاریخچه معتبر کافی دریافت نشد.", color = StockDetailMuted, fontSize = 11.sp)
            }
            Text(
                "نمودار بر پایه قیمت‌های دریافتی TSETMC است؛ میانگین‌ها و تعدیل شرکتی در این نما ادعا نشده‌اند.",
                color = StockDetailMuted,
                fontSize = 9.sp,
            )
        }
        StockDetailCard("حجم معاملات · ۱۲۰ جلسه") {
            StockDetailRow("حجم آخرین جلسه", latest?.volume?.toString() ?: "ناموجود")
            StockDetailRow(
                "میانگین ۲۰ جلسه قبل",
                averageVolume20?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "داده ناکافی",
            )
            StockDetailRow(
                "حجم امروز نسبت به میانگین",
                volumeRatio?.let { "${"%.2f".format(java.util.Locale.US, it)} برابر" } ?: "داده ناکافی",
            )
            StockDetailRow("قدرت حجم در امتیاز شکار", stockScore(candidate.breakdown.volume, 12))
            if (volumes.size >= 2) {
                StockVolumeChart(volumes.takeLast(120))
            } else {
                Text("برای رسم نمودار حجم، تاریخچه معتبر کافی دریافت نشد.", color = StockDetailMuted, fontSize = 11.sp)
            }
        }
        StockDetailCard("جریان پول حقیقی و حقوقی · منبع TSETMC") {
            if (recentFlow == null) {
                Text("تاریخچه جریان حقیقی و حقوقی در دسترس نیست.", color = StockDetailMuted, fontSize = 11.sp)
            } else {
                StockDetailRow("تاریخ آخرین داده", recentFlow.tradingDate.toString())
                StockDetailRow("حجم خرید حقیقی", stockNumber(recentFlow.naturalBuyVolume))
                StockDetailRow("حجم فروش حقیقی", stockNumber(recentFlow.naturalSellVolume))
                StockDetailRow("تعداد خریدار / فروشنده حقیقی", "${recentFlow.naturalBuyCount} / ${recentFlow.naturalSellCount}")
                StockDetailRow("خالص خرید حقیقی", stockMoney(recentFlow.naturalNetValue))
                StockDetailRow("قدرت خریدار حقیقی", recentFlow.naturalBuyerPower?.let(::stockNumber) ?: "نامشخص")
                StockDetailRow("حجم خرید حقوقی", stockNumber(recentFlow.legalBuyVolume))
                StockDetailRow("حجم فروش حقوقی", stockNumber(recentFlow.legalSellVolume))
                StockDetailRow("تعداد خریدار / فروشنده حقوقی", "${recentFlow.legalBuyCount} / ${recentFlow.legalSellCount}")
                StockDetailRow("خالص خرید حقوقی", stockMoney(recentFlow.legalNetValue))
                StockDetailRow("خالص پول حقیقی · یک ماه منتهی به آخرین داده", stockMoney(monthFlow))
                StockDetailRow("جریان حقوقی · یک ماه منتهی به آخرین داده", stockMoney(monthLegalFlow))
                if (recentFlowHistory.isNotEmpty()) {
                    Text("روند خالص پول حقیقی در یک ماه اخیر", color = StockDetailMuted, fontSize = 11.sp)
                    StockFlowChart(recentFlowHistory.map { it.naturalNetValue })
                }
            }
        }
        StockDetailCard("عرضه و تقاضا · داده خام Best Limits از TSETMC") {
            val levels = bestLimitUpdates
            if (levels == null) {
                Text("در حال دریافت سطوح عرضه و تقاضا...", color = StockDetailMuted, fontSize = 11.sp)
            } else if (levels.isEmpty()) {
                Text("TSETMC سطح سفارش معتبری برای این نماد برنگرداند.", color = StockDetailMuted, fontSize = 11.sp)
            } else {
                Text(
                    "این پاسخ، به‌تنهایی دفتر سفارش بازسازی‌شده یا صف قطعی نیست؛ " +
                        "فقط سطوح برگشتی منبع نمایش داده می‌شود.",
                    color = StockDetailMuted,
                    fontSize = 10.sp,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("سطح", color = StockDetailMuted, fontSize = 11.sp)
                    Text("خرید · حجم / سفارش / قیمت", color = StockDetailAccent, fontSize = 11.sp)
                    Text("فروش · قیمت / سفارش / حجم", color = Color(0xFFF04452), fontSize = 11.sp)
                }
                levels.forEach { level ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(level.levelNumber.toString(), color = StockDetailMuted, fontSize = 11.sp)
                        Text(
                            listOf(
                                level.buyVolume?.let(::stockNumber) ?: "—",
                                level.buyOrderCount?.toString() ?: "—",
                                level.buyPrice?.let(::stockNumber) ?: "—",
                            ).joinToString(" / "),
                            color = StockDetailAccent,
                            fontSize = 10.sp,
                        )
                        Text(
                            listOf(
                                level.sellPrice?.let(::stockNumber) ?: "—",
                                level.sellOrderCount?.toString() ?: "—",
                                level.sellVolume?.let(::stockNumber) ?: "—",
                            ).joinToString(" / "),
                            color = Color(0xFFF04452),
                            fontSize = 10.sp,
                        )
                    }
                }
                val buyQueue = levels.mapNotNull { it.buyVolume }.fold(BigDecimal.ZERO, BigDecimal::add)
                val sellQueue = levels.mapNotNull { it.sellVolume }.fold(BigDecimal.ZERO, BigDecimal::add)
                StockDetailRow("مجموع حجم سطوح خرید برگشتی", stockNumber(buyQueue))
                StockDetailRow("مجموع حجم سطوح فروش برگشتی", stockNumber(sellQueue))
                val upperLimit = instrument?.maximumPriceLimit
                val lowerLimit = instrument?.minimumPriceLimit
                val buyQueueLevels =
                    levels.filter { level ->
                        upperLimit != null && level.buyPrice?.compareTo(upperLimit) == 0
                    }
                val sellQueueLevels =
                    levels.filter { level ->
                        lowerLimit != null && level.sellPrice?.compareTo(lowerLimit) == 0
                    }
                val buyQueueAtLimit =
                    buyQueueLevels.mapNotNull { it.buyVolume }.fold(BigDecimal.ZERO, BigDecimal::add)
                val sellQueueAtLimit =
                    sellQueueLevels.mapNotNull { it.sellVolume }.fold(BigDecimal.ZERO, BigDecimal::add)
                val buyQueueOrders = buyQueueLevels.sumOf { it.buyOrderCount ?: 0 }
                val sellQueueOrders = sellQueueLevels.sumOf { it.sellOrderCount ?: 0 }
                StockDetailRow(
                    "حجم خرید مشاهده‌شده در سقف · داده خام",
                    if (upperLimit == null) "دامنه قیمت ناموجود" else stockNumber(buyQueueAtLimit),
                )
                StockDetailRow(
                    "تعداد سفارش خرید مشاهده‌شده در سقف",
                    if (upperLimit == null) "نامشخص" else buyQueueOrders.toString(),
                )
                StockDetailRow(
                    "حجم فروش مشاهده‌شده در کف · داده خام",
                    if (lowerLimit == null) "دامنه قیمت ناموجود" else stockNumber(sellQueueAtLimit),
                )
                StockDetailRow(
                    "تعداد سفارش فروش مشاهده‌شده در کف",
                    if (lowerLimit == null) "نامشخص" else sellQueueOrders.toString(),
                )
            }
        }
        StockDetailCard("تاریخچه تغییرات سطوح عرضه و تقاضا · TSETMC") {
            val history = bestLimitsHistory
            when {
                bestLimitsHistoryLoading -> {
                    Text("در حال دریافت تاریخچه روزانه سفارش‌ها...", color = StockDetailMuted, fontSize = 11.sp)
                }
                history == null -> {
                    Text("تاریخچه معتبر عرضه و تقاضا در دسترس نیست.", color = StockDetailMuted, fontSize = 11.sp)
                }
                history.observations.isEmpty() -> {
                    StockDetailRow("تاریخ داده", history.tradingDate.toString())
                    Text(
                        "پنج سطح قابل بازسازی از داده‌های این روز مشاهده نشد؛ عمق دفتر سفارش نامشخص است.",
                        color = StockDetailMuted,
                        fontSize = 11.sp,
                    )
                }
                else -> {
                    StockDetailRow("تاریخ داده", history.tradingDate.toString())
                    Text(
                        "نمای زمانی از تغییرات سطوح مشاهده‌شده است؛ به‌دلیل نبود sequence تأییدشده، " +
                            "Snapshot و عمق کامل دفتر سفارش محسوب نمی‌شود.",
                        color = StockDetailMuted,
                        fontSize = 10.sp,
                    )
                    history.observations.takeLast(8).forEach { observation ->
                        val time =
                            observation.eventTime
                                .atZone(ZoneId.of("Asia/Tehran"))
                                .toLocalTime()
                                .toString()
                        val bid = observation.bestBid
                        val ask = observation.bestAsk
                        StockDetailRow(
                            time,
                            "خرید " + (bid?.buyVolume?.let(::stockNumber) ?: "—") + " @ " +
                                (bid?.buyPrice?.let(::stockNumber) ?: "—") + " · فروش " +
                                (ask?.sellVolume?.let(::stockNumber) ?: "—") + " @ " +
                                (ask?.sellPrice?.let(::stockNumber) ?: "—"),
                        )
                    }
                }
            }
        }
        StockDetailCard("بنیادی · کدال") {
            if (codalLoading) {
                Text("در حال دریافت گزارش‌های کدال...", color = StockDetailMuted, fontSize = 11.sp)
            } else if (quarterly == null) {
                Text("گزارش‌های بنیادی دریافت نشدند.", color = StockDetailMuted, fontSize = 11.sp)
            } else {
                StockDetailRow("وضعیت پوشش", if (quarterly!!.isComplete) "۸ فصل کامل" else "ناقص · ${quarterly!!.reports.size} گزارش")
                StockDetailRow(
                    "رشد EPS سال‌به‌سال",
                    quarterly!!.analysis.latestEpsYearOverYearGrowthPercent
                        ?.let { stockPercent(it.toDouble()) } ?: "نامشخص",
                )
                StockDetailRow("تعداد فصل‌های متوالی", quarterly!!.analysis.consecutiveQuarterCount.toString())
                quarterly!!.financialHealthResult()?.let { health ->
                    StockDetailRow("پیوتروسکی", "${health.piotroskiScore} از ${health.piotroskiKnown} شاخص قابل محاسبه")
                    StockDetailRow(
                        "آلتمن Z″",
                        health.altmanZDoublePrime?.let { String.format(java.util.Locale.US, "%.2f", it) }
                            ?: "داده کافی نیست",
                    )
                    StockDetailRow(
                        "وضعیت آلتمن",
                        when (health.altmanZone) {
                            AltmanZone.SAFE -> "امن"
                            AltmanZone.GREY -> "ناحیه خاکستری"
                            AltmanZone.DISTRESS -> "پرخطر"
                            AltmanZone.UNAVAILABLE -> "داده کافی نیست"
                        },
                    )
                    StockDetailRow("سال مالی تحلیل‌شده", quarterly!!.financialHealthPeriodValue()?.value ?: "نامشخص")
                }
                quarterly!!.searchError?.let { Text("خطای تکمیل جست‌وجو: $it", color = Color(0xFFF04452), fontSize = 10.sp) }
            }
        }
        StockDetailCard("سطوح و وضعیت تکنیکال") {
            StockDetailRow("مقاومت محاسبه‌شده", candidate.resistance?.let { stockNumber(BigDecimal.valueOf(it)) } ?: "نامشخص")
            StockDetailRow("حد ضرر پیشنهادی", stockNumber(BigDecimal.valueOf(candidate.suggestedStopPrice)))
            StockDetailRow("فاصله تا قله ۵۰ جلسه", stockPercent(candidate.gapToPeakPercent))
            StockDetailRow("شکست مقاومت", if (candidate.breakoutConfirmed) "تأیید شده" else "تأیید نشده")
            StockDetailRow("فشردگی زیر مقاومت", if (candidate.compressedBelowResistance) "وجود دارد" else "وجود ندارد")
            StockDetailRow("وضعیت سیگنال", if (candidate.validSignal) "تأیید شرایط شکست" else "نامزد؛ تأیید نشده")
        }
        errors.forEach { (section, message) ->
            Text("خطای دریافت $section: $message", color = Color(0xFFF04452), fontSize = 12.sp)
        }
        Text(
            "منبع داده: TSETMC و Codal · آخرین داده‌ها ممکن است با تأخیر بازار منتشر شوند.",
            color = StockDetailMuted,
            fontSize = 12.sp,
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
            Text(title, color = Color.White, fontSize = 16.sp)
            content()
        }
    }
}

@Composable
private fun StockDetailRow(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f), color = StockDetailMuted, fontSize = 13.sp)
        Text(value, color = Color.White, fontSize = 13.sp)
    }
}

@Composable
private fun StockFlowChart(values: List<BigDecimal>) {
    Canvas(Modifier.fillMaxWidth().height(100.dp)) {
        val numericValues = values.map { it.toDouble() }
        val maximum =
            numericValues.filter { it.isFinite() }.maxOfOrNull { kotlin.math.abs(it) }
                ?.takeIf { it > 0.0 }
                ?: return@Canvas
        val zeroY = size.height / 2f
        drawRect(
            color = StockDetailMuted.copy(alpha = 0.45f),
            topLeft = Offset(0f, zeroY),
            size = Size(size.width, 1f),
        )
        val gap = 3.dp.toPx()
        val barWidth =
            ((size.width - gap * (numericValues.size - 1)) / numericValues.size).coerceAtLeast(1f)
        numericValues.forEachIndexed { index, value ->
            if (!value.isFinite() || value == 0.0) return@forEachIndexed
            val barHeight =
                (size.height * 0.44f * (kotlin.math.abs(value) / maximum).toFloat())
                    .coerceIn(1f, size.height * 0.44f)
            drawRect(
                color = if (value > 0.0) StockDetailAccent else Color(0xFFF04452),
                topLeft =
                    Offset(
                        index * (barWidth + gap),
                        if (value > 0.0) zeroY - barHeight else zeroY,
                    ),
                size = Size(barWidth, barHeight),
            )
        }
    }
}

@Composable
private fun StockVolumeChart(values: List<Double>) {
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val maximum = values.maxOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return@Canvas
        val gap = 2.dp.toPx()
        val barWidth = ((size.width - gap * (values.size - 1)) / values.size).coerceAtLeast(1f)
        values.forEachIndexed { index, value ->
            if (!value.isFinite() || value <= 0.0) return@forEachIndexed
            val barHeight = (size.height * (value / maximum).toFloat()).coerceIn(1f, size.height)
            drawRect(
                color = StockDetailAccent.copy(alpha = 0.72f),
                topLeft = Offset(index * (barWidth + gap), size.height - barHeight),
                size = Size(barWidth, barHeight),
            )
        }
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
    for (index in 1..period) {
        val change = values[index] - values[index - 1]
        gains += change.coerceAtLeast(0.0)
        losses += (-change).coerceAtLeast(0.0)
    }
    gains /= period
    losses /= period
    for (index in period + 1 until values.size) {
        val change = values[index] - values[index - 1]
        gains = (gains * (period - 1) + change.coerceAtLeast(0.0)) / period
        losses = (losses * (period - 1) + (-change).coerceAtLeast(0.0)) / period
    }
    if (gains + losses <= 1e-9) return 50.0
    return 100.0 * gains / (gains + losses)
}

private fun stockScore(
    value: Double,
    weight: Int,
): String {
    return "${(value * weight / 100.0).toInt()} از $weight"
}

private fun stockNumber(value: BigDecimal): String = java.text.DecimalFormat("#,##0.##").format(value)

private fun stockPercent(value: Double): String = (if (value > 0.0) "+" else "") + String.format(java.util.Locale.US, "%.2f%%", value)

private fun stockMoney(value: BigDecimal): String {
    val toman = value.divide(BigDecimal.TEN, 0, java.math.RoundingMode.HALF_UP)
    return java.text.DecimalFormat("#,##0").format(toman) + " تومان"
}
