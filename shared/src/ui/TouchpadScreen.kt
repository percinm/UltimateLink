package org.percin.ultimatelink.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.percin.ultimatelink.ActiveSession
import org.percin.ultimatelink.AppController
import org.percin.ultimatelink.PlatformUi
import org.percin.ultimatelink.protocol.*

private val TOUCHPAD_KEYS = listOf(
    "Esc" to SpecialKey.ESCAPE,
    "←" to SpecialKey.LEFT,
    "↑" to SpecialKey.UP,
    "↓" to SpecialKey.DOWN,
    "→" to SpecialKey.RIGHT,
    "⏎" to SpecialKey.ENTER,
    "Boşluk" to SpecialKey.SPACE,
    "⌫" to SpecialKey.BACKSPACE,
    "Tab" to SpecialKey.TAB,
)

private const val TOUCH_HINT = "Tek parmak: imleç\ndokun: tık, iki kez dokun: çift tık\n" +
    "dokun, bırak, tekrar bas ve sürükle: sürükle-bırak\n" +
    "uzun bas ya da iki parmakla dokun: sağ tık, iki parmakla kaydır: tekerlek"

private const val MOUSE_HINT = "Fareyi burada oynat: imleç\nsol, sağ ve orta tuş olduğu gibi çalışır\n" +
    "sol tuşu basılı tutup çek: sürükle-bırak\ntekerlek: kaydırma"

/**
 * Görüntüsüz mod: ekran yok, tüm alan touchpad. Tek parmak = imleç, dokunma = tık, çift dokunma = çift tık,
 * dokun-bırak-tekrar bas-sürükle = sürükle-bırak, kıpırdamadan uzun basma = sağ tık, iki parmak dokunma = sağ tık, iki parmak kaydırma = tekerlek.
 * Masaüstünde fare gerçek fare gibi çalışır (`TouchpadMouse`).
 * Altta medya/ses tuşları, yön tuşları ve yazı alanı.
 */
@Composable
fun TouchpadScreen(session: ActiveSession, controller: AppController) {
    val notice by controller.hostNotice.collectAsState()
    var sensitivity by remember { mutableStateOf(1.0f) }
    var keyboardOpen by remember { mutableStateOf(false) }
    // Artınca açık olan yazı alanı da yeniden odaklanır.
    var searches by remember { mutableStateOf(0) }
    var hintVisible by remember { mutableStateOf(true) }
    val sticky = remember { StickyModifiers() }
    val actions = remember(controller) {
        object : TouchpadActions {
            override fun move(dx: Float, dy: Float) = controller.sendMove(dx, dy)
            override fun button(action: PointerAction, button: PointerButton) = controller.sendButton(action, button)
            override fun scroll(amount: Float) = controller.sendScroll(amount)
        }
    }
    val gestures = remember(actions) { TouchpadGestures(actions) { sensitivity } }
    val mouse = remember(actions) { TouchpadMouse(actions) { sensitivity } }

    // Tüm sayfa kaydırılabilir: yatay ya da küçük ekranda alttaki düğmelere ulaşılabilsin. Touchpad yüzeyi hareketleri
    // tükettiği için üstünde sürüklemek sayfayı kaydırmaz.
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val padHeight = (maxHeight - 320.dp).coerceAtLeast(220.dp)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeContentPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ControlColumn {
                // Üst çubuk: kime bağlı olduğun ve tek bir kırmızı düğme (bağlantıyı kes).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(session.peer.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        HintText("${session.mode.label} kontrol")
                    }
                    DisconnectButton("Kes", controller::disconnect, PaddingValues(horizontal = 16.dp, vertical = 6.dp))
                }

                notice?.let { MessageBar(it, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) }

                // Tuşlar (Esc, yön, Enter...) nadiren gerekir: touchpad'in üstünde, kaydırılabilir tek ince satır.
                ScrollingRow {
                    KeyButton("Tam ekran") { controller.sendFullscreen(FullscreenKind.VIDEO) }
                    KeyButton("Pencere tam ekran") { controller.sendFullscreen(FullscreenKind.WINDOW) }
                    TOUCHPAD_KEYS.forEach { (label, key) -> KeyButton(label) { controller.sendKey(key) } }
                }

                // Hazır hizmetler: host'ta uygulama varsa o, yoksa site açılır.
                ScrollingRow {
                    if (session.search) {
                        KeyButton("YouTube'da ara") {
                            controller.sendFocusSearch()
                            keyboardOpen = true
                            searches++
                        }
                    }
                    RemoteService.entries.forEach { service -> KeyButton(service.label) { controller.sendService(service) } }
                }
            }

            // Touchpad: ekranın tamamını dolduran tek büyük yüzey. Yönerge ilk dokunuşta kaybolur.
            Surface(
                modifier = Modifier.fillMaxWidth().height(padHeight),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize()
                        .touchpad(gestures) { hintVisible = false }
                        .touchpadMouse(mouse, actions) { hintVisible = false },
                    contentAlignment = Alignment.Center,
                ) {
                    if (hintVisible) {
                        Text(
                            if (PlatformUi.supportsWindowFullscreen) MOUSE_HINT else TOUCH_HINT,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
            }

            ControlColumn {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HintText("İmleç hızı")
                    Slider(
                        value = sensitivity,
                        onValueChange = { sensitivity = it },
                        valueRange = 0.4f..3f,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Medya: oynat/duraklat tek dolu düğme; oynatma ve ses grupları eşit genişlikte.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PadButton("⏮", Modifier.weight(1f)) { controller.sendMedia(MediaKey.PREVIOUS) }
                    PadButton("⏯", Modifier.weight(1.4f), primary = true) { controller.sendMedia(MediaKey.PLAY_PAUSE) }
                    PadButton("⏭", Modifier.weight(1f)) { controller.sendMedia(MediaKey.NEXT) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PadButton("Ses −", Modifier.weight(1f)) { controller.sendMedia(MediaKey.VOLUME_DOWN) }
                    PadButton("Sessiz", Modifier.weight(1f)) { controller.sendMedia(MediaKey.MUTE) }
                    PadButton("Ses +", Modifier.weight(1f)) { controller.sendMedia(MediaKey.VOLUME_UP) }
                }

                OutlinedButton(
                    onClick = { keyboardOpen = !keyboardOpen },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (keyboardOpen) "Klavyeyi kapat" else "Klavye") }

                if (keyboardOpen) {
                    key(searches) {
                        RemoteTextInput(
                            onText = { sticky.sendText(it, controller::sendText, controller::sendShortcut) },
                            onKey = { sticky.sendKey(it, controller::sendKey, controller::sendShortcut) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    ShortcutBar(sticky, session.peer.platform, controller::sendShortcut)
                }
            }
        }
    }
}

/** Touchpad'in üstündeki ve altındaki düğmeler: yüzey pencereyi doldurur, düğmeler geniş pencerede uzamaz. */
@Composable
private fun ControlColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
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
