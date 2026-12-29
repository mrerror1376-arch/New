package ir.sarmayehyar.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketIndustryIndex
import ir.sarmayehyar.data.provider.MarketIndustryIndexPoint
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.tsetmc.TsetmcEndpoints
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat

private val IndustryPanel = Color(0xFF101010)
private val IndustryMuted = Color(0xFF929292)
private val IndustryAccent = Color(0xFF00C878)
private val IndustryNegative = Color(0xFFF04452)

@Composable
fun NativeIndustryIndicesCard(gateway: TsetmcAndroidGateway) {
    var indices by remember { mutableStateOf<List<MarketIndustryIndex>>(emptyList()) }
    var selected by remember { mutableStateOf<MarketIndustryIndex?>(null) }
    var industryHistory by remember { mutableStateOf<List<MarketIndustryIndexPoint>>(emptyList()) }
    var benchmarkHistory by remember { mutableStateOf<List<MarketIndustryIndexPoint>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var historyLoading by remember { mutableStateOf(false) }
    var pendingHistory by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }

    fun loadIndices() {
        loading = true
        error = null
        gateway.fetchIndustryIndices { result ->
            loading = false
            when (result) {
                is ProviderResult.Success -> indices = result.value
                is ProviderResult.Failure -> error = "دریافت فهرست شاخص‌ها ناموفق بود"
            }
        }
    }

    fun loadHistory(index: MarketIndustryIndex) {
        selected = index
        industryHistory = emptyList()
        benchmarkHistory = emptyList()
        error = null
        historyLoading = true
        pendingHistory = 2
        gateway.fetchIndustryIndexHistory(index.instrumentCode) { result ->
            when (result) {
                is ProviderResult.Success -> industryHistory = result.value
                is ProviderResult.Failure -> error = "تاریخچه شاخص صنعت دریافت نشد"
            }
            pendingHistory -= 1
            if (pendingHistory == 0) historyLoading = false
        }
        val benchmarkCode =
            if (index.marketFlow == 2) {
                TsetmcEndpoints.IFB_MAIN_INDEX_CODE
            } else {
                TsetmcEndpoints.TSE_MAIN_INDEX_CODE
            }
        gateway.fetchIndustryIndexHistory(benchmarkCode) { result ->
            when (result) {
                is ProviderResult.Success -> benchmarkHistory = result.value
                is ProviderResult.Failure -> error = "تاریخچه شاخص کل بازار دریافت نشد"
            }
            pendingHistory -= 1
            if (pendingHistory == 0) historyLoading = false
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = IndustryPanel),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("قدرت صنعت · شاخص‌های رسمی TSETMC", color = Color.White, fontSize = 16.sp)
            Text(
                "فهرست خودکار شاخص‌های صنعتی و زیرصنعتی موجود در بورس و فرابورس؛ بدون محدودیت به ۱۰ گروه انتخابی.",
                color = IndustryMuted,
                fontSize = 12.sp,
            )
            Button(onClick = { loadIndices() }, enabled = !loading) {
                if (loading) CircularProgressIndicator(color = IndustryAccent, strokeWidth = 2.dp)
                Text(if (loading) "در حال دریافت..." else "دریافت همه شاخص‌های صنعت")
            }
            error?.let { Text(it, color = IndustryNegative, fontSize = 12.sp) }
            if (indices.isNotEmpty()) {
                Text("تعداد شاخص‌های صنعتی/زیرصنعتی: ${indices.size}", color = IndustryMuted, fontSize = 12.sp)
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(indices, key = { it.instrumentCode }) { index ->
                        Button(onClick = { loadHistory(index) }, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(index.name, color = Color.White, fontSize = 12.sp)
                                Text(
                                    index.changePercent?.let { formatIndustryPercent(it) } ?: "تغییر ناموجود",
                                    color =
                                        index.changePercent?.let {
                                            if (it.signum() >= 0) IndustryAccent else IndustryNegative
                                        } ?: IndustryMuted,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }
            selected?.let { index ->
                Text("قدرت نسبی: ${index.name}", color = Color.White, fontSize = 13.sp)
                if (historyLoading) {
                    CircularProgressIndicator(color = IndustryAccent, strokeWidth = 2.dp)
                } else if (industryHistory.isNotEmpty() && benchmarkHistory.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IndustryPeriod("۱ ماه", relativeReturn(industryHistory, benchmarkHistory, 21), Modifier.weight(1f))
                        IndustryPeriod("۳ ماه", relativeReturn(industryHistory, benchmarkHistory, 63), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IndustryPeriod("۶ ماه", relativeReturn(industryHistory, benchmarkHistory, 126), Modifier.weight(1f))
                        IndustryPeriod("۱ سال", relativeReturn(industryHistory, benchmarkHistory, 252), Modifier.weight(1f))
                    }
                    Text(
                        "قدرت نسبی = بازده شاخص صنعت منهای بازده شاخص کل همان بازار، بر حسب واحد درصد. " +
                            "در نبود سابقه کافی، مقدار نمایش داده نمی‌شود.",
                        color = IndustryMuted,
                        fontSize = 13.sp,
                    )
                } else if (!historyLoading) {
                    Text("برای این صنعت یا شاخص کل، تاریخچه معتبر کافی دریافت نشد.", color = IndustryMuted, fontSize = 13.sp)
                }
            }
            Text(
                "منبع قیمت و تاریخچه: TSETMC · جریان پول و breadth هنوز در این کارت محاسبه نشده‌اند.",
                color = IndustryMuted,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun IndustryPeriod(
    label: String,
    value: Double?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = IndustryMuted, fontSize = 13.sp)
        Text(
            value?.let { formatIndustryPercent(BigDecimal.valueOf(it)) } ?: "داده ناکافی",
            color = value?.let { if (it >= 0.0) IndustryAccent else IndustryNegative } ?: IndustryMuted,
            fontSize = 13.sp,
        )
    }
}

private fun relativeReturn(
    industry: List<MarketIndustryIndexPoint>,
    benchmark: List<MarketIndustryIndexPoint>,
    sessions: Int,
): Double? {
    val industryReturn = periodReturn(industry, sessions) ?: return null
    val benchmarkReturn = periodReturn(benchmark, sessions) ?: return null
    return industryReturn - benchmarkReturn
}

private fun periodReturn(
    points: List<MarketIndustryIndexPoint>,
    sessions: Int,
): Double? {
    if (points.size <= sessions) return null
    val latest = points.last().value
    val base = points[points.lastIndex - sessions].value
    if (base.signum() <= 0) return null
    return latest.divide(base, 12, RoundingMode.HALF_UP)
        .subtract(BigDecimal.ONE)
        .multiply(BigDecimal.valueOf(100))
        .toDouble()
}

private fun formatIndustryPercent(value: BigDecimal): String {
    val prefix = if (value.signum() > 0) "+" else ""
    return prefix + DecimalFormat("0.00").format(value) + "٪"
}
