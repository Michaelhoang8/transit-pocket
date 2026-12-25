package ca.transitpocket

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val SignFont =
    FontFamily(Font(R.font.sign_bold, FontWeight.Bold), Font(R.font.sign_black, FontWeight.Black))
val TextFont =
    FontFamily(
        Font(R.font.sofia_medium, FontWeight.Medium),
        Font(R.font.sofia_heavy, FontWeight.ExtraBold),
    )

val Amber = Color(0xFFFFC22E)
private val Ink = Color(0xFF14213A)
private val Glass = Color(0xFFCDEBFA)

/** The two train lines and the MAX buses have colours of their own. Every other bus is red. */
fun lineColor(route: String): Color =
    when (route) {
        "201" -> Color(0xFFE0262D)
        "202" -> Color(0xFF0F62C9)
        "MG" -> Color(0xFF2B9A3F)
        "MO" -> Color(0xFFF07D1A)
        "MY" -> Color(0xFFE5AC00)
        "MT" -> Color(0xFF0B9C97)
        "MP" -> Color(0xFF7B3FA8)
        else -> Color(0xFFC92A3B)
    }

fun isTrain(route: String) = route == "201" || route == "202"

/** One departure, drawn as the bus or train itself. It drives in the first time it's shown. */
@Composable
fun Vehicle(route: String, headsign: String, order: Int, modifier: Modifier = Modifier) {
    var arrived by rememberSaveable { mutableStateOf(false) }
    val away = remember { Animatable(if (arrived) 0f else 1f) }
    LaunchedEffect(Unit) {
        away.animateTo(0f, tween(700, delayMillis = 70 * minOf(order, 7), FastOutSlowInEasing))
        arrived = true
    }
    val paint = lineColor(route)
    val train = isTrain(route)
    val wire = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .graphicsLayer { translationX = away.value * size.width * 1.2f }
            .drawBehind { if (train) train(paint, wire, away.value) else bus(paint, away.value) }
            .padding(start = 44.dp, end = 10.dp, top = if (train) 22.dp else 10.dp, bottom = 46.dp)
    ) {
        Row(
            Modifier.fillMaxWidth()
                .background(Ink, RoundedCornerShape(5.dp))
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                route,
                fontFamily = SignFont,
                fontWeight = FontWeight.Black,
                fontSize = 30.sp,
                lineHeight = 30.sp,
                color = Amber,
            )
            Text(
                headsign,
                fontFamily = SignFont,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                lineHeight = 20.sp,
                color = Amber,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun DrawScope.windows(from: Float, to: Float, top: Float, high: Float) {
    val gap = 5.dp.toPx()
    val count = ((to - from) / 38.dp.toPx()).toInt().coerceAtLeast(1)
    val wide = (to - from - gap * (count - 1)) / count
    repeat(count) {
        drawRoundRect(
            Glass,
            Offset(from + it * (wide + gap), top),
            Size(wide, high),
            CornerRadius(4.dp.toPx()),
        )
    }
}

private fun DrawScope.wheel(x: Float, turn: Float) {
    val r = 11.dp.toPx()
    val at = Offset(x, size.height - r)
    drawCircle(Ink, r, at)
    drawCircle(Color(0xFFDDE3EA), r * .5f, at)
    val angle = turn * 40f
    val spoke = Offset(kotlin.math.cos(angle), kotlin.math.sin(angle)) * (r * .42f)
    drawLine(Ink, at - spoke, at + spoke, 2.dp.toPx())
}

private fun DrawScope.bus(paint: Color, away: Float) {
    val floor = size.height - 9.dp.toPx()
    drawRoundRect(paint, Offset.Zero, Size(size.width, floor), CornerRadius(12.dp.toPx()))
    drawRoundRect(
        Glass,
        Offset(5.dp.toPx(), 10.dp.toPx()),
        Size(30.dp.toPx(), floor - 34.dp.toPx()),
        CornerRadius(7.dp.toPx()),
    )
    val top = floor - 34.dp.toPx()
    windows(44.dp.toPx(), size.width - 10.dp.toPx(), top, 17.dp.toPx())
    drawRect(Color.White, Offset(0f, floor - 12.dp.toPx()), Size(size.width, 3.dp.toPx()))
    drawCircle(Amber, 4.dp.toPx(), Offset(7.dp.toPx(), floor - 17.dp.toPx()))
    wheel(52.dp.toPx(), away)
    wheel(size.width - 48.dp.toPx(), away)
}

private fun DrawScope.train(paint: Color, wire: Color, away: Float) {
    val roof = 12.dp.toPx()
    val floor = size.height - 9.dp.toPx()
    val nose = 34.dp.toPx()
    val arm = Offset(size.width * .62f, 0f)
    drawLine(wire, Offset(0f, 1.dp.toPx()), Offset(size.width * 2, 1.dp.toPx()), 1.5.dp.toPx())
    drawLine(wire, arm, arm + Offset(-9.dp.toPx(), roof * .5f), 2.dp.toPx())
    drawLine(wire, arm + Offset(-9.dp.toPx(), roof * .5f), arm + Offset(0f, roof), 2.dp.toPx())
    val body =
        Path().apply {
            moveTo(nose, roof)
            lineTo(size.width, roof)
            lineTo(size.width, floor)
            lineTo(4.dp.toPx(), floor)
            quadraticTo(-5.dp.toPx(), floor - 14.dp.toPx(), 6.dp.toPx(), floor - 34.dp.toPx())
            quadraticTo(14.dp.toPx(), roof, nose, roof)
            close()
        }
    drawPath(body, paint)
    val glass =
        Path().apply {
            moveTo(nose + 3.dp.toPx(), roof + 8.dp.toPx())
            lineTo(nose + 3.dp.toPx(), floor - 24.dp.toPx())
            lineTo(9.dp.toPx(), floor - 24.dp.toPx())
            quadraticTo(14.dp.toPx(), roof + 10.dp.toPx(), nose + 3.dp.toPx(), roof + 8.dp.toPx())
            close()
        }
    drawPath(glass, Glass)
    windows(44.dp.toPx(), size.width - 10.dp.toPx(), floor - 34.dp.toPx(), 17.dp.toPx())
    drawRect(Color.White, Offset(2.dp.toPx(), floor - 12.dp.toPx()), Size(size.width, 3.dp.toPx()))
    listOf(.2f, .3f, .76f, .86f).forEach {
        val at = Offset(size.width * it, size.height - 6.dp.toPx())
        drawCircle(Ink, 6.dp.toPx(), at)
        drawCircle(Color(0xFFDDE3EA), 3.dp.toPx(), at)
    }
    if (away == 0f) drawCircle(Amber, 3.5.dp.toPx(), Offset(8.dp.toPx(), floor - 18.dp.toPx()))
}
