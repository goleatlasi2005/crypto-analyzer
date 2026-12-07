package com.cryptoanalyzer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val signalPurple = Color(0xFFB68CFF)

@Composable
fun TimeframeSignalTabs(result: ExchangeMultiTimeframeAnalysis) {
    var shortExpanded by remember(result.exchange, result.symbol) {
        mutableStateOf(false)
    }
    var mediumExpanded by remember(result.exchange, result.symbol) {
        mutableStateOf(false)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CombinedSignalDrawer(
            title = "سیگنال ترکیبی کوتاه‌مدت",
            result = result.shortTermSignal,
            expanded = shortExpanded,
            onToggle = { shortExpanded = !shortExpanded },
            exchange = result.exchange
        )
        CombinedSignalDrawer(
            title = "سیگنال ترکیبی میان‌مدت",
            result = result.mediumTermSignal,
            expanded = mediumExpanded,
            onToggle = { mediumExpanded = !mediumExpanded },
            exchange = result.exchange
        )
    }
}

@Composable
private fun CombinedSignalDrawer(
    title: String,
    result: CombinedSignal,
    expanded: Boolean,
    onToggle: () -> Unit,
    exchange: String
) {
    val signalColor = signalColor(result.finalType)
    val signalText = signalText(result.finalType)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF211A32))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, color = signalPurple, fontWeight = FontWeight.Bold)
                    Text(
                        "تایم‌فریم‌ها: ${result.timeframes.joinToString("، ")}",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                }
                Text(if (expanded) "▲" else "▼", color = signalPurple)
            }

            if (expanded) {
                Text("صرافی: $exchange", color = Color.LightGray)
                Text(
                    "سیگنال: $signalText",
                    color = signalColor,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("امتیاز ترکیبی: ${result.averageScore} از ۱۰۰", color = Color.White)
                Text("توافق تایم‌فریم‌ها: ${result.agreementPercent}٪", color = Color.White)

                result.referenceSignal?.let { reference ->
                    Text("قیمت ورود: ${reference.entryPrice}", color = Color.White)
                    Text("حد ضرر: ${reference.stopLoss}", color = Color(0xFFF87171))
                    Text("هدف اول: ${reference.takeProfit1}", color = Color(0xFF4ADE80))
                    Text("هدف دوم: ${reference.takeProfit2}", color = Color(0xFF4ADE80))
                }

                Text("سیگنال‌های هر تایم‌فریم", color = signalPurple, fontWeight = FontWeight.Bold)
                result.timeframeSignals.forEach { frame ->
                    val frameSignal = frame.signal
                    if (frameSignal == null) {
                        Text("${frame.timeframe}: دادهٔ کافی دریافت نشد", color = Color.LightGray)
                    } else {
                        Text(
                            "${frame.timeframe}: ${signalText(frameSignal.type)}  |  امتیاز ${frameSignal.score} از ۹۰",
                            color = signalColor(frameSignal.type),
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

private fun signalText(type: SignalType): String = when (type) {
    SignalType.BUY -> "خرید"
    SignalType.SELL -> "فروش"
    SignalType.HOLD -> "صبر"
}

private fun signalColor(type: SignalType): Color = when (type) {
    SignalType.BUY -> Color(0xFF4ADE80)
    SignalType.SELL -> Color(0xFFF87171)
    SignalType.HOLD -> Color(0xFFFBBF24)
}
