package com.localcast.mobile.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localcast.mobile.SessionState
import com.localcast.mobile.discovery.Tv
import kotlinx.coroutines.delay

private val BgColor = Color(0xFF0A0A0B)
private val SurfaceColor = Color(0xFF131316)
private val LineColor = Color(0xFF26262B)
private val TextColor = Color(0xFFFAFAFA)
private val MutedColor = Color(0xFF8A8A93)
private val AccentColor = Color(0xFF5B8CFF)
private val ErrorColor = Color(0xFFFF6B6B)

@Composable
fun LocalCastApp(
    session: SessionState,
    tvs: List<Tv>,
    selected: Tv?,
    pin: String,
    quality: Int,
    notice: String?,
    onSelect: (Tv) -> Unit,
    onBack: () -> Unit,
    onPin: (String) -> Unit,
    onQuality: (Int) -> Unit,
    onMirror: () -> Unit,
    onStop: () -> Unit
) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentColor,
            onPrimary = Color.White,
            background = BgColor,
            surface = SurfaceColor,
            surfaceContainerHigh = SurfaceColor
        )
    ) {
        Box(Modifier.fillMaxSize().background(BgColor).safeDrawingPadding().imePadding()) {
            val error = notice ?: (session as? SessionState.Idle)?.error
            when {
                session is SessionState.Connecting -> ConnectingScreen(session.tvName, onStop)
                session is SessionState.Mirroring -> MirroringScreen(session, onStop)
                selected != null -> {
                    BackHandler(onBack = onBack)
                    PinScreen(selected, pin, quality, error, onBack, onPin, onQuality, onMirror)
                }
                else -> ListScreen(tvs, error, onSelect)
            }
        }
    }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

@Composable
private fun ErrorText(error: String?) {
    if (error != null) {
        Spacer(Modifier.height(16.dp))
        Text(error, color = ErrorColor, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ListScreen(tvs: List<Tv>, error: String?, onSelect: (Tv) -> Unit) {
    var manual by rememberSaveable { mutableStateOf(false) }
    if (manual) ManualDialog(onDismiss = { manual = false }) {
        manual = false
        onSelect(it)
    }
    Page {
        Text("LocalCast", color = TextColor, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        Text("Escolha a TV", color = MutedColor)
        ErrorText(error)
        Spacer(Modifier.height(24.dp))
        if (tvs.isEmpty()) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text(
                "Procurando TVs na rede Wi-Fi. Abra o LocalCast na TV.",
                color = MutedColor,
                textAlign = TextAlign.Center
            )
        }
        tvs.forEach { tv ->
            Row(
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .fillMaxWidth()
                    .background(SurfaceColor, RoundedCornerShape(14.dp))
                    .border(1.dp, LineColor, RoundedCornerShape(14.dp))
                    .clickable { onSelect(tv) }
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(tv.name, color = TextColor, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text(tv.host, color = MutedColor, fontSize = 13.sp)
                }
                Text(
                    if (tv.busy) "Ocupada" else "Disponível",
                    color = if (tv.busy) ErrorColor else AccentColor,
                    fontSize = 13.sp
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = { manual = true }) { Text("Digitar IP") }
    }
}

@Composable
private fun ManualDialog(onDismiss: () -> Unit, onConfirm: (Tv) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    val host = value.trim()
    val valid = host.split(".").let { parts -> parts.size == 4 && parts.all { (it.toIntOrNull() ?: -1) in 0..255 } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("IP da TV") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.replace(',', '.').take(15) },
                singleLine = true,
                placeholder = { Text("192.168.0.10") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(Tv("TV ($host)", host, 8765, false)) }) { Text("Continuar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun PinScreen(
    tv: Tv,
    pin: String,
    quality: Int,
    error: String?,
    onBack: () -> Unit,
    onPin: (String) -> Unit,
    onQuality: (Int) -> Unit,
    onMirror: () -> Unit
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Page {
        Text(tv.name, color = TextColor, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text("Digite o PIN exibido na TV", color = MutedColor)
        Spacer(Modifier.height(24.dp))
        BasicTextField(
            value = pin,
            onValueChange = { text -> onPin(text.filter { it.isDigit() }.take(4)) },
            modifier = Modifier.focusRequester(focus),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            decorationBox = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(4) { index ->
                        Box(
                            modifier = Modifier
                                .width(62.dp)
                                .height(78.dp)
                                .background(SurfaceColor, RoundedCornerShape(14.dp))
                                .border(1.dp, if (index == pin.length) AccentColor else LineColor, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(pin.getOrNull(index)?.toString() ?: "", color = TextColor, fontSize = 34.sp)
                        }
                    }
                }
            }
        )
        ErrorText(error)
        Spacer(Modifier.height(24.dp))
        Text("Qualidade", color = MutedColor, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(720, 1080).forEach { option ->
                val active = option == quality
                Text(
                    "${option}p",
                    color = if (active) Color.White else MutedColor,
                    modifier = Modifier
                        .background(if (active) AccentColor else SurfaceColor, RoundedCornerShape(10.dp))
                        .clickable { onQuality(option) }
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onMirror, enabled = pin.length == 4, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Espelhar")
        }
        TextButton(onClick = onBack) { Text("Voltar") }
    }
}

@Composable
private fun ConnectingScreen(tvName: String, onCancel: () -> Unit) {
    Page {
        Spacer(Modifier.height(120.dp))
        CircularProgressIndicator()
        Spacer(Modifier.height(24.dp))
        Text("Conectando a $tvName...", color = TextColor, textAlign = TextAlign.Center)
        TextButton(onClick = onCancel) { Text("Cancelar") }
    }
}

@Composable
private fun MirroringScreen(session: SessionState.Mirroring, onStop: () -> Unit) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(session.since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val seconds = ((now - session.since) / 1000).coerceAtLeast(0)
    Page {
        Spacer(Modifier.height(80.dp))
        Text("Espelhando para", color = MutedColor)
        Text(session.tvName, color = TextColor, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        Text(
            "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60),
            color = AccentColor,
            fontSize = 48.sp
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onStop, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Parar") }
        Spacer(Modifier.height(16.dp))
        Text("Você pode usar outros apps enquanto espelha.", color = MutedColor, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}
