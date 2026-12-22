package com.example.tiltrunner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.tiltrunner.data.Settings
import kotlin.math.roundToInt

private val ArcadeBg = Color(0xFF05060F)
private val Neon = Color(0xFF1AD9FF)
private val Pink = Color(0xFFFF4DA6)
private val Yellow = Color(0xFFFFE633)
private val Dim = Color(0xFFB7C4D6)

@Composable
fun MenuScreen(onStart: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    var highScore by remember { mutableIntStateOf(settings.highScore) }
    var soundOn by remember { mutableStateOf(settings.soundOn) }

    var musicVolume by remember { mutableFloatStateOf(settings.musicVolume) }
    var coinVolume by remember { mutableFloatStateOf(settings.coinVolume) }

    // Rekord aktualisieren, wenn man aus dem Spiel zurückkommt
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) highScore = settings.highScore
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().background(ArcadeBg).verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Text("TILT", color = Yellow, fontSize = 52.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black)
        Text("RUNNER", color = Pink, fontSize = 52.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black)
        Text("REKORD " + highScore.toString().padStart(6, '0'), color = Neon, fontSize = 18.sp, fontFamily = FontFamily.Monospace)
        Text(
            "NEIGEN: LENKEN\nTEMPO STEIGT VON SELBST: START 110 KM/H,\nJE 5000 M +5 KM/H, HOECHSTENS 180 KM/H\n" +
                "KLEINER RUCK NACH OBEN ODER TIPPEN: SPRINGEN\n(NUR VOR LUECKEN ODER BARRIEREN UEBER DIE GANZE BAHN)\n\n" +
                "BLOECKE UMFAEHRST DU, PENDELN WEICHST DU AUS.\nFALL AUF DIE UNTERE BAHN: SIE LAEUFT WEITER.\n1000 COINS = 1 LEBEN.",
            color = Dim,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Button(
            onClick = onStart,
            colors = ButtonDefaults.buttonColors(containerColor = Yellow, contentColor = Color.Black),
            modifier = Modifier.border(2.dp, Pink),
        ) {
            Text("START", fontSize = 22.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Black)
        }
        Button(
            onClick = {
                soundOn = !soundOn
                settings.soundOn = soundOn
            },
            colors = ButtonDefaults.buttonColors(containerColor = ArcadeBg, contentColor = if (soundOn) Neon else Dim),
            modifier = Modifier.border(2.dp, if (soundOn) Neon else Dim),
        ) {
            Text(if (soundOn) "TON: AN" else "TON: AUS", fontSize = 16.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        VolumeSlider("MUSIK", musicVolume, soundOn) {
            musicVolume = it
            settings.musicVolume = it
        }
        VolumeSlider("COINS", coinVolume, soundOn) {
            coinVolume = it
            settings.coinVolume = it
        }
    }
}

/** Lautstärkeregler 0..100 %; 50 % ist die normale Lautstärke. Bei "TON: AUS" ausgegraut. */
@Composable
private fun VolumeSlider(label: String, value: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val color = if (enabled) Neon else Dim
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = color, fontSize = 14.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(56.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            colors = SliderDefaults.colors(thumbColor = Yellow, activeTrackColor = Pink, inactiveTrackColor = Dim),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(
            (value * 100).roundToInt().toString() + "%",
            color = color,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(44.dp),
        )
    }
}
