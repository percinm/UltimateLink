package org.percin.ultimatelink.ui

import androidx.compose.foundation.background
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import org.percin.ultimatelink.protocol.FullscreenKind
import org.percin.ultimatelink.protocol.RemoteService
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.percin.ultimatelink.ActiveSession
import org.percin.ultimatelink.protocol.MediaKey
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import org.percin.ultimatelink.protocol.SpecialKey
import kotlin.math.max
import kotlin.math.min

/** Parmak hareketinin hareket sayılması için dokunma toleransı (dp). */
private const val TAP_SLOP_DP = 8f

/** Bu süreden kısa dokunuş "tık" sayılır (ms). */
private const val TAP_MAX_MS = 250L

/** Tek parmak kıpırdamadan bu kadar basılı kalırsa sağ tık yapılır (ms), parmak kalkmayı beklemeden. */
private const val LONG_PRESS_MS = 450L

/** Tıktan sonra bu süre içinde yeniden basılıp tutulursa sürükleme (tık-basılı tut) başlar (ms). */
private const val DRAG_WINDOW_MS = 300L

/** Hareket mesajlarını en sık bu aralıkla göndeririz (ms): kanalı boğmadan akıcı kalır. */
private const val FLUSH_MS = 8L

/** İki parmakla bu kadar dp kaydırmak bir tekerlek çentiği eder. */
private const val SCROLL_DP_PER_NOTCH = 18f

/**
 * Görüntüsüz mod: ekran yok, tüm alan touchpad. Tek parmak = imleç, dokunma = tık, çift dokunma = çift tık,
 * dokun-bırak-tekrar bas-sürükle = sürükle-bırak, kıpırdamadan uzun basma = sağ tık, iki parmak dokunma = sağ tık, iki parmak kaydırma = tekerlek.
 * Altta medya/ses tuşları, yön tuşları ve yazı alanı.
 */
@Composable
fun TouchpadScreen(
    session: ActiveSession,
    onMove: (Float, Float) -> Unit,
    onButton: (PointerAction, PointerButton) -> Unit,
    onScroll: (Float) -> Unit,
    onMedia: (MediaKey) -> Unit,
    onService: (RemoteService) -> Unit,
    onFullscreen: (FullscreenKind) -> Unit,
    onText: (String) -> Unit,
    onKey: (SpecialKey) -> Unit,
    onDisconnect: () -> Unit,
    notice: String? = null,
) {
    val latestMove by rememberUpdatedState(onMove)
    val latestButton by rememberUpdatedState(onButton)
    val latestScroll by rememberUpdatedState(onScroll)
    var sensitivity by remember { mutableStateOf(1.0f) }
    val latestSensitivity by rememberUpdatedState(sensitivity)
    var keyboardOpen by remember { mutableStateOf(false) }
    var hintVisible by remember { mutableStateOf(true) }

    val touchpad = Modifier.pointerInput(Unit) {
        var lastTapUpAt = Long.MIN_VALUE / 2
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            hintVisible = false
            val startAt = down.uptimeMillis
            val density = this.density
            val slop = TAP_SLOP_DP * density
            val dragMode = startAt - lastTapUpAt <= DRAG_WINDOW_MS
            if (dragMode) latestButton(PointerAction.DOWN, PointerButton.LEFT)

            var maxPointers = 1
            var travel = 0f
            var moving = false
            var pending = Offset.Zero
            var lastFlushAt = startAt
            var scrollPx = 0f
            var previousCentroid = down.position
            var previousCount = 1
            var lastAt = startAt
            var longPressed = false

            while (true) {
                // İlk basışta (sürükleme modunda değilken) kıpırdamadan beklenirse sağ tık: süre dolunca olay gelmese de uyanırız.
                val waitingForLongPress = !dragMode && !longPressed && maxPointers == 1 && !moving && travel <= slop
                val event = if (waitingForLongPress) {
                    withTimeoutOrNull((LONG_PRESS_MS - (lastAt - startAt)).coerceAtLeast(1L)) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                if (event == null) {
                    longPressed = true
                    lastTapUpAt = Long.MIN_VALUE / 2
                    latestButton(PointerAction.DOWN, PointerButton.RIGHT)
                    latestButton(PointerAction.UP, PointerButton.RIGHT)
                    continue
                }
                if (longPressed) {
                    // Sağ tıktan sonra parmak kalkana kadar hiçbir şey yapma.
                    if (event.changes.none { it.pressed }) break
                    event.changes.forEach { it.consume() }
                    continue
                }
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                lastAt = pressed.maxOf { it.uptimeMillis }
                maxPointers = max(maxPointers, pressed.size)

                val centroid = pressed.centroid()
                // Parmak sayısı değişince merkez sıçrar; o kareyi hareket sayma.
                val delta = if (pressed.size == previousCount) centroid - previousCentroid else Offset.Zero
                previousCentroid = centroid
                previousCount = pressed.size
                travel += delta.getDistance()

                if (pressed.size >= 2) {
                    // Doğal kaydırma: parmak yukarı → içerik yukarı (tekerlek aşağı).
                    scrollPx -= delta.y
                    val step = SCROLL_DP_PER_NOTCH * density
                    if (kotlin.math.abs(scrollPx) >= step) {
                        latestScroll(scrollPx / step)
                        scrollPx = 0f
                    }
                } else if (maxPointers == 1) {
                    // dp cinsinden hız → hızlanma eğrisi: yavaş harekette hassas, hızlıda uzun menzil.
                    val deltaDp = delta / density
                    val speed = deltaDp.getDistance()
                    val gain = (1.6f + min(speed, 24f) * 0.12f) * latestSensitivity
                    pending += deltaDp * gain
                    if (!moving && (travel > slop || dragMode && travel > 0f)) moving = true
                    if (moving && lastAt - lastFlushAt >= FLUSH_MS) {
                        latestMove(pending.x, pending.y)
                        pending = Offset.Zero
                        lastFlushAt = lastAt
                    }
                }
                event.changes.forEach { it.consume() }
            }

            if (moving && pending != Offset.Zero) latestMove(pending.x, pending.y)
            val duration = lastAt - startAt
            when {
                longPressed -> Unit
                dragMode -> {
                    latestButton(PointerAction.UP, PointerButton.LEFT)
                    lastTapUpAt = Long.MIN_VALUE / 2
                }
                maxPointers == 1 && travel <= slop && duration <= TAP_MAX_MS -> {
                    latestButton(PointerAction.DOWN, PointerButton.LEFT)
                    latestButton(PointerAction.UP, PointerButton.LEFT)
                    lastTapUpAt = lastAt
                }
                maxPointers == 2 && travel <= slop * 2 && duration <= TAP_MAX_MS -> {
                    latestButton(PointerAction.DOWN, PointerButton.RIGHT)
                    latestButton(PointerAction.UP, PointerButton.RIGHT)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeContentPadding()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Üst çubuk: kime bağlı olduğun ve tek bir kırmızı düğme (bağlantıyı kes).
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(session.peer.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    "${session.mode.label} kontrol",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onDisconnect,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            ) { Text("Kes") }
        }

        notice?.let {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        // Tuşlar (Esc, yön, Enter...) nadiren gerekir: touchpad'in üstünde, kaydırılabilir tek ince satır.
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyButton("Tam ekran") { onFullscreen(FullscreenKind.VIDEO) }
            KeyButton("Pencere tam ekran") { onFullscreen(FullscreenKind.WINDOW) }
            KeyButton("Esc") { onKey(SpecialKey.ESCAPE) }
            KeyButton("←") { onKey(SpecialKey.LEFT) }
            KeyButton("↑") { onKey(SpecialKey.UP) }
            KeyButton("↓") { onKey(SpecialKey.DOWN) }
            KeyButton("→") { onKey(SpecialKey.RIGHT) }
            KeyButton("⏎") { onKey(SpecialKey.ENTER) }
            KeyButton("Boşluk") { onKey(SpecialKey.SPACE) }
            KeyButton("⌫") { onKey(SpecialKey.BACKSPACE) }
            KeyButton("Tab") { onKey(SpecialKey.TAB) }
        }

        // Hazır hizmetler: host'ta uygulama varsa o, yoksa site açılır.
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RemoteService.entries.forEach { service -> KeyButton(service.label) { onService(service) } }
        }

        // Touchpad: ekranın tamamını dolduran tek büyük yüzey. Yönerge ilk dokunuşta kaybolur.
        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(modifier = Modifier.fillMaxSize().then(touchpad), contentAlignment = Alignment.Center) {
                if (hintVisible) {
                    Text(
                        "Tek parmak: imleç\ndokun: tık, iki kez dokun: çift tık\n" +
                            "dokun, bırak, tekrar bas ve sürükle: sürükle-bırak\n" +
                            "uzun bas ya da iki parmakla dokun: sağ tık, iki parmakla kaydır: tekerlek",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("İmleç hızı", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = sensitivity,
                onValueChange = { sensitivity = it },
                valueRange = 0.4f..3f,
                modifier = Modifier.weight(1f),
            )
        }

        // Medya: oynat/duraklat tek dolu düğme; oynatma ve ses grupları eşit genişlikte.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PadButton("⏮", Modifier.weight(1f)) { onMedia(MediaKey.PREVIOUS) }
            PadButton("⏯", Modifier.weight(1.4f), primary = true) { onMedia(MediaKey.PLAY_PAUSE) }
            PadButton("⏭", Modifier.weight(1f)) { onMedia(MediaKey.NEXT) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PadButton("Ses −", Modifier.weight(1f)) { onMedia(MediaKey.VOLUME_DOWN) }
            PadButton("Sessiz", Modifier.weight(1f)) { onMedia(MediaKey.MUTE) }
            PadButton("Ses +", Modifier.weight(1f)) { onMedia(MediaKey.VOLUME_UP) }
        }

        OutlinedButton(
            onClick = { keyboardOpen = !keyboardOpen },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (keyboardOpen) "Klavyeyi kapat" else "Klavye") }

        if (keyboardOpen) {
            RemoteTextInput(onText = onText, onKey = onKey, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Medya düğmesi: büyük dokunma alanı; [primary] tek vurgulu düğme içindir. */
@Composable
private fun PadButton(label: String, modifier: Modifier, primary: Boolean = false, onClick: () -> Unit) {
    if (primary) {
        Button(onClick = onClick, modifier = modifier.height(52.dp)) { Text(label, style = MaterialTheme.typography.titleMedium) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier.height(52.dp)) { Text(label, style = MaterialTheme.typography.titleMedium) }
    }
}

private fun List<PointerInputChange>.centroid(): Offset {
    var x = 0f
    var y = 0f
    for (change in this) {
        x += change.position.x
        y += change.position.y
    }
    return Offset(x / size, y / size)
}
