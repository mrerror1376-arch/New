package ir.sarmayehyar.app

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.domain.PortfolioAsset
import ir.sarmayehyar.domain.PortfolioAssetType
import ir.sarmayehyar.domain.PortfolioValuator
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

private val PortfolioBackground = Color(0xFF050505)
private val PortfolioPanel = Color(0xFF101010)
private val PortfolioBorder = Color(0xFF262626)
private val PortfolioMuted = Color(0xFF929292)
private val PortfolioText = Color(0xFFF4F4F4)
private val PortfolioAccent = Color(0xFF00C878)
private const val PORTFOLIO_PREFS = "sarmayehyar_portfolio"
private const val PORTFOLIO_KEY = "assets_v1"

@Composable
fun NativePortfolioScreen() {
    val context = LocalContext.current
    val assets =
        remember(context) {
            mutableStateListOf<PortfolioAsset>().apply { addAll(loadPortfolioAssets(context)) }
        }
    var showAddDialog by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    val valuation = remember(assets.toList()) { PortfolioValuator.evaluate(assets.toList()) }

    Column(
        modifier =
            Modifier.fillMaxSize().background(PortfolioBackground)
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = PortfolioPanel),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, PortfolioBorder),
        ) {
            Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ارزش روز دارایی‌ها", color = PortfolioMuted, fontSize = 11.sp)
                Text(
                    "${formatToman(valuation.totalMarketValueRial)} تومان",
                    color = PortfolioText,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                val pnl = valuation.unrealizedProfitLossRial
                Text(
                    "سود و زیان دارایی‌های دارای قیمت خرید و قیمت روز: ${formatToman(pnl)} تومان",
                    color = if (pnl.signum() >= 0) PortfolioAccent else Color(0xFFF04452),
                    fontSize = 11.sp,
                )
                Text(
                    "قیمت‌گذاری دستی · ${valuation.valuedAssetCount} دارایی قیمت‌دار · " +
                        "${valuation.unpricedAssetCount} بدون قیمت روز",
                    color = PortfolioMuted,
                    fontSize = 10.sp,
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("دارایی‌ها", color = PortfolioText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Button(
                onClick = {
                    formError = null
                    showAddDialog = true
                },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = PortfolioAccent,
                        contentColor = Color(0xFF08110E),
                    ),
                shape = RoundedCornerShape(10.dp),
            ) { Text("افزودن دارایی", fontSize = 11.sp) }
        }

        if (assets.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = PortfolioPanel),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    "هنوز دارایی ثبت نشده است. از «افزودن دارایی» شروع کن.",
                    color = PortfolioMuted,
                    modifier = Modifier.padding(16.dp),
                    fontSize = 12.sp,
                )
            }
        } else {
            assets.forEach { asset ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = PortfolioPanel),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PortfolioBorder),
                ) {
                    Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(asset.title, color = PortfolioText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(asset.type.displayName(), color = PortfolioMuted, fontSize = 10.sp)
                            }
                            TextButton(onClick = {
                                assets.remove(asset)
                                savePortfolioAssets(context, assets)
                            }) { Text("حذف", color = Color(0xFFF04452), fontSize = 10.sp) }
                        }
                        val row = valuation.assets.firstOrNull { it.assetId == asset.id }
                        Text(
                            "ارزش روز: ${row?.marketValueRial?.let(::formatToman) ?: "نامشخص"} تومان",
                            color = PortfolioText,
                            fontSize = 11.sp,
                        )
                        Text(
                            "بهای تمام‌شده: ${row?.costBasisRial?.let(::formatToman) ?: "نامشخص"} تومان",
                            color = PortfolioMuted,
                            fontSize = 10.sp,
                        )
                        row?.unrealizedProfitLossRial?.let {
                            Text(
                                "سود/زیان: ${formatToman(it)} تومان",
                                color = if (it.signum() >= 0) PortfolioAccent else Color(0xFFF04452),
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showAddDialog) {
        PortfolioAddDialog(
            error = formError,
            onDismiss = { showAddDialog = false },
            onAdd = { title, type, quantity, averageBuy, currentPrice ->
                try {
                    val parsedQuantity =
                        if (type == PortfolioAssetType.CASH) {
                            BigDecimal.ONE
                        } else {
                            parsePortfolioDecimal(quantity)
                                ?: throw IllegalArgumentException("مقدار دارایی را وارد کن")
                        }
                    val parsedCurrent = parsePortfolioDecimal(currentPrice)
                    val parsedAverage = parsePortfolioDecimal(averageBuy)
                    if (type != PortfolioAssetType.CASH && parsedQuantity.signum() <= 0) {
                        throw IllegalArgumentException("مقدار دارایی باید بیشتر از صفر باشد")
                    }
                    if (type == PortfolioAssetType.CASH && parsedCurrent == null) {
                        throw IllegalArgumentException("موجودی نقد را وارد کن")
                    }
                    if (parsedCurrent != null && parsedCurrent.signum() <= 0) {
                        throw IllegalArgumentException("قیمت باید بیشتر از صفر باشد")
                    }
                    if (parsedAverage != null && parsedAverage.signum() <= 0) {
                        throw IllegalArgumentException("میانگین خرید باید بیشتر از صفر باشد")
                    }
                    val asset =
                        PortfolioAsset(
                            id = UUID.randomUUID().toString(),
                            title = title.trim().ifBlank { type.displayName() },
                            type = type,
                            quantity = parsedQuantity,
                            averageBuyPriceRial = parsedAverage?.multiply(BigDecimal.TEN),
                            currentUnitPriceRial = parsedCurrent?.multiply(BigDecimal.TEN),
                        )
                    assets.add(asset)
                    savePortfolioAssets(context, assets)
                    showAddDialog = false
                    formError = null
                } catch (error: IllegalArgumentException) {
                    formError = error.message ?: "اطلاعات واردشده معتبر نیست"
                } catch (_: Exception) {
                    formError = "ذخیره دارایی انجام نشد"
                }
            },
        )
    }
}

@Composable
private fun PortfolioAddDialog(
    error: String?,
    onDismiss: () -> Unit,
    onAdd: (String, PortfolioAssetType, String, String, String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(PortfolioAssetType.STOCK) }
    var quantity by remember { mutableStateOf("1") }
    var averageBuy by remember { mutableStateOf("") }
    var currentPrice by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن دارایی", color = PortfolioText) },
        text = {
            Column(
                Modifier.fillMaxWidth().height(430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("نوع دارایی", color = PortfolioMuted, fontSize = 10.sp)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    PortfolioAssetType.values().toList().chunked(3).forEach { group ->
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            group.forEach { option ->
                                TextButton(onClick = { type = option }) {
                                    Text(
                                        option.displayName(),
                                        color = if (type == option) PortfolioAccent else PortfolioMuted,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("نام دارایی / نماد") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (type != PortfolioAssetType.CASH) {
                    OutlinedTextField(
                        value = quantity,
                        onValueChange = { quantity = it },
                        label = { Text("تعداد / مقدار") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        "برای وجه نقد، مقدار واردشده در قیمت روز همان موجودی نقدی است.",
                        color = PortfolioMuted,
                        fontSize = 10.sp,
                    )
                }
                OutlinedTextField(
                    value = averageBuy,
                    onValueChange = { averageBuy = it },
                    label = { Text("میانگین خرید هر واحد (تومان، اختیاری)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = currentPrice,
                    onValueChange = { currentPrice = it },
                    label = {
                        Text(
                            if (type == PortfolioAssetType.CASH) {
                                "موجودی نقد (تومان)"
                            } else {
                                "قیمت روز هر واحد (تومان، اختیاری)"
                            },
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (type != PortfolioAssetType.CASH && currentPrice.isBlank()) {
                    Text(
                        "می‌توانی دارایی را بدون قیمت روز ثبت کنی و بعداً قیمتش را وارد کنی.",
                        color = PortfolioMuted,
                        fontSize = 10.sp,
                    )
                }
                error?.let { Text(it, color = Color(0xFFF04452), fontSize = 10.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(title, type, quantity, averageBuy, currentPrice) }) {
                Text("ثبت", color = PortfolioAccent)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف", color = PortfolioMuted) } },
        containerColor = PortfolioPanel,
        titleContentColor = PortfolioText,
        textContentColor = PortfolioText,
    )
}

private fun PortfolioAssetType.displayName(): String =
    when (this) {
        PortfolioAssetType.STOCK -> "سهام"
        PortfolioAssetType.FUND -> "صندوق"
        PortfolioAssetType.GOLD -> "طلا"
        PortfolioAssetType.CURRENCY -> "ارز"
        PortfolioAssetType.CASH -> "وجه نقد"
    }

private fun parsePortfolioDecimal(input: String): BigDecimal? {
    val normalized =
        input.trim()
            .replace("٫", ".").replace("٬", "").replace(",", "")
            .map { ch ->
                when (ch) {
                    in '۰'..'۹' -> '0' + (ch - '۰')
                    in '٠'..'٩' -> '0' + (ch - '٠')
                    else -> ch
                }
            }.joinToString("")
    if (normalized.isBlank()) return null
    return normalized.toBigDecimalOrNull()
}

private fun formatToman(valueRial: BigDecimal): String =
    valueRial.divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()

private fun loadPortfolioAssets(context: Context): List<PortfolioAsset> {
    val raw =
        context.getSharedPreferences(PORTFOLIO_PREFS, Context.MODE_PRIVATE)
            .getString(PORTFOLIO_KEY, null) ?: return emptyList()
    val array =
        try {
            JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }
    val loaded = mutableListOf<PortfolioAsset>()
    for (index in 0 until array.length()) {
        val item = array.optJSONObject(index) ?: continue
        try {
            loaded +=
                PortfolioAsset(
                    id = item.getString("id"),
                    title = item.getString("title"),
                    type = PortfolioAssetType.valueOf(item.getString("type")),
                    quantity = BigDecimal(item.getString("quantity")),
                    averageBuyPriceRial =
                        item.optString("averageBuyPriceRial")
                            .takeIf { it.isNotBlank() && it != "null" }
                            ?.let(::BigDecimal),
                    currentUnitPriceRial =
                        item.optString("currentUnitPriceRial")
                            .takeIf { it.isNotBlank() && it != "null" }
                            ?.let(::BigDecimal),
                )
        } catch (_: Exception) {
            // Skip a malformed row without discarding the user's other saved assets.
        }
    }
    return loaded
}

private fun savePortfolioAssets(
    context: Context,
    assets: List<PortfolioAsset>,
) {
    val array = JSONArray()
    assets.forEach { asset ->
        array.put(
            JSONObject().apply {
                put("id", asset.id)
                put("title", asset.title)
                put("type", asset.type.name)
                put("quantity", asset.quantity.toPlainString())
                put("averageBuyPriceRial", asset.averageBuyPriceRial?.toPlainString())
                put("currentUnitPriceRial", asset.currentUnitPriceRial?.toPlainString())
            },
        )
    }
    context.getSharedPreferences(PORTFOLIO_PREFS, Context.MODE_PRIVATE)
        .edit().putString(PORTFOLIO_KEY, array.toString()).apply()
}
