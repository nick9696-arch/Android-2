package com.example.tiltrunner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
        Modifier.fillMaxSize().background(ArcadeBg).padding(28.dp),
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
    }
}
