package com.softtrack.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Цвет счётчика: спокойно, пока далеко от лимита, теплеет к лимиту и краснеет при превышении. */
@Composable
fun limitColor(count: Int, limit: Int, p: Palette): Color {
    val target = when {
        limit <= 0 || count == 0 -> p.accent
        count > limit -> p.danger
        count == limit -> Color(0xFFFF9F5A)
        count * 2 >= limit -> Color(0xFFE8C468)
        else -> p.accent
    }
    val c by animateColorAsState(target, label = "limit-color")
    return c
}

fun limitText(count: Int, limit: Int): String = when {
    count == 0 -> "Сегодня чисто. Лимит: $limit"
    count < limit -> "Сегодня $count из $limit"
    count == limit -> "Лимит исчерпан: $count из $limit"
    else -> "Сверх лимита на ${count - limit}"
}

@Composable
private fun RoundButton(label: String, p: Palette, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(p.panel2).border(1.dp, p.line, CircleShape)
            .then(if (enabled) Modifier.bounceClick(onClick) else Modifier),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (enabled) p.ink else p.muted.copy(alpha = 0.4f), fontSize = 20.sp, fontWeight = FontWeight.Medium) }
}

/** Компактный счётчик «− N +». */
@Composable
fun CountStepper(count: Int, limit: Int, p: Palette, onCount: (Int) -> Unit) {
    val col = limitColor(count, limit, p)
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundButton("−", p, count > 0) { onCount(count - 1) }
        AnimatedContent(
            targetState = count, label = "count",
            transitionSpec = {
                if (targetState > initialState) (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
                else (slideInVertically { -it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut())
            },
            modifier = Modifier.width(40.dp)
        ) { n ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("$n", color = col, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            }
        }
        RoundButton("+", p, true) { onCount(count + 1) }
    }
}

/** Вредная привычка со счётчиком и максимумом в день. */
@Composable
fun LimitRow(h: Habit, count: Int, p: Palette, onCount: (Int) -> Unit, modifier: Modifier = Modifier) {
    val col = limitColor(count, h.dailyLimit, p)
    val frac by animateFloatAsState(
        if (h.dailyLimit <= 0) 0f else (count.toFloat() / h.dailyLimit).coerceIn(0f, 1f), label = "limit-frac"
    )
    Panel(p, modifier, pad = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HabitAvatar(h, p, 40.dp, Modifier.padding(end = 12.dp))
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(h.title, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = p.font)
                Text(limitText(count, h.dailyLimit), color = if (count > h.dailyLimit) p.danger else p.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
            CountStepper(count, h.dailyLimit, p, onCount)
        }
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(p.line)) {
            Box(Modifier.fillMaxWidth(frac).height(5.dp).clip(CircleShape).background(col))
        }
    }
}
