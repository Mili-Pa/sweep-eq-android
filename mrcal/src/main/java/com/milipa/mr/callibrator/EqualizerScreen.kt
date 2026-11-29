package com.milipa.mr.callibrator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A sound group is one or two frequency ranges; the bands that fall inside them follow the group slider. */
private class SoundGroup(val nameRes: Int, val rangeText: String, val ranges: List<Pair<Double, Double>>)

/**
 * Weight of each band for a group: the share of the band (between the geometric midpoints to its neighbours)
 * that lies inside the group's ranges, scaled so the strongest band has weight 1.
 */
private fun groupWeights(centers: List<Int>, ranges: List<Pair<Double, Double>>): DoubleArray {
    val n = centers.size
    val c = centers.map { it.toDouble() }
    val edges = DoubleArray(n + 1)
    for (i in 1 until n) edges[i] = sqrt(c[i - 1] * c[i])
    edges[0] = c[0] / sqrt(c[1] / c[0])
    edges[n] = c[n - 1] * sqrt(c[n - 1] / c[n - 2])
    val raw = DoubleArray(n) { i ->
        val width = ln(edges[i + 1] / edges[i])
        var s = 0.0
        for ((lo, hi) in ranges) {
            val a = max(lo, edges[i])
            val b = min(hi, edges[i + 1])
            if (b > a) s += ln(b / a)
        }
        if (width > 0) min(s / width, 1.0) else 0.0
    }
    val m = raw.max()
    return if (m > 0.0) DoubleArray(n) { raw[it] / m } else raw
}

// Simple mode: four everyday groups
private val SIMPLE_GROUPS = listOf(
    SoundGroup(R.string.g_bass, "20-250 Hz", listOf(20.0 to 250.0)),
    SoundGroup(R.string.g_vocal, "250 Hz - 4 kHz", listOf(250.0 to 4000.0)),
    SoundGroup(R.string.g_clarity, "2-6 kHz", listOf(2000.0 to 6000.0)),
    SoundGroup(R.string.g_treble, "4-20 kHz", listOf(4000.0 to 20000.0)),
)

// Advanced mode: finer groups (the simple groups are hidden and disabled while these are shown)
private val ADVANCED_GROUPS = listOf(
    SoundGroup(R.string.g_deep_bass, "20-60 Hz", listOf(20.0 to 60.0)),
    SoundGroup(R.string.g_bass, "60-250 Hz", listOf(60.0 to 250.0)),
    SoundGroup(R.string.g_drums, "60-250 Hz + 3-8 kHz", listOf(60.0 to 250.0, 3000.0 to 8000.0)),
    SoundGroup(R.string.g_warmth, "125-400 Hz", listOf(125.0 to 400.0)),
    SoundGroup(R.string.g_vocals, "300-3400 Hz", listOf(300.0 to 3400.0)),
    SoundGroup(R.string.g_instruments, "200 Hz - 8 kHz", listOf(200.0 to 8000.0)),
    SoundGroup(R.string.g_guitar, "80-1200 Hz + 2-5 kHz", listOf(80.0 to 1200.0, 2000.0 to 5000.0)),
    SoundGroup(R.string.g_strings, "130 Hz - 4 kHz", listOf(130.0 to 4000.0)),
    SoundGroup(R.string.g_piano, "27-4200 Hz", listOf(27.5 to 4200.0)),
    SoundGroup(R.string.g_brilliance, "6-20 kHz", listOf(6000.0 to 20000.0)),
    SoundGroup(R.string.g_air, "10-20 kHz", listOf(10000.0 to 20000.0)),
    SoundGroup(R.string.g_soundstage, "2-5 kHz + 8-12 kHz", listOf(2000.0 to 5000.0, 8000.0 to 12000.0)),
)

@Composable
private fun GroupSlider(group: SoundGroup, profile: EqProfile, bands: List<Double>, onBands: (List<Double>) -> Unit) {
    val n = profile.count
    val w = groupWeights(profile.centers, group.ranges)
    var sw = 0.0
    var sw2 = 0.0
    var sv = 0.0
    for (i in 0 until n) {
        sw += w[i]
        sw2 += w[i] * w[i]
        sv += w[i] * bands[i]
    }
    val avg = if (sw > 0) sv / sw else 0.0
    val k = if (sw2 > 0) sw / sw2 else 0.0
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(group.nameRes), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Text(group.rangeText, style = MaterialTheme.typography.labelSmall)
    }
    Slider(
        value = avg.toFloat().coerceIn(profile.min.toFloat(), profile.max.toFloat()),
        onValueChange = { v ->
            val delta = v.toDouble() - avg
            onBands(List(n) { i -> (bands[i] + delta * w[i] * k).coerceIn(profile.min, profile.max) })
        },
        valueRange = profile.min.toFloat()..profile.max.toFloat(),
    )
}

@Composable
internal fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.preset_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onConfirm(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.library_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.library_cancel)) } },
    )
}

private fun loadAdvanced(ctx: Context): Boolean =
    ctx.getSharedPreferences("mrcal", Context.MODE_PRIVATE).getBoolean("advanced_groups", false)

private fun saveAdvanced(ctx: Context, v: Boolean) {
    ctx.getSharedPreferences("mrcal", Context.MODE_PRIVATE).edit().putBoolean("advanced_groups", v).apply()
}

private fun trimNum(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()

/** Settings of the custom equalizer: number of bands, their frequencies, range and step. */
@Composable
private fun CustomConfig(profile: EqProfile, onApply: (EqProfile) -> Unit) {
    val ctx = LocalContext.current
    var freqs by remember(profile) { mutableStateOf(profile.centers.map { it.toString() }) }
    var minS by remember(profile) { mutableStateOf(trimNum(profile.min)) }
    var maxS by remember(profile) { mutableStateOf(trimNum(profile.max)) }
    var stepS by remember(profile) { mutableStateOf(trimNum(profile.step)) }
    var bad by remember(profile) { mutableStateOf(false) }

    ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.custom_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.custom_hint), style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.custom_count, freqs.size), Modifier.weight(1f))
                OutlinedButton(onClick = { if (freqs.size > 2) freqs = freqs.dropLast(1) }) { Text("-") }
                OutlinedButton(onClick = {
                    if (freqs.size < 31) {
                        val last = freqs.lastOrNull()?.toIntOrNull() ?: 1000
                        freqs = freqs + min(last * 2, 20000).toString()
                    }
                }) { Text("+") }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    freqs.forEachIndexed { i, s ->
                        OutlinedTextField(
                            value = s,
                            onValueChange = { v -> freqs = freqs.toMutableList().also { it[i] = v.filter { c -> c.isDigit() } } },
                            label = { Text(stringResource(R.string.custom_freq, i + 1)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = minS,
                            onValueChange = { v -> minS = v.filter { c -> c.isDigit() || c == '.' || c == '-' } },
                            label = { Text(stringResource(R.string.custom_min)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = maxS,
                            onValueChange = { v -> maxS = v.filter { c -> c.isDigit() || c == '.' || c == '-' } },
                            label = { Text(stringResource(R.string.custom_max)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = stepS,
                            onValueChange = { v -> stepS = v.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text(stringResource(R.string.custom_step)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (bad) Text(stringResource(R.string.custom_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Button(onClick = {
                val c = freqs.map { it.toIntOrNull() ?: -1 }
                val mn = minS.toDoubleOrNull()
                val mx = maxS.toDoubleOrNull()
                val st = stepS.toDoubleOrNull()
                if (mn != null && mx != null && st != null && EqProfiles.validate(c, mn, mx, st)) {
                    val p = EqProfiles.makeCustom(c, mn, mx, st)
                    EqProfiles.saveCustom(ctx, p)
                    bad = false
                    onApply(p)
                } else {
                    bad = true
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.custom_apply)) }
        }
    }
}

/** One equalizer page: sound groups, band sliders, actions and the saved settings of this page. */
@Composable
private fun EqPage(
    profile: EqProfile,
    bands: List<Double>,
    onBands: (List<Double>) -> Unit,
    isSamsung: Boolean,
    output: OutputInfo,
    onCustomChanged: (EqProfile) -> Unit,
) {
    val ctx = LocalContext.current
    val n = profile.count
    var status by remember { mutableStateOf("") }
    var allPresets by remember { mutableStateOf(Store.loadPresets(ctx)) }
    var saveDialog by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<EqPreset?>(null) }
    var advanced by remember { mutableStateOf(loadAdvanced(ctx)) }
    val levels = List(n) { profile.clamp(bands[it]) }
    // the chart follows the sliders smoothly
    val animLevels = List(n) { i -> animateFloatAsState(levels[i].toFloat(), tween(250), label = "level").value }
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val okMsg = stringResource(R.string.applied_ok)
    val badMsg = stringResource(R.string.applied_unverified)
    val copiedMsg = stringResource(R.string.values_copied)
    val canSamsung = profile.samsung && isSamsung
    val presets = allPresets.filter { it.page == profile.id }
    val span = max(abs(profile.min), abs(profile.max)).toFloat().coerceAtLeast(1f)

    fun persist(list: List<EqPreset>) {
        allPresets = list
        Store.savePresets(ctx, list)
    }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (profile.custom) {
            Appear(0) { CustomConfig(profile, onCustomChanged) }
        }
        if (profile.id == EqProfiles.PM6.id) {
            Text(stringResource(R.string.page_pm6_hint), style = MaterialTheme.typography.bodySmall)
        }
        if (profile.id == EqProfiles.GENERIC9.id) {
            Text(stringResource(R.string.page_generic_hint), style = MaterialTheme.typography.bodySmall)
        }

        Appear(0) {
            ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.groups_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = {
                            advanced = !advanced
                            saveAdvanced(ctx, advanced)
                        }) {
                            AnimatedContent(
                                targetState = advanced,
                                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                                label = "modeLabel",
                            ) { adv -> Text(stringResource(if (adv) R.string.mode_simple else R.string.mode_advanced)) }
                        }
                    }
                    AnimatedContent(
                        targetState = advanced,
                        transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
                        label = "groups",
                    ) { adv ->
                        Column {
                            if (adv) {
                                Text(stringResource(R.string.adv_groups_hint), style = MaterialTheme.typography.bodySmall)
                            }
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Column {
                                    val list = if (adv) ADVANCED_GROUPS else SIMPLE_GROUPS
                                    list.forEach { grp -> GroupSlider(grp, profile, bands, onBands) }
                                }
                            }
                        }
                    }
                }
            }
        }

        Appear(1) {
            ElevatedCard(Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(if (profile.samsung) R.string.eq_title else R.string.bands_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Canvas(Modifier.fillMaxWidth().height(150.dp)) {
                                val w = size.width
                                val h = size.height
                                val top = span * 1.2f
                                fun x(i: Int): Float = w * (i + 0.5f) / n
                                fun y(v: Float): Float = h / 2f - (v.coerceIn(-top, top) / top) * (h / 2f)
                                for (g in listOf(-1f, -0.5f, 0f, 0.5f, 1f)) {
                                    drawLine(gridColor, Offset(0f, y(g * span)), Offset(w, y(g * span)), strokeWidth = if (g == 0f) 3f else 1f)
                                }
                                val p = Path()
                                animLevels.forEachIndexed { i, d -> if (i == 0) p.moveTo(x(i), y(d)) else p.lineTo(x(i), y(d)) }
                                drawPath(p, lineColor, style = Stroke(width = 5f))
                                animLevels.forEachIndexed { i, d -> drawCircle(lineColor, 7f, Offset(x(i), y(d))) }
                            }
                            val steps = (((profile.max - profile.min) / profile.step).toInt() - 1).coerceAtLeast(0)
                            profile.centers.forEachIndexed { i, hz ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (hz >= 1000) trimNum(hz / 1000.0) + "k" else "$hz", Modifier.width(48.dp))
                                    Slider(
                                        value = bands[i].toFloat().coerceIn(profile.min.toFloat(), profile.max.toFloat()),
                                        onValueChange = { v -> onBands(bands.toMutableList().also { it[i] = profile.clamp(v.toDouble()) }) },
                                        valueRange = profile.min.toFloat()..profile.max.toFloat(),
                                        steps = steps,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(profile.fmt(levels[i]), Modifier.width(44.dp))
                                }
                            }
                        }
                    }
                    if (canSamsung) {
                        Button(onClick = {
                            status = SamsungEq.apply(ctx, IntArray(n) { levels[it].toInt() }).fold(
                                { ok -> if (ok) okMsg else badMsg },
                                { e -> ctx.getString(R.string.st_error, e.message ?: "") })
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.apply_samsung)) }
                        FilledTonalButton(onClick = {
                            status = SamsungEq.read(ctx).fold(
                                { v -> onBands(v.map { it.toDouble() }); ctx.getString(R.string.current_values, v.joinToString(", ")) },
                                { e -> ctx.getString(R.string.st_error, e.message ?: "") })
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.read_current)) }
                    } else {
                        Button(onClick = {
                            val text = profile.centers.indices.joinToString("\n") { i -> profile.centers[i].toString() + " Hz: " + profile.fmt(levels[i]) }
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("EQ", text))
                            status = copiedMsg
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.copy_values)) }
                    }
                    OutlinedButton(onClick = { onBands(profile.zero()) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.zero_sliders))
                    }
                    if (canSamsung) {
                        TextButton(onClick = {
                            SamsungEq.openEqualizer(ctx).onFailure { status = ctx.getString(R.string.st_error, it.message ?: "") }
                        }) { Text(stringResource(R.string.open_samsung)) }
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
                    Text(stringResource(R.string.presets_title), style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { saveDialog = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.preset_save)) }
                    if (presets.isEmpty()) Text(stringResource(R.string.preset_empty), style = MaterialTheme.typography.bodySmall)
                    presets.forEachIndexed { idx, pr ->
                        key(pr.id) {
                            Appear(idx) {
                                OutlinedCard(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(pr.name, style = MaterialTheme.typography.titleSmall)
                                        if (pr.output.isNotEmpty()) {
                                            Text(stringResource(R.string.preset_output, pr.output), style = MaterialTheme.typography.bodySmall)
                                        }
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Text(pr.levels.joinToString(", ") { profile.fmt(it) }, style = MaterialTheme.typography.bodySmall)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            TextButton(onClick = {
                                                if (pr.levels.size == n) onBands(pr.levels)
                                            }) { Text(stringResource(R.string.preset_load)) }
                                            TextButton(onClick = { renaming = pr }) { Text(stringResource(R.string.preset_rename)) }
                                            TextButton(onClick = { persist(allPresets.filter { it.id != pr.id }) }) { Text(stringResource(R.string.preset_delete)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (saveDialog) {
        NameDialog(
            title = stringResource(R.string.preset_save),
            initial = stringResource(R.string.preset_default_name, presets.size + 1),
            onConfirm = { nm ->
                persist(allPresets + EqPreset("p" + System.currentTimeMillis(), nm, levels, output.label, profile.id))
                saveDialog = false
            },
            onDismiss = { saveDialog = false },
        )
    }
    val rn = renaming
    if (rn != null) {
        NameDialog(
            title = stringResource(R.string.preset_rename),
            initial = rn.name,
            onConfirm = { nm ->
                persist(allPresets.map { if (it.id == rn.id) EqPreset(it.id, nm, it.levels, it.output, it.page) else it })
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
}

/**
 * The equalizer tab: a row of pages (Samsung 9-band, 6 dB, 9-band, custom). The Samsung page only works on
 * Samsung devices; elsewhere it is disabled and a chooser asks which page to use first.
 */
@Composable
fun EqualizerScreen(
    profiles: List<EqProfile>,
    page: String,
    onPage: (String) -> Unit,
    isSamsung: Boolean,
    values: Map<String, List<Double>>,
    onValues: (String, List<Double>) -> Unit,
    output: OutputInfo,
    onCustomChanged: (EqProfile) -> Unit,
) {
    val allowed = profiles.filter { !it.samsung || isSamsung }
    val current = profiles.firstOrNull { it.id == page && (!it.samsung || isSamsung) } ?: allowed.first()
    val key = current.id + ":" + current.centers.joinToString(",") + ":" + current.min + ":" + current.max + ":" + current.step

    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = profiles.indexOf(current).coerceAtLeast(0), edgePadding = 8.dp) {
            profiles.forEach { p ->
                val enabled = !p.samsung || isSamsung
                Tab(
                    selected = p.id == current.id,
                    onClick = { onPage(p.id) },
                    enabled = enabled,
                    text = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(p.titleRes))
                            if (!enabled) Text(stringResource(R.string.page_unavailable), style = MaterialTheme.typography.labelSmall)
                        }
                    },
                )
            }
        }
        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = key,
                transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
                label = "eqPage",
            ) { _ ->
                val bands = values[current.id]?.takeIf { it.size == current.count } ?: current.zero()
                EqPage(current, bands, { onValues(current.id, it) }, isSamsung, output, onCustomChanged)
            }
        }
    }

    // On a non-Samsung device nothing is chosen yet: ask which equalizer page to use (Samsung is not offered).
    if (page.isEmpty() && !isSamsung) {
        AlertDialog(
            onDismissRequest = { onPage(EqProfiles.GENERIC9.id) },
            title = { Text(stringResource(R.string.choose_page_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    allowed.forEach { p ->
                        TextButton(onClick = { onPage(p.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(p.titleRes))
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }
}
