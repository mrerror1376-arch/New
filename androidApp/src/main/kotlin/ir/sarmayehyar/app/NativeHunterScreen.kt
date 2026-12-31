package ir.sarmayehyar.app

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.provider.MarketIndustryIndex
import ir.sarmayehyar.data.provider.MarketInstrumentKind
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.HunterFlowSource
import ir.sarmayehyar.domain.HunterFlowValueBasis
import ir.sarmayehyar.domain.HunterHorizon
import ir.sarmayehyar.domain.HunterMode
import ir.sarmayehyar.domain.HunterRisk
import ir.sarmayehyar.domain.QuarterlyProfitabilityAnalyzer
import ir.sarmayehyar.domain.StockHunterCandidate
import ir.sarmayehyar.domain.StockHunterScoring
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

private enum class HunterScanOrder { TECHNICAL_FIRST, FUNDAMENTAL_FIRST }

internal enum class FundamentalScreenResult { ACCEPTED, BORDERLINE, REJECTED, UNAVAILABLE }

internal fun classifyFundamentalGrowth(
    historyComplete: Boolean,
    epsGrowthPercent: BigDecimal?,
    revenueGrowthPercent: BigDecimal?,
    netProfitGrowthPercent: BigDecimal?,
): FundamentalScreenResult {
    if (!historyComplete) return FundamentalScreenResult.UNAVAILABLE
    val eps = epsGrowthPercent ?: return FundamentalScreenResult.UNAVAILABLE
    val revenue = revenueGrowthPercent ?: return FundamentalScreenResult.UNAVAILABLE
    val netProfit = netProfitGrowthPercent ?: return FundamentalScreenResult.UNAVAILABLE
    if (eps.signum() < 0 && revenue.signum() <= 0 && netProfit.signum() < 0) {
        return FundamentalScreenResult.REJECTED
    }
    return if (
        eps >= QuarterlyProfitabilityAnalyzer.CAN_SLIM_MINIMUM_EPS_GROWTH_PERCENT &&
        revenue.signum() > 0 ||
        eps.signum() > 0 && revenue.signum() > 0 && netProfit.signum() > 0
    ) {
        FundamentalScreenResult.ACCEPTED
    } else {
        FundamentalScreenResult.BORDERLINE
    }
}

private fun classifyFundamentalHistory(history: CodalQuarterlyFinancialHistory): FundamentalScreenResult {
    val analysis = history.analysis
    return classifyFundamentalGrowth(
        historyComplete = history.isComplete,
        epsGrowthPercent = analysis.latestEpsYearOverYearGrowthPercent,
        revenueGrowthPercent = analysis.latestRevenueYearOverYearGrowthPercent,
        netProfitGrowthPercent = analysis.latestNetProfitYearOverYearGrowthPercent,
    )
}

private val HunterPanel = Color(0xFF101010)
private val HunterMuted = Color(0xFF929292)
private val HunterAccent = Color(0xFF00C878)
private val HunterPositive = Color(0xFF00C878)
private val HunterNegative = Color(0xFFF04452)

private fun flowSourceLabel(source: HunterFlowSource): String =
    when (source) {
        HunterFlowSource.CURRENT_CLIENT_TYPE_SNAPSHOT -> "Snapshot فعلی TSETMC"
        HunterFlowSource.DAILY_CLIENT_TYPE_HISTORY -> "تاریخچه روزانه TSETMC"
        HunterFlowSource.UNAVAILABLE -> "نامشخص"
    }

private fun flowValueBasisLabel(valueBasis: HunterFlowValueBasis): String =
    when (valueBasis) {
        HunterFlowValueBasis.PROVIDER_REPORTED -> "ارزش گزارش‌شده"
        HunterFlowValueBasis.ESTIMATED_FROM_VOLUME_AND_PRICE -> "ارزش تخمینی از حجم و قیمت"
        HunterFlowValueBasis.UNAVAILABLE -> "ارزش نامشخص"
    }

@Composable
fun NativeHunterScreen(
    gateway: TsetmcAndroidGateway,
    codalGateway: CodalAndroidGateway,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    var state by remember { mutableStateOf(HunterScanUiState()) }
    var selectedHorizon by remember { mutableStateOf(HunterHorizon.SWING) }
    var selectedRisk by remember { mutableStateOf(HunterRisk.MEDIUM) }
    var selectedMode by remember { mutableStateOf(HunterMode.ALL) }
    var selectedInstrumentKind by remember { mutableStateOf(MarketInstrumentKind.COMMON_STOCK) }
    var selectedScanOrder by remember { mutableStateOf(HunterScanOrder.TECHNICAL_FIRST) }
    var preparingFundamentalFirst by remember { mutableStateOf(false) }
    var fundamentalFirstProgress by remember { mutableStateOf("") }
    var fundamentalFirstError by remember { mutableStateOf<String?>(null) }
    var fundamentalFirstGeneration by remember { mutableStateOf(0L) }
    var industryIndices by remember { mutableStateOf<List<MarketIndustryIndex>>(emptyList()) }
    var selectedIndustryName by remember { mutableStateOf<String?>(null) }
    var industryMenuExpanded by remember { mutableStateOf(false) }
    var quarterlyBySymbol by remember { mutableStateOf<Map<String, CodalQuarterlyFinancialHistory>>(emptyMap()) }
    var quarterlyLoadingSymbols by remember { mutableStateOf<Set<String>>(emptySet()) }
    var quarterlyErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var fundamentalTargets by remember { mutableStateOf<Set<String>>(emptySet()) }
    var fundamentalScanStartedFor by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedForDetails by remember { mutableStateOf<StockHunterCandidate?>(null) }
    var screenActive by remember { mutableStateOf(true) }
    var screenGeneration by remember { mutableStateOf(0L) }
    // Codal responses belong to one scan only; late responses from an older scan must not
    // populate the next scan or silently become its fundamental score.
    var fundamentalDataGeneration by remember { mutableStateOf(0L) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val quarterlyWaiters = remember { mutableMapOf<String, MutableList<(CodalQuarterlyFinancialHistory?) -> Unit>>() }
    var fundamentalMarketWatchTimeout by remember { mutableStateOf<Runnable?>(null) }

    fun cancelFundamentalMarketWatchTimeout() {
        fundamentalMarketWatchTimeout?.let(mainHandler::removeCallbacks)
        fundamentalMarketWatchTimeout = null
    }

    fun loadQuarterlyFinancials(
        symbol: String,
        onFinished: (CodalQuarterlyFinancialHistory?) -> Unit = {},
    ) {
        if (!screenActive) return
        if (symbol in quarterlyLoadingSymbols) {
            quarterlyWaiters.getOrPut(symbol) { mutableListOf() }.add(onFinished)
            return
        }
        quarterlyWaiters[symbol] = mutableListOf(onFinished)
        val lifecycleGeneration = screenGeneration
        val requestGeneration = fundamentalDataGeneration
        quarterlyLoadingSymbols = quarterlyLoadingSymbols + symbol
        quarterlyErrors = quarterlyErrors - symbol
        // Never leave an older fundamental snapshot visible as if it were the result
        // of this refresh. A failed refresh must leave an explicit error, not stale data.
        quarterlyBySymbol = quarterlyBySymbol - symbol
        try {
            codalGateway.loadQuarterlyFinancials(symbol) { response ->
                // A callback from a previous screen lifecycle must not overwrite
                // state after this screen has been disposed and later re-entered.
                if (screenActive && screenGeneration == lifecycleGeneration &&
                    fundamentalDataGeneration == requestGeneration
                ) {
                    quarterlyLoadingSymbols = quarterlyLoadingSymbols - symbol
                    when (response) {
                        is ProviderResult.Success -> {
                            val history = response.value
                            quarterlyBySymbol = quarterlyBySymbol + (symbol to history)
                            quarterlyWaiters.remove(symbol).orEmpty().forEach { it(history) }
                            val epsGrowth =
                                history.takeIf { it.isComplete }
                                    ?.analysis
                                    ?.latestEpsYearOverYearGrowthPercent
                                    ?.toDouble()
                            val rescored =
                                state.candidates.map { candidate ->
                                    if (candidate.symbol == symbol) {
                                        StockHunterScoring.applyFundamentalScore(candidate, epsGrowth)
                                    } else {
                                        candidate
                                    }
                                }.sortedWith(
                                    compareByDescending<StockHunterCandidate> { it.score }
                                        .thenByDescending { it.turnoverRial },
                                )
                            state = state.copy(candidates = rescored)
                        }
                        is ProviderResult.Failure -> {
                            quarterlyErrors = quarterlyErrors + (symbol to response.error.message)
                            quarterlyWaiters.remove(symbol).orEmpty().forEach { it(null) }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            if (screenActive && screenGeneration == lifecycleGeneration &&
                fundamentalDataGeneration == requestGeneration
            ) {
                quarterlyLoadingSymbols = quarterlyLoadingSymbols - symbol
                quarterlyErrors = quarterlyErrors + (symbol to "شروع درخواست کدال ناموفق بود")
                quarterlyWaiters.remove(symbol).orEmpty().forEach { it(null) }
            }
        }
    }
    var progress by remember { mutableStateOf("") }
    val controller =
        remember(gateway) {
            HunterScanController(
                gateway,
                onState = { state = it },
                onProgress = { done, total -> progress = "$done از $total" },
            )
                .also {
                    it.parallelism = 6
                    it.allowClosedMarket = true
                }
        }
    LaunchedEffect(gateway) {
        gateway.fetchIndustryIndices { result ->
            if (result is ProviderResult.Success) {
                industryIndices = result.value.distinctBy { it.name }.sortedBy { it.name }
            }
        }
    }

    fun beginTechnicalScan(allowedSymbols: Set<String>? = null) {
        controller.fundamentalFirstAllowedSymbols = allowedSymbols
        controller.horizon = selectedHorizon
        controller.risk = selectedRisk
        controller.mode = selectedMode
        controller.selectedInstrumentKind = selectedInstrumentKind
        controller.selectedIndustryName = selectedIndustryName
        controller.scan()
    }

    fun startHunterScan() {
        cancelFundamentalMarketWatchTimeout()
        fundamentalDataGeneration++
        quarterlyBySymbol = emptyMap()
        quarterlyLoadingSymbols = emptySet()
        quarterlyErrors = emptyMap()
        fundamentalTargets = emptySet()
        fundamentalScanStartedFor = emptySet()
        fundamentalFirstError = null
        fundamentalFirstProgress = ""
        if (selectedScanOrder == HunterScanOrder.TECHNICAL_FIRST || selectedInstrumentKind != MarketInstrumentKind.COMMON_STOCK) {
            fundamentalFirstGeneration++
            preparingFundamentalFirst = false
            beginTechnicalScan()
            return
        }
        val token = ++fundamentalFirstGeneration
        preparingFundamentalFirst = true
        state = HunterScanUiState()
        fundamentalFirstProgress = "دریافت فهرست کامل نمادهای بازار..."
        val requestCompleted = AtomicBoolean(false)
        lateinit var marketWatchTimeout: Runnable
        marketWatchTimeout =
            Runnable {
                if (requestCompleted.compareAndSet(false, true) &&
                    screenActive && token == fundamentalFirstGeneration
                ) {
                    if (fundamentalMarketWatchTimeout === marketWatchTimeout) {
                        fundamentalMarketWatchTimeout = null
                    }
                    preparingFundamentalFirst = false
                    fundamentalFirstError = "مهلت دریافت فهرست بازار به پایان رسید؛ اسکن بنیادی اجرا نشد."
                }
            }
        fundamentalMarketWatchTimeout = marketWatchTimeout
        mainHandler.postDelayed(marketWatchTimeout, 25_000L)
        try {
            gateway.fetchMarketWatch(MarketWatchQuery(showTraded = false)) { marketResult ->
                if (!requestCompleted.compareAndSet(false, true)) return@fetchMarketWatch
                mainHandler.removeCallbacks(marketWatchTimeout)
                if (fundamentalMarketWatchTimeout === marketWatchTimeout) {
                    fundamentalMarketWatchTimeout = null
                }
                if (!screenActive || token != fundamentalFirstGeneration) return@fetchMarketWatch
                when (marketResult) {
                    is ProviderResult.Failure -> {
                        preparingFundamentalFirst = false
                        fundamentalFirstError = "دریافت فهرست بازار ناموفق بود: " + marketResult.error.message
                    }
                    is ProviderResult.Success -> {
                        val symbols =
                            marketResult.value.filter { it.instrumentKind == MarketInstrumentKind.COMMON_STOCK }
                                .map { it.symbol.trim() }
                                .filter(String::isNotBlank)
                                .distinct()
                        if (symbols.isEmpty()) {
                            preparingFundamentalFirst = false
                            fundamentalFirstError = "فهرست بازار خالی است؛ غربال بنیادی اجرا نشد."
                            return@fetchMarketWatch
                        }
                        fundamentalTargets = symbols.toSet()
                        fundamentalScanStartedFor = symbols.toSet()
                        var next = 0
                        var active = 0
                        var completed = 0
                        var accepted = 0
                        var borderline = 0
                        var rejected = 0
                        var unavailable = 0
                        val allowed = linkedSetOf<String>()
                        lateinit var pump: () -> Unit
                        pump = {
                            if (screenActive && token == fundamentalFirstGeneration) {
                                while (active < 3 && next < symbols.size) {
                                    val symbol = symbols[next++]
                                    active++
                                    loadQuarterlyFinancials(symbol) { history ->
                                        if (screenActive && token == fundamentalFirstGeneration) {
                                            active--
                                            completed++
                                            val screeningResult =
                                                history?.let(::classifyFundamentalHistory)
                                                    ?: FundamentalScreenResult.UNAVAILABLE
                                            when (screeningResult) {
                                                FundamentalScreenResult.ACCEPTED -> {
                                                    accepted++
                                                    allowed.add(symbol)
                                                }
                                                FundamentalScreenResult.BORDERLINE -> {
                                                    borderline++
                                                    allowed.add(symbol)
                                                }
                                                FundamentalScreenResult.REJECTED -> rejected++
                                                FundamentalScreenResult.UNAVAILABLE -> {
                                                    unavailable++
                                                    // Unknown Codal data is not a negative fundamental verdict.
                                                    // Keep the symbol eligible for technical analysis, but report it separately.
                                                    allowed.add(symbol)
                                                }
                                            }
                                            fundamentalFirstProgress =
                                                "غربال بنیادی: $completed از ${symbols.size} · " +
                                                "قبول $accepted · مرزی $borderline · رد $rejected · نامشخص $unavailable"
                                            if (completed == symbols.size && active == 0) {
                                                preparingFundamentalFirst = false
                                                beginTechnicalScan(allowed)
                                            } else {
                                                pump()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        pump()
                    }
                }
            }
        } catch (_: Exception) {
            if (requestCompleted.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(marketWatchTimeout)
                if (fundamentalMarketWatchTimeout === marketWatchTimeout) {
                    fundamentalMarketWatchTimeout = null
                }
                preparingFundamentalFirst = false
                fundamentalFirstError = "شروع دریافت فهرست بازار ناموفق بود؛ اسکن بنیادی اجرا نشد."
            }
        }
    }
    DisposableEffect(controller) {
        screenGeneration += 1
        screenActive = true
        onDispose {
            cancelFundamentalMarketWatchTimeout()
            fundamentalFirstGeneration++
            fundamentalDataGeneration++
            screenActive = false
            screenGeneration += 1
            quarterlyLoadingSymbols = emptySet()
            quarterlyWaiters.clear()
            controller.dispose()
        }
    }

    // Stage 3: retrieve eight-quarter Codal fundamentals for every symbol that
    // survived the technical prefilter and reached Stage 2, not only final ranked rows.
    // Requests remain bounded and there is no fixed 35-symbol cap.
    LaunchedEffect(
        state.loading,
        state.fundamentalSymbols,
        quarterlyBySymbol,
        quarterlyErrors,
        quarterlyLoadingSymbols,
        fundamentalScanStartedFor,
    ) {
        if (state.loading) {
            fundamentalTargets = emptySet()
            fundamentalScanStartedFor = emptySet()
        } else {
            val symbols = state.fundamentalSymbols.filter(String::isNotBlank).toSet()
            fundamentalTargets = symbols
            val active = quarterlyLoadingSymbols.count { it in symbols }
            val capacity = (3 - active).coerceAtLeast(0)
            val pending =
                symbols.filterNot {
                    it in fundamentalScanStartedFor || it in quarterlyBySymbol || it in quarterlyErrors
                }.take(capacity)
            if (pending.isNotEmpty()) {
                fundamentalScanStartedFor = fundamentalScanStartedFor + pending
                pending.forEach(::loadQuarterlyFinancials)
            }
        }
    }

    LaunchedEffect(state.candidates, quarterlyBySymbol) {
        if (state.candidates.isNotEmpty() && quarterlyBySymbol.isNotEmpty()) {
            val rescored =
                state.candidates.map { candidate ->
                    val epsGrowth =
                        quarterlyBySymbol[candidate.symbol]
                            ?.takeIf { it.isComplete }
                            ?.analysis
                            ?.latestEpsYearOverYearGrowthPercent
                            ?.toDouble()
                    if (epsGrowth != null) {
                        StockHunterScoring.applyFundamentalScore(candidate, epsGrowth)
                    } else {
                        candidate
                    }
                }.sortedWith(
                    compareByDescending<StockHunterCandidate> { it.score }
                        .thenByDescending { it.turnoverRial },
                )
            if (rescored != state.candidates) state = state.copy(candidates = rescored)
        }
    }

    if (selectedForDetails != null) {
        NativeStockDetailsScreen(
            candidate = selectedForDetails!!,
            gateway = gateway,
            codalGateway = codalGateway,
            onBack = { selectedForDetails = null },
        )
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onBack,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF262626)),
                ) {
                    Text("بازگشت", color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text("شکار سهم", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = HunterPanel),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Text("شکار سهم", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("فیلتر صنعت", color = HunterMuted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Box {
                            Button(
                                onClick = { industryMenuExpanded = true },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292929)),
                            ) {
                                Text(selectedIndustryName ?: "همه صنایع", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            DropdownMenu(
                                expanded = industryMenuExpanded,
                                onDismissRequest = { industryMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("همه صنایع") },
                                    onClick = {
                                        selectedIndustryName = null
                                        industryMenuExpanded = false
                                    },
                                )
                                industryIndices.forEach { industry ->
                                    DropdownMenuItem(
                                        text = { Text(industry.name) },
                                        onClick = {
                                            selectedIndustryName = industry.name
                                            industryMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    HunterDropdownSelector(
                        title = "گروه ابزار",
                        selectedLabel =
                            when (selectedInstrumentKind) {
                                MarketInstrumentKind.COMMON_STOCK -> "سهام عادی"
                                MarketInstrumentKind.OPTION -> "اختیار معامله"
                                MarketInstrumentKind.PREEMPTIVE_RIGHT -> "حق‌تقدم"
                                MarketInstrumentKind.OTHER -> "سایر"
                            },
                        options =
                            buildList {
                                add(MarketInstrumentKind.COMMON_STOCK to "سهام عادی")
                                if ((state.availableInstrumentCounts[MarketInstrumentKind.OPTION] ?: 0) > 0) {
                                    add(
                                        MarketInstrumentKind.OPTION to
                                            "اختیار معامله (${state.availableInstrumentCounts[MarketInstrumentKind.OPTION]})",
                                    )
                                }
                                if ((state.availableInstrumentCounts[MarketInstrumentKind.PREEMPTIVE_RIGHT] ?: 0) > 0) {
                                    add(
                                        MarketInstrumentKind.PREEMPTIVE_RIGHT to
                                            "حق‌تقدم (${state.availableInstrumentCounts[MarketInstrumentKind.PREEMPTIVE_RIGHT]})",
                                    )
                                }
                            },
                        onSelected = { selectedInstrumentKind = it },
                    )
                    HunterDropdownSelector(
                        title = "افق شکار",
                        selectedLabel =
                            listOf(
                                HunterHorizon.SHORT to "کوتاه‌مدت",
                                HunterHorizon.SWING to "میان‌مدت",
                                HunterHorizon.POSITIONAL to "بلندمدت",
                            ).first { it.first == selectedHorizon }.second,
                        options =
                            listOf(
                                HunterHorizon.SHORT to "کوتاه‌مدت",
                                HunterHorizon.SWING to "میان‌مدت",
                                HunterHorizon.POSITIONAL to "بلندمدت",
                            ),
                        onSelected = { selectedHorizon = it },
                    )
                    HunterDropdownSelector(
                        title = "ریسک",
                        selectedLabel =
                            listOf(
                                HunterRisk.LOW to "کم",
                                HunterRisk.MEDIUM to "متوسط",
                                HunterRisk.HIGH to "زیاد",
                            ).first { it.first == selectedRisk }.second,
                        options =
                            listOf(
                                HunterRisk.LOW to "کم",
                                HunterRisk.MEDIUM to "متوسط",
                                HunterRisk.HIGH to "زیاد",
                            ),
                        onSelected = { selectedRisk = it },
                    )
                    HunterDropdownSelector(
                        title = "ترتیب اجرا",
                        selectedLabel =
                            if (selectedScanOrder == HunterScanOrder.TECHNICAL_FIRST) "تکنیکال‌اول" else "بنیادی‌اول",
                        options =
                            listOf(
                                HunterScanOrder.TECHNICAL_FIRST to "تکنیکال‌اول",
                                HunterScanOrder.FUNDAMENTAL_FIRST to "بنیادی‌اول",
                            ),
                        onSelected = { selectedScanOrder = it },
                    )
                    HunterDropdownSelector(
                        title = "نوع شکار",
                        selectedLabel =
                            listOf(
                                HunterMode.ALL to "همه نمادها",
                                HunterMode.NEAR_SUPPORT to "نزدیک حمایت",
                                HunterMode.NEAR_RESISTANCE to "نزدیک مقاومت",
                            ).first { it.first == selectedMode }.second,
                        options =
                            listOf(
                                HunterMode.ALL to "همه نمادها",
                                HunterMode.NEAR_SUPPORT to "نزدیک حمایت",
                                HunterMode.NEAR_RESISTANCE to "نزدیک مقاومت",
                            ),
                        onSelected = { selectedMode = it },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { startHunterScan() },
                            enabled = !state.loading && !preparingFundamentalFirst,
                            colors = ButtonDefaults.buttonColors(containerColor = HunterAccent),
                        ) {
                            if (state.loading || preparingFundamentalFirst) {
                                CircularProgressIndicator(
                                    modifier = Modifier.padding(end = 7.dp),
                                    color = Color(0xFF08110E),
                                    strokeWidth = 2.dp,
                                )
                            }
                            Text(
                                if (preparingFundamentalFirst) {
                                    "در حال غربال بنیادی..."
                                } else if (state.loading) {
                                    "در حال اسکن..."
                                } else {
                                    "شروع اسکن"
                                },
                                color = Color(0xFF08110E),
                            )
                        }
                        if (state.loading || preparingFundamentalFirst) {
                            Button(onClick = {
                                cancelFundamentalMarketWatchTimeout()
                                fundamentalFirstGeneration++
                                fundamentalDataGeneration++
                                preparingFundamentalFirst = false
                                quarterlyLoadingSymbols = emptySet()
                                fundamentalTargets = emptySet()
                                fundamentalScanStartedFor = emptySet()
                                controller.invalidate()
                            }) { Text("توقف") }
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (state.loading) {
                                "در حال ارزیابی: $progress"
                            } else {
                                "ارزیابی: ${state.evaluatedCount} · رد: ${state.skippedCount}"
                            },
                            color = HunterMuted,
                            fontSize = 12.sp,
                        )
                    }
                    fundamentalFirstError?.let { Text(it, color = HunterNegative, fontSize = 13.sp) }
                    state.error?.let { Text(it, color = HunterNegative, fontSize = 13.sp) }
                    if (preparingFundamentalFirst || fundamentalFirstProgress.isNotBlank()) {
                        Text(fundamentalFirstProgress, color = HunterMuted, fontSize = 12.sp)
                    }
                    if (!state.loading) {
                        Text(
                            "مرحله ۱ تکنیکال: ${state.technicalCandidateCount} نامزد · " +
                                "جریان پول معتبر: ${state.flowEvaluatedCount} از ${state.technicalCandidateCount}",
                            color = HunterMuted,
                            fontSize = 12.sp,
                        )
                        Text(
                            "کندل: خطای دریافت ${state.candleRequestFailureCount} · " +
                                "سابقه ناکافی ${state.insufficientCandleHistoryCount} · " +
                                "سری نامعتبر ${state.invalidCandleSeriesCount} · " +
                                "قیمت/ارزش نامعتبر ${state.invalidMarketDataCount} · " +
                                "رد واقعی تکنیکال ${state.technicalRejectedCount}",
                            color =
                                if (state.candleRequestFailureCount > 0 || state.invalidCandleSeriesCount > 0) {
                                    HunterNegative
                                } else {
                                    HunterMuted
                                },
                            fontSize = 11.sp,
                        )
                        state.candleRequestFailureDetail?.let { detail ->
                            Text("نمونه خطای دریافت کندل: $detail", color = HunterNegative, fontSize = 11.sp)
                        }
                    }
                    if (!state.loading && fundamentalTargets.isNotEmpty()) {
                        val finished =
                            fundamentalTargets.count {
                                it in quarterlyBySymbol || it in quarterlyErrors
                            }
                        Text(
                            "مرحله ۳ · بنیادی Codal: $finished از ${fundamentalTargets.size} نماد",
                            color = if (finished == fundamentalTargets.size) HunterPositive else HunterMuted,
                            fontSize = 12.sp,
                        )
                    }
                    if (state.closedMarket) {
                        Text(
                            "امروز هنوز معامله‌ای نیست؛ نتایج بر اساس آخرین روز معاملاتی است.",
                            color = HunterMuted,
                            fontSize = 13.sp,
                        )
                    }
                    state.receivedAt?.let {
                        Text("زمان دریافت پیش‌اسکن: ${formatTimestamp(it)}", color = HunterMuted, fontSize = 12.sp)
                    }
                }
            }
        }

        if (state.candidates.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("نماد و امتیاز", color = HunterMuted, fontSize = 12.sp)
                    Text("فاصله تا قله", color = HunterMuted, fontSize = 12.sp)
                    Text("RSI", color = HunterMuted, fontSize = 12.sp)
                }
            }
            items(state.candidates, key = { it.instrumentId.value }) { candidate ->
                HunterCandidateRow(
                    candidate = candidate,
                    intraday = state.intradayByInstrument[candidate.instrumentId.value].orEmpty(),
                    quarterlyHistory = quarterlyBySymbol[candidate.symbol],
                    quarterlyLoading = candidate.symbol in quarterlyLoadingSymbols,
                    quarterlyError = quarterlyErrors[candidate.symbol],
                    onLoadQuarterly = { loadQuarterlyFinancials(candidate.symbol) },
                    onOpenDetails = { selectedForDetails = candidate },
                )
            }
        } else if (!state.loading && state.error == null) {
            item {
                Text(
                    if (state.universeCount > 0) {
                        "اسکن ${state.universeCount} نماد بازار کامل شد؛ هیچ نامزدی برای نمایش باقی نماند."
                    } else {
                        "برای شروع، دکمه اسکن را بزن."
                    },
                    color = HunterMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
    }
}

@Composable
private fun <T> HunterDropdownSelector(
    title: String,
    selectedLabel: String,
    options: List<Pair<T, String>>,
    onSelected: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = HunterMuted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Box {
            Button(
                onClick = { expanded = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292929)),
            ) {
                Text("$selectedLabel  ▾", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(
                        text = { Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold) },
                        onClick = {
                            onSelected(value)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HunterCandidateRow(
    candidate: StockHunterCandidate,
    intraday: Map<CandleInterval, HunterIntradayIntervalSummary>,
    quarterlyHistory: CodalQuarterlyFinancialHistory?,
    quarterlyLoading: Boolean,
    quarterlyError: String?,
    onLoadQuarterly: () -> Unit,
    onOpenDetails: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = HunterPanel), shape = RoundedCornerShape(12.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(candidate.symbol, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (candidate.validSignal) "تأیید شرایط شکست" else "نامزد؛ سیگنال تأیید نشده",
                        color = if (candidate.validSignal) HunterPositive else HunterMuted,
                        fontSize = 13.sp,
                    )
                }
                Text("امتیاز ${candidate.score}", color = HunterAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        candidate.nearSupport -> "نزدیک حمایت"
                        candidate.nearResistance -> "نزدیک مقاومت"
                        candidate.support != null && candidate.resistance != null -> "بین حمایت و مقاومت"
                        else -> "سطح معتبر کافی نیست"
                    },
                    color = if (candidate.nearSupport || candidate.nearResistance) HunterAccent else HunterMuted,
                    fontSize = 12.sp,
                )
                Text("  ${formatDecimal(candidate.rsi14)}", color = HunterMuted, fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Detail("قدرت خریدار", candidate.buyerPower?.let { formatDecimal(it) } ?: "—")
                Detail("حجم نسبی", formatDecimal(candidate.volumeRatio))
                Detail("امتیاز بنیادی · ۲۵٪", formatDecimal(candidate.breakdown.fundamentalNeutral))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Detail("بازده ۱ هفته", candidate.returnOneWeekPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
                Detail("بازده ۱ ماه", candidate.returnOneMonthPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Detail("بازده ۳ ماه", candidate.returnThreeMonthsPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
                Detail("بازده ۶ ماه", candidate.returnSixMonthsPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Detail("حمایت", candidate.support?.let { formatToman(it) } ?: "نامشخص")
                Detail("مقاومت", candidate.resistance?.let { formatToman(it) } ?: "نامشخص")
                Detail("حد ضرر", formatToman(candidate.suggestedStopPrice))
            }
            Text(
                when {
                    candidate.nearSupport -> "موقعیت: نزدیک حمایت"
                    candidate.nearResistance -> "موقعیت: نزدیک مقاومت"
                    candidate.support != null && candidate.resistance != null -> "موقعیت: بین حمایت و مقاومت"
                    else -> "موقعیت: سطح معتبر کافی نیست"
                },
                color = if (candidate.nearSupport || candidate.nearResistance) HunterAccent else HunterMuted,
                fontSize = 12.sp,
            )
            Text(
                "ارزش معاملات: ${formatToman(candidate.turnoverRial)} تومان · " +
                    "پول حقیقی خالص: ${formatToman(candidate.netIndividualMoneyRial)} تومان",
                color = HunterMuted,
                fontSize = 13.sp,
            )
            candidate.provenance?.let { provenance ->
                Text(
                    "دریافت بازار: ${formatTimestamp(provenance.marketWatchReceivedAt)} · " +
                        "کندل: ${formatTimestamp(provenance.candlesReceivedAt)}",
                    color = HunterMuted,
                    fontSize = 13.sp,
                )
                Text(
                    "جریان حقیقی: ${provenance.clientFlowTradingDate?.toString() ?: "نامشخص"} · " +
                        "منبع: ${flowSourceLabel(provenance.clientFlowSource)} · " +
                        "${flowValueBasisLabel(provenance.clientFlowValueBasis)} · " +
                        "دریافت: ${formatTimestamp(provenance.clientFlowReceivedAt)}",
                    color = HunterMuted,
                    fontSize = 13.sp,
                )
            }
            Text("دلایل رتبه‌بندی", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            candidate.decisionExplanation.positiveFactors.forEach { factor ->
                Text("• " + factor, color = HunterPositive, fontSize = 12.sp)
            }
            candidate.decisionExplanation.riskFactors.forEach { factor ->
                Text("• " + factor, color = HunterMuted, fontSize = 12.sp)
            }
            Text("شرایط ابطال سناریو", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            candidate.decisionExplanation.invalidationConditions.forEach { condition ->
                Text("• " + condition, color = HunterNegative, fontSize = 12.sp)
            }
            Text(
                "امتیاز رتبه‌بندی جمع‌بندی مؤلفه‌هاست؛ به‌تنهایی سیگنال خرید یا تضمین بازده نیست.",
                color = HunterMuted,
                fontSize = 11.sp,
            )
            Text("تحلیل مستقل درون‌روزی", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            listOf(
                CandleInterval.FIVE_MINUTES to "۵ دقیقه · ۱ روز معاملاتی",
                CandleInterval.ONE_HOUR to "۱ ساعت · ۲ روز معاملاتی",
                CandleInterval.THREE_HOURS to "۳ ساعت · ۳ روز معاملاتی",
            ).forEach { (interval, label) ->
                val summary = intraday[interval]
                val status =
                    when {
                        summary == null -> "در انتظار داده"
                        summary.sufficientHistory ->
                            "پوشش ${summary.tradingSessionCount}/${summary.requiredTradingSessions} جلسه · " +
                                "${summary.candleCount} کندل"
                        else ->
                            summary.message ?: "پوشش جلسات ناکافی · ${summary.candleCount} کندل"
                    }
                val indicators =
                    summary?.let {
                        "RSI: ${it.rsi14?.let(::formatDecimal) ?: "—"} · " +
                            "EMA20: ${it.ema20?.let(::formatDecimal) ?: "—"} · " +
                            "VWAP20: ${it.vwap20?.let(::formatDecimal) ?: "—"}"
                    } ?: "شاخص‌ها پس از دریافت داده محاسبه می‌شوند"
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "$label · $status",
                        color = if (summary?.sufficientHistory == true) HunterPositive else HunterMuted,
                        fontSize = 13.sp,
                    )
                    Text(indicators, color = HunterMuted, fontSize = 13.sp)
                    summary?.receivedAt?.let { Text("دریافت: ${formatTimestamp(it)}", color = HunterMuted, fontSize = 12.sp) }
                }
            }
            Button(
                onClick = onOpenDetails,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF17382D)),
            ) { Text("جزئیات کامل سهم", color = Color.White, fontSize = 12.sp) }
            Button(
                onClick = onLoadQuarterly,
                enabled = !quarterlyLoading,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF262626)),
            ) {
                if (quarterlyLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 7.dp),
                        color = HunterAccent,
                        strokeWidth = 2.dp,
                    )
                }
                Text(
                    if (quarterlyLoading) {
                        "دریافت گزارش‌های کدال..."
                    } else if (quarterlyHistory != null) {
                        "به‌روزرسانی تحلیل بنیادی کدال"
                    } else {
                        "تحلیل بنیادی از کدال"
                    },
                    color = Color.White,
                    fontSize = 12.sp,
                )
            }
            quarterlyError?.let { Text("خطای کدال: $it", color = HunterNegative, fontSize = 13.sp) }
            quarterlyHistory?.let { history ->
                val analysis = history.analysis
                val epsGrowth = analysis.latestEpsYearOverYearGrowthPercent
                val epsStatus =
                    when (analysis.canSlimQuarterlyEpsGrowthPass) {
                        true -> "رشد EPS بالاتر از آستانه ۲۵٪"
                        false -> "رشد EPS کمتر از آستانه ۲۵٪"
                        null -> "رشد EPS قابل ارزیابی نیست"
                    }
                Text(
                    "بنیادی کدال · ${if (history.isComplete) "تاریخچهٔ ۸ فصل کامل" else "داده ناقص / نیازمند بررسی"} · " +
                        "${history.reports.size} گزارش",
                    color = if (history.isComplete) HunterPositive else HunterMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "آخرین دوره: ${history.displayReports.lastOrNull()?.periodEnd?.value ?: "—"} · " +
                        "دریافت: ${formatTimestamp(history.receivedAt)}",
                    color = HunterMuted,
                    fontSize = 13.sp,
                )
                Detail("رشد EPS فصل اخیر نسبت به سال قبل", epsGrowth?.let { "${formatDecimal(it.toDouble())}٪" } ?: "نامشخص")
                Text(
                    epsStatus,
                    color =
                        when (analysis.canSlimQuarterlyEpsGrowthPass) {
                            true -> HunterPositive
                            false -> HunterNegative
                            null -> HunterMuted
                        },
                    fontSize = 13.sp,
                )
                history.financialHealthResult()?.let { health ->
                    Detail("پیوتروسکی", "${health.piotroskiScore} از ${health.piotroskiKnown}")
                    Detail(
                        "آلتمن Z″",
                        health.altmanZDoublePrime?.let { formatDecimal(it) } ?: "داده کافی نیست",
                    )
                }
                Text(
                    "فصل‌های متوالی: ${analysis.consecutiveQuarterCount} · " +
                        "شیت ناموفق: ${history.failedSheetCount} · صفحات جست‌وجو: ${history.searchPagesRead}",
                    color = HunterMuted,
                    fontSize = 13.sp,
                )
                history.displayReports.filter { it.sheetFailure != null }.forEach { report ->
                    Text(
                        "${report.periodEnd.value}: ${report.sheetFailure}",
                        color = HunterNegative,
                        fontSize = 12.sp,
                    )
                }
                history.searchError?.let { Text("تکمیل جست‌وجو: $it", color = HunterNegative, fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun Detail(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = HunterMuted, fontSize = 13.sp)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

private fun formatToman(valueRial: Double): String {
    val toman = BigDecimal.valueOf(valueRial).divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP)
    return DecimalFormat("#,###").format(toman)
}

private fun formatDecimal(value: Double): String = DecimalFormat("0.00").format(value)

private fun formatPercent(value: Double): String = (if (value > 0.0) "+" else "") + formatDecimal(value) + "٪"

private val hunterTehranZone: ZoneId = ZoneId.of("Asia/Tehran")
private val hunterTimestampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun formatTimestamp(value: Instant): String = hunterTimestampFormat.withZone(hunterTehranZone).format(value)
