
package com.cryptoanalyzer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TimeframeSignalTabs(result: ExchangeMultiTimeframeAnalysis) {
    var sectionExpanded by remember(result.exchange, result.symbol) {
        mutableStateOf(false)
    }

    var selectedTimeframe by remember(result.exchange, result.symbol) {
        mutableStateOf("1h")
    }

    var reasonsExpanded by remember(
        result.exchange,
        result.symbol,
        selectedTimeframe
    ) {
        mutableStateOf(false)
    }

    val selectedFrame = result.timeframeSignals
        .firstOrNull { it.timeframe == selectedTimeframe }
    val selectedSignal = selectedFrame?.signal
    val lastCandleDateTime = selectedFrame?.lastCandleTime?.let { timestamp ->
        SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
    }

    val signalColor = when (selectedSignal?.type) {
        SignalType.BUY -> Color(0xFF4ADE80)
        SignalType.SELL -> Color(0xFFF87171)
        SignalType.HOLD -> Color(0xFFFBBF24)
        null -> Color.LightGray
    }

    val signalText = when (selectedSignal?.type) {
        SignalType.BUY -> "خرید"
        SignalType.SELL -> "فروش"
        SignalType.HOLD -> "نگهداری"
        null -> "داده کافی نیست"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    sectionExpanded = !sectionExpanded
                }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "سیگنال اختصاصی هر تایم‌فریم",
                color = Color(0xFFB68CFF),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                if (sectionExpanded) "▲" else "▼",
                color = Color(0xFFB68CFF),
                fontSize = 18.sp
            )
        }

        if (sectionExpanded) {
            listOf(
                listOf("5m", "15m", "30m"),
                listOf("1h", "4h", "1d")
            ).forEach { rowFrames ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowFrames.forEach { frame ->
                        FilterChip(
                            selected = selectedTimeframe == frame,
                            onClick = { selectedTimeframe = frame },
                            label = { Text(frame) }
                        )
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = Color(0xFF211A32)
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "$selectedTimeframe - سیگنال ${result.exchange}",
                        color = Color(0xFFB68CFF),
                        fontWeight = FontWeight.Bold
                    )

                    if (lastCandleDateTime != null) {
                        Text(
                            "آخرین کندل بسته‌شده مبنای سیگنال: $lastCandleDateTime",
                            color = Color.LightGray,
                            fontSize = 12.sp
                        )
                    }

                    if (selectedSignal == null) {
                        Text(
                            "برای این تایم‌فریم داده کافی دریافت نشده است.",
                            color = Color.LightGray
                        )
                    } else {
                        Text(
                            "سیگنال: $signalText",
                            color = signalColor,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            "امتیاز: ${selectedSignal.score} از ۹۰",
                            color = Color.White
                        )

                        Text(
                            if (selectedSignal.type == SignalType.HOLD) {
                                "قیمت مرجع: ${selectedSignal.entryPrice}"
                            } else {
                                "نقطه ورود: ${selectedSignal.entryPrice}"
                            },
                            color = Color.White
                        )

                        selectedSignal.stopLoss?.let { stopLoss ->
                            Text("حد ضرر: $stopLoss", color = Color(0xFFF87171))
                        }

                        selectedSignal.takeProfit1?.let { target ->
                            Text("هدف اول: $target", color = Color(0xFF4ADE80))
                        }

                        selectedSignal.takeProfit2?.let { target ->
                            Text("هدف دوم: $target", color = Color(0xFF4ADE80))
                        }

                        if (selectedSignal.reasons.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        reasonsExpanded = !reasonsExpanded
                                    }
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "دلایل سیگنال",
                                    color = Color(0xFFB68CFF),
                                    fontWeight = FontWeight.Bold
                                )

                                Text(
                                    if (reasonsExpanded) "▲" else "▼",
                                    color = Color(0xFFB68CFF)
                                )
                            }

                            if (reasonsExpanded) {
                                selectedSignal.reasons.forEach { reason ->
                                    Text(
                                        "• $reason",
                                        color = Color.LightGray,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
