package com.milipa.mr.callibrator

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.sweepeq.AutoEq
import com.example.sweepeq.AutoEqPipeline
import com.example.sweepeq.Cal
import com.example.sweepeq.Features
import com.example.sweepeq.GraphicFitter
import com.example.sweepeq.Params
import com.example.sweepeq.Pipeline
import com.example.sweepeq.Plan
import com.example.sweepeq.Report
import com.example.sweepeq.SweepResult
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.exp
import kotlin.math.ln
import com.example.sweepeq.Targets as EngineTargets

private class BandPlan(
    val levels: DoubleArray,
    val lowConf: BooleanArray,
    val gains: DoubleArray,
    val simNow: Double,
    val simPred: Double,
)

/** Match to the target after removing the overall level offset (a level change is not a tonal error). */
private fun simCentered(grid: DoubleArray, d: DoubleArray): Double {
    var s = 0.0
    var c = 0
    for (i in grid.indices) {
        if (grid[i] >= 100.0 && grid[i] <= 10000.0 && !d[i].isNaN()) {
            s += d[i]
            c++
        }
    }
    val m = if (c > 0) s / c else 0.0
    return Pipeline.similarity(grid, DoubleArray(d.size) { d[it] - m })
}

/**
 * Shaped (AutoEq-style) correction curve fitted to the bands of the selected equalizer: its band frequencies,
 * range and step decide what the result looks like.
 */
private fun planBands(rep: Report, strength: Double, profile: EqProfile): BandPlan {
    val n = rep.grid.size
    val mask = Features.ignoreMask(rep.grid, rep.features)
    val eq = AutoEq.shape(rep.grid, rep.resid, rep.conf, mask, 6.0, -8.0, 0.6)
    val tgt = DoubleArray(n) { eq[it] * strength }
    val w = DoubleArray(n) {
        val f = rep.grid[it]
        if (rep.resid[it].isNaN() || mask[it] || rep.conf[it] < 0.2 || f < 50.0 || f > 18000.0) 0.0 else rep.conf[it]
    }
    val centers = DoubleArray(profile.count) { profile.centers[it].toDouble() }
    val fit = GraphicFitter.fit(rep.grid, tgt, w, centers, profile.min, profile.max, profile.step)
    val low = BooleanArray(profile.count)
    for (k in 0 until profile.count) {
        val idx = Math.round(12.0 * ln(centers[k] / 25.0) / ln(2.0)).toInt().coerceIn(0, n - 1)
        var cf = 0.0
        var c = 0
        for (i in (idx - 2)..(idx + 2)) {
            if (i < 0 || i >= n) continue
            if (rep.resid[i].isNaN()) continue
            cf += rep.conf[i]
            c++
        }
        low[k] = c == 0 || cf / c < 0.3
    }
    val dev = DoubleArray(n) { if (rep.resid[it].isNaN()) Double.NaN else rep.resid[it] + fit.response[it] }
    return BandPlan(fit.levels, low, fit.gains, simCentered(rep.grid, rep.resid), simCentered(rep.grid, dev))
}

private fun freqLabel(hz: Int): String =
    if (hz >= 1000) String.format(Locale.US, "%.1f", hz / 1000.0).removeSuffix(".0") + "k" else hz.toString()

private fun peqText(rep: Report): String {
    val p = rep.profiles.getOrNull(1) ?: return ""
    val sb = StringBuilder()
    sb.append(String.format(Locale.US, "Preamp: %.1f dB\n", p.preamp))
    p.filters.forEachIndexed { i, f ->
        sb.append(String.format(Locale.US, "Filter %d: ON PK Fc %.0f Hz Gain %.1f dB Q %.2f\n", i + 1, f.f, f.g, f.q))
    }
    return sb.toString()
}

/**
 * The two curves are drawn in from left to right every time a new result appears. Like the spectrum analyzer,
 * it has frequency marks along the bottom, and touching or dragging on it shows which frequency that spot is.
 */
@Composable
private fun ResponseChart(rep: Report) {
    val cT = MaterialTheme.colorScheme.primary
    val cM = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val cursorColor = MaterialTheme.colorScheme.onSurface
    val tLabel = stringResource(R.string.legend_target)
    val mLabel = stringResource(R.string.legend_measured)
    val prog = remember(rep) { Animatable(0f) }
    LaunchedEffect(rep) { prog.animateTo(1f, tween(900)) }
    var cursorX by remember(rep) { mutableStateOf<Float?>(null) }
    var wPx by remember { mutableIntStateOf(1) }
    val f0 = ln(25.0)
    val f1 = ln(16000.0)
    val marks = listOf(
        "50" to 50.0, "100" to 100.0, "200" to 200.0, "500" to 500.0,
        "1k" to 1000.0, "2k" to 2000.0, "5k" to 5000.0, "10k" to 10000.0,
    )

    fun infoAt(x: Float): String {
        val frac = (x / wPx).coerceIn(0f, 1f)
        val f = exp(f0 + frac * (f1 - f0))
        val i = Math.round(12.0 * ln(f / 25.0) / ln(2.0)).toInt().coerceIn(0, rep.grid.size - 1)
        val m = rep.rel[i]
        val mText = if (m.isNaN()) "-" else String.format(Locale.US, "%+.1f dB", m)
        return String.format(Locale.US, "%.0f Hz   %s %+.1f dB   %s %s", rep.grid[i], tLabel, rep.target[i], mLabel, mText)
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val cx = cursorX
            Text(if (cx != null) infoAt(cx) else " ", style = MaterialTheme.typography.bodySmall)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .onSizeChanged { wPx = it.width.coerceAtLeast(1) }
                    .pointerInput(rep) { detectTapGestures { cursorX = it.x } }
                    .pointerInput(rep) {
                        detectDragGestures(
                            onDragStart = { cursorX = it.x },
                            onDrag = { change, _ -> cursorX = change.position.x },
                        )
                    }
            ) {
                val w = size.width
                val h = size.height
                fun x(f: Double): Float = w * ((ln(f) - f0) / (f1 - f0)).toFloat()
                fun y(v: Double): Float = h / 2f - (v.toFloat().coerceIn(-15f, 15f) / 15f) * (h / 2f)
                for (g in listOf(-10, -5, 0, 5, 10)) {
                    drawLine(grid, Offset(0f, y(g.toDouble())), Offset(w, y(g.toDouble())), strokeWidth = if (g == 0) 3f else 1f)
                }
                for ((_, f) in marks) {
                    drawLine(grid, Offset(x(f), 0f), Offset(x(f), h), strokeWidth = 1f)
                }
                fun line(v: DoubleArray, color: Color) {
                    val p = Path()
                    var open = false
                    for (i in v.indices) {
                        if (v[i].isNaN()) {
                            open = false
                            continue
                        }
                        if (!open) {
                            p.moveTo(x(rep.grid[i]), y(v[i]))
                            open = true
                        } else {
                            p.lineTo(x(rep.grid[i]), y(v[i]))
                        }
                    }
                    drawPath(p, color, style = Stroke(width = 4f))
                }
                clipRect(left = 0f, top = 0f, right = w * prog.value, bottom = h) {
                    line(rep.target, cT)
                    line(rep.rel, cM)
                }
                val c = cursorX
                if (c != null) drawLine(cursorColor, Offset(c, 0f), Offset(c, h), strokeWidth = 2f)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(18.dp)) {
                val wDp = maxWidth
                marks.forEach { (s, f) ->
                    val frac = ((ln(f) - f0) / (f1 - f0)).toFloat()
                    Text(
                        s,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.offset(x = (wDp * frac - 8.dp).coerceAtLeast(0.dp)),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendItem(cT, tLabel)
                LegendItem(cM, mLabel)
            }
        }
    }
}

/** The test environment: curve menu, sweep measurement, optional spectrum, result fitted to the selected equalizer. */
@Composable
internal fun TestScreen(
    targets: List<Target>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onOpenLibrary: () -> Unit,
    profile: EqProfile,
    isSamsung: Boolean,
    onSendToEq: (List<Double>) -> Unit,
) {
    val ctx = LocalContext.current
    val target = targets.firstOrNull { it.id == selectedId } ?: targets.firstOrNull()
    var menuOpen by remember { mutableStateOf(false) }
    var bt by remember { mutableStateOf(false) }
    var runsN by remember { mutableIntStateOf(1) }
    var micMode by remember { mutableIntStateOf(0) }
    var micCorr by remember { mutableStateOf(false) }
    var strength by remember { mutableFloatStateOf(0.75f) }
    var running by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<Report?>(null) }
    val spectrum = remember { SpectrumData() }
    var showSpectrum by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf(false) }
    var pendingLive by remember { mutableStateOf(false) }
    val stopFlag = remember { AtomicBoolean(false) }
    val cancelFlag = remember { AtomicBoolean(false) }
    val animProgress by animateFloatAsState(progress / 100f, tween(150), label = "progress")

    DisposableEffect(Unit) {
        onDispose {
            stopFlag.set(true)
            cancelFlag.set(true)
        }
    }

    fun startSweep() {
        val t = target
        val bands = t?.bandsDb
        if (t == null || bands == null) {
            status = ctx.getString(R.string.st_no_data)
            return
        }
        if (running || live) return
        running = true
        progress = 0
        report = null
        cancelFlag.set(false)
        val cf = t.curveF
        val cd = t.curveDb
        EngineTargets.custom = if (cf != null && cd != null && cf.size == cd.size && cf.size >= 2) {
            Cal(cf, cd)
        } else {
            Cal(DoubleArray(9) { SamsungEq.BANDS_HZ[it].toDouble() }, bands)
        }
        val useBt = bt
        val n = runsN
        val mic = micMode
        val useCorr = micCorr
        val feed = showSpectrum
        if (feed) spectrum.reset()
        thread {
            try {
                val runner = SweepRunner(ctx)
                val plan = Plan(useBt)
                val results = ArrayList<SweepResult>()
                for (i in 1..n) {
                    status = ctx.getString(R.string.st_measuring, i, n)
                    val cb: ((DoubleArray, Float) -> Unit)? = if (feed) {
                        { pw, lvl ->
                            if (cancelFlag.get()) throw CancellationException()
                            spectrum.push(pw, lvl, 0f)
                        }
                    } else {
                        null
                    }
                    results.add(
                        runner.run(plan, mic, cb) { p ->
                            if (cancelFlag.get()) throw CancellationException()
                            progress = p
                        }
                    )
                }
                status = ctx.getString(R.string.st_analyzing)
                report = AutoEqPipeline.runPeq(
                    results, useBt, 5, Params(), if (useCorr) approxMicCal() else null, 3, false, useCorr
                )
                status = ctx.getString(R.string.st_done)
            } catch (e: CancellationException) {
                status = ctx.getString(R.string.st_canceled)
            } catch (e: Throwable) {
                status = ctx.getString(R.string.st_error, e.message ?: "")
            } finally {
                running = false
            }
        }
    }

    fun startLive() {
        if (running || live) return
        live = true
        stopFlag.set(false)
        spectrum.reset()
        status = ctx.getString(R.string.st_live)
        val mic = micMode
        thread {
            try {
                SweepRunner(ctx).live(mic, { stopFlag.get() }) { pw, lvl -> spectrum.push(pw, lvl, 0.4f) }
                status = ctx.getString(R.string.st_live_stopped)
            } catch (e: Throwable) {
                status = ctx.getString(R.string.st_error, e.message ?: "")
            } finally {
                live = false
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            if (pendingLive) startLive() else startSweep()
        } else {
            status = ctx.getString(R.string.st_no_perm)
        }
    }

    fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Appear(0) {
            ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.curve_title), style = MaterialTheme.typography.titleMedium)
                    Box {
                        OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth(), enabled = !running) {
                            Text(
                                target?.let { it.name + " - " + stringResource(Targets.confidenceRes(it.confidence)) }
                                    ?: stringResource(R.string.curve_pick)
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            Targets.categoryRes.forEach { (cat, labelRes) ->
                                val items = targets.filter { it.category == cat }
                                if (items.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(labelRes), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) },
                                        onClick = {},
                                        enabled = false,
                                    )
                                    items.forEach { t ->
                                        DropdownMenuItem(
                                            text = { Text(t.name + " - " + stringResource(Targets.confidenceRes(t.confidence))) },
                                            onClick = { onSelect(t.id); menuOpen = false; report = null },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    AnimatedContent(
                        targetState = target,
                        transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
                        label = "curveInfo",
                    ) { t ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (t != null) {
                                if (t.application.isNotEmpty()) Text(t.application, style = MaterialTheme.typography.bodyMedium)
                                if (t.sourceNote.isNotEmpty()) Text(t.sourceNote, style = MaterialTheme.typography.bodySmall)
                                t.limitations.forEach { Text("- $it", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                    TextButton(onClick = onOpenLibrary) { Text(stringResource(R.string.open_library)) }
                }
            }
        }

        Appear(1) {
            ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.test_settings), style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.bt_mode), Modifier.weight(1f))
                        Switch(checked = bt, onCheckedChange = { bt = it }, enabled = !running)
                    }
                    Text(stringResource(R.string.runs_count), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in 1..3) FilterChip(selected = runsN == i, onClick = { runsN = i }, label = { Text("$i") }, enabled = !running)
                    }
                    Text(stringResource(R.string.mic_title), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(R.string.mic_auto, R.string.mic_mic, R.string.mic_second).forEachIndexed { i, res ->
                            FilterChip(selected = micMode == i, onClick = { micMode = i }, label = { Text(stringResource(res)) }, enabled = !running && !live)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.mic_corr), Modifier.weight(1f))
                        Switch(checked = micCorr, onCheckedChange = { micCorr = it }, enabled = !running)
                    }
                    Text(stringResource(R.string.mic_corr_info), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.strength_label, (strength * 100).toInt()), style = MaterialTheme.typography.labelLarge)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Slider(value = strength, onValueChange = { strength = it }, valueRange = 0.25f..1f)
                    }
                    AnimatedContent(
                        targetState = running,
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                        label = "runButton",
                    ) { isRunning ->
                        if (isRunning) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { cancelFlag.set(true) },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    ),
                                ) { Text(stringResource(R.string.cancel_test)) }
                                LinearProgressIndicator(progress = { animProgress }, modifier = Modifier.fillMaxWidth())
                            }
                        } else {
                            Button(
                                onClick = {
                                    pendingLive = false
                                    if (hasMic()) startSweep() else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                enabled = !live,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.start_test)) }
                        }
                    }
                    AnimatedContent(
                        targetState = status,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                        label = "status",
                    ) { s ->
                        if (s.isNotEmpty()) Text(s, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        Appear(2) {
            ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.spectrum_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(checked = showSpectrum, onCheckedChange = { showSpectrum = it })
                    }
                    AnimatedVisibility(visible = showSpectrum) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.spectrum_hint), style = MaterialTheme.typography.bodySmall)
                            SpectrumChart(spectrum)
                            OutlinedButton(
                                onClick = {
                                    if (live) {
                                        stopFlag.set(true)
                                    } else {
                                        pendingLive = true
                                        if (hasMic()) startLive() else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                enabled = !running,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(if (live) R.string.live_stop else R.string.live_start)) }
                        }
                    }
                }
            }
        }

        val rep = report
        if (rep != null) {
            val bp = planBands(rep, strength.toDouble(), profile)
            val lowSuffix = stringResource(R.string.band_low_conf)
            val okMsg = stringResource(R.string.applied_ok)
            val badMsg = stringResource(R.string.applied_unverified)
            val copiedMsg = stringResource(R.string.values_copied)
            val canSamsung = profile.samsung && isSamsung
            Appear(0) {
                ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.result_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.profile_label, stringResource(profile.titleRes)), style = MaterialTheme.typography.labelLarge)
                        if (!bp.simNow.isNaN() && !bp.simPred.isNaN()) {
                            Text(stringResource(R.string.pred_similarity, Math.round(bp.simNow).toInt(), Math.round(bp.simPred).toInt()))
                        }
                        ResponseChart(rep)
                        if (rep.unreliable.isNotEmpty()) {
                            Text(
                                stringResource(R.string.low_conf_areas, rep.unreliable.joinToString(", ")),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Column {
                                profile.centers.forEachIndexed { i, hz ->
                                    Text(
                                        String.format(Locale.US, "%s Hz: %+.1f dB -> %s", freqLabel(hz), bp.gains[i], profile.fmt(bp.levels[i])) +
                                            (if (bp.lowConf[i]) lowSuffix else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        if (canSamsung) {
                            Button(onClick = {
                                status = SamsungEq.apply(ctx, IntArray(profile.count) { bp.levels[it].toInt() }).fold(
                                    { ok -> if (ok) okMsg else badMsg },
                                    { e -> ctx.getString(R.string.st_error, e.message ?: "") })
                            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.apply_samsung)) }
                        } else {
                            Button(onClick = {
                                val text = profile.centers.indices.joinToString("\n") { i -> profile.centers[i].toString() + " Hz: " + profile.fmt(bp.levels[i]) }
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("EQ", text))
                                status = copiedMsg
                            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.copy_values)) }
                        }
                        FilledTonalButton(onClick = { onSendToEq(bp.levels.toList()) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.send_to_eq))
                        }
                        OutlinedButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("EQ", peqText(rep)))
                            status = ctx.getString(R.string.peq_copied)
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.copy_peq)) }
                    }
                }
            }
        }
    }
}
