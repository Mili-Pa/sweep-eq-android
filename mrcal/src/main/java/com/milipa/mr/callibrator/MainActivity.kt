package com.milipa.mr.callibrator

import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface as ComposeTypeface
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val ctx = LocalContext.current
            val dark = isSystemInDarkTheme()
            val colors = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            val typo = remember { persianTypography(ctx) ?: Typography() }
            MaterialTheme(colorScheme = colors, typography = typo) {
                Surface(Modifier.fillMaxSize()) { App() }
            }
        }
    }
}

/** Vazirmatn (bundled as an asset at build time) is used only when the UI language is Persian. */
private fun persianTypography(ctx: Context): Typography? {
    if (ctx.resources.configuration.locales[0].language != "fa") return null
    return try {
        fun family(path: String): FontFamily =
            FontFamily(ComposeTypeface(android.graphics.Typeface.createFromAsset(ctx.assets, path)))

        val regular = family("fonts/Vazirmatn-Regular.ttf")
        val medium = family("fonts/Vazirmatn-Medium.ttf")
        val bold = family("fonts/Vazirmatn-Bold.ttf")

        fun TextStyle.fa(): TextStyle {
            val w = fontWeight?.weight ?: 400
            val f = if (w >= 600) bold else if (w >= 500) medium else regular
            return copy(fontFamily = f)
        }

        val t = Typography()
        Typography(
            displayLarge = t.displayLarge.fa(),
            displayMedium = t.displayMedium.fa(),
            displaySmall = t.displaySmall.fa(),
            headlineLarge = t.headlineLarge.fa(),
            headlineMedium = t.headlineMedium.fa(),
            headlineSmall = t.headlineSmall.fa(),
            titleLarge = t.titleLarge.fa(),
            titleMedium = t.titleMedium.fa(),
            titleSmall = t.titleSmall.fa(),
            bodyLarge = t.bodyLarge.fa(),
            bodyMedium = t.bodyMedium.fa(),
            bodySmall = t.bodySmall.fa(),
            labelLarge = t.labelLarge.fa(),
            labelMedium = t.labelMedium.fa(),
            labelSmall = t.labelSmall.fa(),
        )
    } catch (e: Throwable) {
        null
    }
}

private fun licenseText(ctx: Context): String {
    val sb = StringBuilder()
    try {
        sb.append(ctx.assets.open("licenses.txt").bufferedReader().use { it.readText() })
    } catch (_: Throwable) {
    }
    try {
        val ofl = ctx.assets.open("licenses/Vazirmatn-OFL.txt").bufferedReader().use { it.readText() }
        sb.append("\n\n----- Vazirmatn OFL -----\n\n")
        sb.append(ofl)
    } catch (_: Throwable) {
    }
    return sb.toString()
}

/** Hidden experimental feature: opens the system audio-effect control panel. */
private fun openEffectPanel(ctx: Context) {
    val i = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
        .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
        .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, ctx.packageName)
    try {
        ctx.startActivity(i)
        Toast.makeText(ctx, R.string.exp_opening, Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(ctx, R.string.exp_none, Toast.LENGTH_SHORT).show()
    }
}

/** Shows the audio output in use and whether the curve was picked automatically for it. */
@Composable
private fun OutputBar(output: OutputInfo, auto: Boolean, onAuto: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.output_now, output.label), style = MaterialTheme.typography.bodyMedium)
            if (auto) {
                Text(stringResource(R.string.auto_curve_hint), style = MaterialTheme.typography.bodySmall)
            } else {
                TextButton(onClick = onAuto) { Text(stringResource(R.string.use_auto_curve)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val ctx = LocalContext.current
    var reloadKey by remember { mutableIntStateOf(0) }
    val targets = remember(reloadKey) { Targets.load(ctx) }
    var tab by remember { mutableIntStateOf(0) }
    var pickedId by remember { mutableStateOf<String?>(null) }
    var eqBands by remember { mutableStateOf(List(9) { 0.0 }) }
    var showAbout by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }
    val output by rememberOutput()

    // Default curve: Harman In-Room, or Harman In-Ear 2019 while Bluetooth / wired headphones are the output.
    val autoId = if (output.headphones) "harman_inear_2019" else "harman_in_room"
    val pickedValid = pickedId != null && targets.any { it.id == pickedId }
    val effectiveId = if (pickedValid) pickedId!! else if (targets.any { it.id == autoId }) autoId else (targets.firstOrNull()?.id ?: "")

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    val full = stringResource(R.string.app_name)
                    val rest = full.removePrefix("Mr.").trim()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // tapping "Mr." ten times (within 2 s between taps) opens the experimental audio-effect panel
                        Text(
                            "Mr.",
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                val now = System.currentTimeMillis()
                                taps = if (now - lastTap > 2000) 1 else taps + 1
                                lastTap = now
                                if (taps >= 10) {
                                    taps = 0
                                    openEffectPanel(ctx)
                                }
                            },
                        )
                        Text(" " + rest)
                    }
                },
                actions = {
                    IconButton(onClick = { showAbout = true }) {
                        Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.about_open))
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_test)) },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.List, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_library)) },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_eq)) },
                )
            }
        },
    ) { pad ->
        Surface(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> Column(Modifier.fillMaxSize()) {
                    OutputBar(output, !pickedValid) { pickedId = null }
                    Box(Modifier.weight(1f)) {
                        TestScreen(
                            targets = targets,
                            selectedId = effectiveId,
                            onSelect = { pickedId = it },
                            onOpenLibrary = { tab = 1 },
                            onSendToEq = { v -> eqBands = v; tab = 2 },
                        )
                    }
                }
                1 -> LibraryScreen(
                    targets = targets,
                    selectedId = effectiveId,
                    onUse = { pickedId = it; tab = 0 },
                    onChanged = { reloadKey++ },
                )
                else -> EqualizerScreen(eqBands, output) { eqBands = it }
            }
        }
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text(stringResource(R.string.about_title)) },
            text = {
                Text(
                    licenseText(ctx),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text(stringResource(R.string.ok_btn)) } },
        )
    }
}
