package ir.sarmayehyar.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ShellBackground = Color(0xFF050505)
private val ShellPanel = Color(0xFF101010)
private val ShellBorder = Color(0xFF262626)
private val ShellMuted = Color(0xFF929292)
private val ShellText = Color(0xFFF4F4F4)
private val ShellAccent = Color(0xFF00C878)

@Composable
fun NativeAppShell(
    gateway: TsetmcAndroidGateway,
    codalGateway: CodalAndroidGateway,
) {
    var selectedTool by remember { mutableStateOf<String?>(null) }

    val baseDensity = LocalDensity.current
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Rtl,
        LocalTextStyle provides MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
        LocalDensity provides Density(baseDensity.density, (baseDensity.fontScale * 1.12f).coerceAtMost(1.35f)),
    ) {
        Column(Modifier.fillMaxSize().background(ShellBackground).statusBarsPadding().navigationBarsPadding()) {
            TickerBar()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (selectedTool) {
                    "analysis" ->
                        ToolPanel("تحلیل نماد", onBack = { selectedTool = null }) {
                            NativeBourseScreen(gateway, codalGateway)
                        }
                    "hunt" ->
                        ToolPanel("شکار سهم", onBack = { selectedTool = null }) {
                            NativeHunterScreen(gateway, codalGateway)
                        }
                    "suggest" ->
                        ToolPanel("پیشنهادها", onBack = { selectedTool = null }) {
                            FeatureContent(
                                "پیشنهادهای معاملاتی",
                                "تجمیع نتایج دیده‌بان، رادار سقف و آپر؛ بدون ساخت سیگنال از داده ناقص یا قدیمی.",
                                "مرحله توسعه",
                            )
                        }
                    "watchlist" ->
                        ToolPanel("دیده‌بان و هشدار", onBack = { selectedTool = null }) {
                            TsetmcMarketWatchScreen(gateway, watchlistOnly = true)
                        }
                    "marketmap" ->
                        ToolPanel("نقشه حرارتی بازار", onBack = { selectedTool = null }) {
                            TsetmcMarketWatchScreen(gateway, watchlistOnly = false)
                        }
                    "industry" ->
                        ToolPanel("صنایع و شاخص‌های صنعت", onBack = { selectedTool = null }) {
                            NativeIndustryIndicesCard(gateway)
                        }
                    "upper" ->
                        ToolPanel("آپر", onBack = { selectedTool = null }) {
                            NativeAperScreen(gateway)
                        }
                    "combined" ->
                        ToolPanel("تحلیل ترکیبی نماد", onBack = { selectedTool = null }) {
                            FeatureContent(
                                "بنیاد + رادار سقف",
                                "نمای یکپارچه تحلیل بنیادی و مقاومت‌های قیمتی برای نماد انتخابی.",
                                "مرحله توسعه",
                            )
                        }
                    else -> BourseHome(onOpenTool = { selectedTool = it })
                }
            }
        }
    }
}

private data class ToolItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val icon: String,
)

@Composable
private fun BourseHome(onOpenTool: (String) -> Unit) {
    val tools =
        listOf(
            ToolItem("hunt", "شکار سهم", "اسکن و امتیازدهی فرصت‌ها", "⌕"),
            ToolItem("suggest", "پیشنهادها", "ترکیب نتایج ابزارها", "✧"),
            ToolItem("watchlist", "دیده‌بان و هشدار", "قیمت نمادها و هشدارها", "☆"),
            ToolItem("marketmap", "نقشه بازار", "نمای حرارتی معاملات", "▦"),
            ToolItem("industry", "صنایع", "شاخص‌ها و قدرت نسبی صنایع", "▤"),
            ToolItem("upper", "آپر", "اسکن نزدیک قله‌های قیمتی", "↗"),
            ToolItem("combined", "تحلیل ترکیبی نماد", "بنیاد + رادار سقف", "⌘"),
            ToolItem("analysis", "تحلیل نماد", "جست‌وجو، تابلو و داده‌ها", "⌇"),
        )

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = ShellPanel,
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, ShellBorder),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("میز ابزار بورس", color = ShellText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "برای ورود به هر ابزار، کارت مربوط را انتخاب کن.",
                    color = ShellMuted,
                    fontSize = 13.sp,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tools.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { item ->
                        ToolTile(item, Modifier.weight(1f)) { onOpenTool(item.key) }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ToolTile(
    item: ToolItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(112.dp),
        color = ShellPanel,
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, ShellBorder),
        shadowElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Surface(
                color = Color(0xFF151515),
                shape = RoundedCornerShape(12.dp),
            ) {
                Box(Modifier.padding(horizontal = 11.dp, vertical = 7.dp)) {
                    Text(item.icon, color = ShellText, fontSize = 20.sp)
                }
            }
            Text(item.title, color = ShellText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(item.subtitle, color = ShellMuted, fontSize = 13.sp, maxLines = 2, lineHeight = 13.sp)
        }
    }
}

@Composable
private fun ToolPanel(
    title: String,
    onBack: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().background(ShellBackground).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (onBack != null) {
                Surface(
                    onClick = onBack,
                    color = ShellPanel,
                    shape = RoundedCornerShape(9.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, ShellBorder),
                ) {
                    Text(
                        "→ بازگشت",
                        color = ShellText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    )
                }
            }
            Text(title, color = ShellText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

@Composable
private fun FeatureContent(
    title: String,
    description: String,
    status: String,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = ShellPanel,
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, ShellBorder),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, color = ShellText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(description, color = ShellMuted, fontSize = 14.sp, lineHeight = 21.sp)
                Text(status, color = ShellAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
