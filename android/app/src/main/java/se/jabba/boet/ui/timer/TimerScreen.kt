package se.jabba.boet.ui.timer

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.cos
import kotlin.math.sin
import se.jabba.boet.R
import se.jabba.boet.ui.list.GroupedCard
import se.jabba.boet.ui.common.CategoryHeader
import se.jabba.boet.ui.theme.*

// A frying-pan stopwatch: analog face (sweeping second hand + a small 30-minute
// chronograph sub-dial) with the exact digital MM:SS reading centered on top —
// counts up only, no target duration. Reached from the drawer (below Recept)
// and from a recipe's ⋮ menu. The screen never sleeps while this is open
// (mirrors Shopping Mode/keep-awake elsewhere), since it's meant to sit next to
// the stove for the whole duration of a fry.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimerScreen(onBack: () -> Unit) {
    val vm: TimerViewModel = viewModel()
    val context = LocalContext.current

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WarmWhite),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Charcoal)
                    }
                },
                title = { Text(stringResource(R.string.timer_title), style = BoetType.headline) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
                    AnalogStopwatchDial(
                        elapsedMillis = vm.elapsedMillis,
                        modifier = Modifier.size(304.dp),
                    )
                }
            }
            item {
                TimerControls(
                    running = vm.running,
                    canReset = !vm.running && vm.elapsedMillis > 0L,
                    onToggle = vm::toggle,
                    onLap = vm::lap,
                    onReset = vm::reset,
                    modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                )
            }

            if (vm.laps.isNotEmpty()) {
                item {
                    CategoryHeader(
                        stringResource(R.string.timer_lap),
                        modifier = Modifier.padding(start = 16.dp, top = 32.dp),
                    )
                }
                item {
                    GroupedCard {
                        vm.laps.forEachIndexed { index, lapMillis ->
                            if (index > 0) HorizontalDivider(color = Stone, modifier = Modifier.padding(horizontal = 16.dp))
                            val lapNumber = vm.laps.size - index
                            val previous = if (index + 1 < vm.laps.size) vm.laps[index + 1] else 0L
                            LapRow(number = lapNumber, elapsedMillis = lapMillis, deltaMillis = lapMillis - previous)
                        }
                    }
                }
                item { Spacer(Modifier.height(4.dp)) }
            }

            item {
                Column(Modifier.padding(top = 32.dp)) {
                    CategoryHeader(stringResource(R.string.timer_tips_title), modifier = Modifier.padding(start = 16.dp))
                    Text(
                        stringResource(R.string.timer_tips_subtitle),
                        style = BoetType.body, color = CharcoalMuted,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(meatTips) { tip -> MeatTipCard(tip) }
                    }
                }
            }
        }
    }
}

private data class MeatTip(val nameRes: Int, val timeRes: Int, val noteRes: Int)

private val meatTips = listOf(
    MeatTip(R.string.timer_tip_steak_name, R.string.timer_tip_steak_time, R.string.timer_tip_steak_note),
    MeatTip(R.string.timer_tip_chicken_name, R.string.timer_tip_chicken_time, R.string.timer_tip_chicken_note),
    MeatTip(R.string.timer_tip_pork_name, R.string.timer_tip_pork_time, R.string.timer_tip_pork_note),
    MeatTip(R.string.timer_tip_salmon_name, R.string.timer_tip_salmon_time, R.string.timer_tip_salmon_note),
    MeatTip(R.string.timer_tip_burger_name, R.string.timer_tip_burger_time, R.string.timer_tip_burger_note),
    MeatTip(R.string.timer_tip_lamb_name, R.string.timer_tip_lamb_time, R.string.timer_tip_lamb_note),
)

@Composable
private fun MeatTipCard(tip: MeatTip) {
    Surface(
        color = Leaf,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.width(196.dp).height(176.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Icon(Icons.Default.Whatshot, contentDescription = null, tint = MossDeep, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(8.dp))
            Text(stringResource(tip.nameRes), style = BoetType.title, color = Charcoal, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(stringResource(tip.timeRes), style = BoetType.body, color = MossDeep, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(tip.noteRes), style = BoetType.body, color = CharcoalMuted,
                fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LapRow(number: Int, elapsedMillis: Long, deltaMillis: Long) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.timer_lap_n, number), style = BoetType.title, color = Charcoal)
        Column(horizontalAlignment = Alignment.End) {
            Text(formatElapsed(elapsedMillis), style = BoetType.title, color = MossDeep, fontWeight = FontWeight.Bold)
            Text("+${formatElapsed(deltaMillis)}", style = BoetType.label, color = CharcoalMuted)
        }
    }
}

@Composable
private fun TimerControls(
    running: Boolean,
    canReset: Boolean,
    onToggle: () -> Unit,
    onLap: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GhostPillButton(
            text = stringResource(R.string.timer_reset),
            icon = Icons.Default.RestartAlt,
            enabled = canReset,
            onClick = onReset,
        )
        TimerMainButton(running = running, onClick = onToggle)
        GhostPillButton(
            text = stringResource(R.string.timer_lap),
            icon = Icons.Default.Flag,
            enabled = running,
            onClick = onLap,
        )
    }
}

@Composable
private fun TimerMainButton(running: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MossDeep,
        contentColor = WarmWhite,
        shadowElevation = 4.dp,
        modifier = Modifier.size(76.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                if (running) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (running) R.string.timer_pause else R.string.timer_start),
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

@Composable
private fun GhostPillButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = WarmWhite, contentColor = Charcoal,
            disabledContentColor = CharcoalMuted, disabledContainerColor = WarmWhite,
        ),
        border = BorderStroke(1.dp, if (enabled) Stone else Stone.copy(alpha = 0.5f)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) MossDeep else CharcoalMuted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = BoetType.title)
    }
}

// A classic chronograph face: 60 rim ticks (major every 5th), a sweeping second
// hand doing one full rotation per minute, and a 30-minute totalizer sub-dial
// near 12 o'clock — its own ring of minute ticks (major every 5, numbered) so
// the sub-hand's position is actually readable, not just decorative — around
// the authoritative digital MM:SS reading at the center.
@Composable
private fun AnalogStopwatchDial(elapsedMillis: Long, modifier: Modifier = Modifier) {
    val secondsFraction = (elapsedMillis % 60_000L) / 60_000f
    val minutesFraction = (elapsedMillis % (30 * 60_000L)) / (30 * 60_000f)
    val density = LocalDensity.current
    val subLabelPaint = remember(density) {
        android.graphics.Paint().apply {
            color = MossDeep.toArgb()
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            textSize = with(density) { 9.sp.toPx() }
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)

            drawCircle(color = WarmWhite, radius = radius, center = center)
            drawCircle(color = Stone, radius = radius, center = center, style = Stroke(width = 1.dp.toPx()))

            for (i in 0 until 60) {
                val angleDeg = i * 6f - 90f
                val angle = Math.toRadians(angleDeg.toDouble())
                val isMajor = i % 5 == 0
                val outer = radius - 10.dp.toPx()
                val inner = outer - (if (isMajor) 14.dp.toPx() else 7.dp.toPx())
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                drawLine(
                    color = if (isMajor) MossDeep else Stone,
                    start = Offset(center.x + inner * cosA, center.y + inner * sinA),
                    end = Offset(center.x + outer * cosA, center.y + outer * sinA),
                    strokeWidth = if (isMajor) 2.5.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // 30-minute totalizer sub-dial — its own tick ring (30 minor ticks,
            // major + numbered every 5 minutes) so the hand's position reads
            // against something, the same way the outer second ring does.
            val subRadius = radius * 0.32f
            val subCenter = Offset(center.x, center.y - radius * 0.46f)
            drawCircle(color = Leaf, radius = subRadius, center = subCenter)
            drawCircle(color = Sage, radius = subRadius, center = subCenter, style = Stroke(width = 1.dp.toPx()))

            for (m in 0 until 30) {
                val angleDeg = m * 12f - 90f
                val angle = Math.toRadians(angleDeg.toDouble())
                val isMajor = m % 5 == 0
                val outer = subRadius - 3.dp.toPx()
                val inner = outer - (if (isMajor) 7.dp.toPx() else 3.5.dp.toPx())
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                drawLine(
                    color = if (isMajor) MossDeep else MossDeep.copy(alpha = 0.45f),
                    start = Offset(subCenter.x + inner * cosA, subCenter.y + inner * sinA),
                    end = Offset(subCenter.x + outer * cosA, subCenter.y + outer * sinA),
                    strokeWidth = if (isMajor) 1.6.dp.toPx() else 0.8.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                if (isMajor) {
                    val labelRadius = inner - 8.dp.toPx()
                    drawContext.canvas.nativeCanvas.drawText(
                        m.toString(),
                        subCenter.x + labelRadius * cosA,
                        subCenter.y + labelRadius * sinA + subLabelPaint.textSize * 0.35f,
                        subLabelPaint,
                    )
                }
            }

            val minuteAngle = Math.toRadians((minutesFraction * 360f - 90f).toDouble())
            drawLine(
                color = MossDeep,
                start = subCenter,
                end = Offset(
                    subCenter.x + subRadius * 0.55f * cos(minuteAngle).toFloat(),
                    subCenter.y + subRadius * 0.55f * sin(minuteAngle).toFloat(),
                ),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = MossDeep, radius = 2.dp.toPx(), center = subCenter)

            // Main sweeping second hand — one full rotation per minute elapsed.
            val secondAngle = Math.toRadians((secondsFraction * 360f - 90f).toDouble())
            val cosS = cos(secondAngle).toFloat()
            val sinS = sin(secondAngle).toFloat()
            val handLength = radius - 30.dp.toPx()
            drawLine(
                color = MossDeep,
                start = Offset(center.x - handLength * 0.16f * cosS, center.y - handLength * 0.16f * sinS),
                end = Offset(center.x + handLength * cosS, center.y + handLength * sinS),
                strokeWidth = 2.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = MossDeep, radius = 4.dp.toPx(), center = center)
        }

        Text(
            formatElapsed(elapsedMillis),
            style = TextStyle(
                fontFamily = Manrope, fontWeight = FontWeight.Bold,
                fontSize = 42.sp, letterSpacing = (-0.01).em, color = Charcoal,
            ),
            modifier = Modifier.padding(top = 30.dp),
        )
    }
}

private fun formatElapsed(millis: Long): String {
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}
