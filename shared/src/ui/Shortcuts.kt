package org.percin.ultimatelink.ui

import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import org.percin.ultimatelink.protocol.*
import org.percin.ultimatelink.toShortcutKey

/**
 * Ekranda seçili ("yapışkan") düzenleyici tuşlar: bir sonraki tuşa/harfe uygulanır, sonra kapanır.
 * Win/Cmd her zaman host'ta Windows (macOS host'ta Cmd) tuşu olarak gider; Cmd→Ctrl çevirisi yapılmaz.
 */
class StickyModifiers {
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)
    var shift by mutableStateOf(false)
    var meta by mutableStateOf(false)

    val any: Boolean get() = ctrl || alt || shift || meta

    fun clear() {
        ctrl = false; alt = false; shift = false; meta = false
    }

    private fun send(key: ShortcutKey, onShortcut: (RemoteShortcutEvent) -> Unit) {
        onShortcut(RemoteShortcutEvent(key, ctrl, alt, shift, meta))
        clear()
    }

    /** Seçili düzenleyici tuş varsa kısayol olarak gider ve seçim kalkar; yoksa düz tuş. */
    fun sendKey(key: SpecialKey, onKey: (SpecialKey) -> Unit, onShortcut: (RemoteShortcutEvent) -> Unit) {
        if (any) send(key.toShortcutKey(), onShortcut) else onKey(key)
    }

    /** [sendKey] gibi; yalnızca tek harf/rakam/boşluk kısayol olabilir, kalanı metin olarak gider. */
    fun sendText(text: String, onText: (String) -> Unit, onShortcut: (RemoteShortcutEvent) -> Unit) {
        val direct = text.singleOrNull()?.let(::charToShortcutKey)
        if (any && direct != null) send(direct, onShortcut) else onText(text)
    }
}

/** Tek karakteri (harf, rakam, boşluk) kısayol tuşuna çevirir; değilse null. */
fun charToShortcutKey(c: Char): ShortcutKey? = when {
    c in 'a'..'z' -> ShortcutKey.valueOf(c.uppercaseChar().toString())
    c in 'A'..'Z' -> ShortcutKey.valueOf(c.toString())
    c in '0'..'9' -> ShortcutKey.valueOf("D$c")
    c == ' ' -> ShortcutKey.SPACE
    else -> null
}

private val composeToShortcut: Map<Key, ShortcutKey> = buildMap {
    val letters = listOf(
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
        Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
    )
    letters.forEachIndexed { i, k -> put(k, ShortcutKey.valueOf(('A' + i).toString())) }
    listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
        .forEachIndexed { i, k -> put(k, ShortcutKey.valueOf("D$i")) }
    listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12)
        .forEachIndexed { i, k -> put(k, ShortcutKey.valueOf("F${i + 1}")) }
    put(Key.Enter, ShortcutKey.ENTER); put(Key.NumPadEnter, ShortcutKey.ENTER)
    put(Key.Backspace, ShortcutKey.BACKSPACE); put(Key.Delete, ShortcutKey.DELETE)
    put(Key.Tab, ShortcutKey.TAB); put(Key.Escape, ShortcutKey.ESCAPE)
    put(Key.DirectionUp, ShortcutKey.UP); put(Key.DirectionDown, ShortcutKey.DOWN)
    put(Key.DirectionLeft, ShortcutKey.LEFT); put(Key.DirectionRight, ShortcutKey.RIGHT)
    put(Key.MoveHome, ShortcutKey.HOME); put(Key.MoveEnd, ShortcutKey.END)
    put(Key.PageUp, ShortcutKey.PAGE_UP); put(Key.PageDown, ShortcutKey.PAGE_DOWN)
    put(Key.Spacebar, ShortcutKey.SPACE)
}

/**
 * Fiziksel klavyede basılı tutulan tuşlar. Bırakmada karakter ve Shift değişmiş olabildiğinden, basışta hangi tuş
 * gönderildiyse o bırakılır.
 */
class HeldKeys(private val send: (RemoteKeyHoldEvent) -> Unit) {
    private val held = mutableMapOf<Key, ShortcutKey>()

    /** Basış ya da klavyenin yinelemesi. */
    fun press(key: Key, mapped: ShortcutKey, shift: Boolean) {
        val previous = held.put(key, mapped)
        if (previous != null && previous != mapped) send(RemoteKeyHoldEvent(previous, down = false))
        send(RemoteKeyHoldEvent(mapped, down = true, shift = shift))
    }

    /** Tuş buradan basılmadıysa `false`. */
    fun release(key: Key): Boolean {
        send(RemoteKeyHoldEvent(held.remove(key) ?: return false, down = false))
        return true
    }

    fun releaseAll() = held.keys.toList().forEach { release(it) }
}

/**
 * Uzak ekrana odaklıyken gelen fiziksel klavye olayını host'a gidecek şeye çevirir.
 * Ctrl/Alt/Cmd basılıysa kısayol, değilse özel tuş, harf/rakam/boşluk ya da (Türkçe dahil) yazılan metin.
 * [held] verilirse (host destekliyorsa) düzenleyicisiz tuşlar bırakılana kadar basılı kalır.
 * [ctrlIsCmd]: host Mac, bu cihaz değil; Ctrl+harf/rakam (Ctrl+C, Ctrl+V…) orada Cmd ile yapılır.
 * Cmd (Mac) host'ta Win tuşudur. İşlendiyse true (olay tüketilir).
 */
fun KeyEvent.forward(
    held: HeldKeys?,
    ctrlIsCmd: Boolean = false,
    onShortcut: (RemoteShortcutEvent) -> Unit,
    onText: (String) -> Unit,
): Boolean {
    if (type == KeyEventType.KeyUp) return held?.release(key) ?: false
    if (type != KeyEventType.KeyDown) return false
    fun plain(target: ShortcutKey, shift: Boolean) {
        if (held != null) held.press(key, target, shift) else onShortcut(RemoteShortcutEvent(target, shift = shift))
    }
    val mapped = composeToShortcut[key]
    val ctrl = isCtrlPressed
    val alt = isAltPressed
    val meta = isMetaPressed
    val char = utf16CodePoint.takeIf { it in 32 until 0xFFFF && it != 127 }?.toChar()

    // Ctrl+Alt birlikte, Windows/Linux'ta AltGr'dir (ör. @ ve € yazmak): kısayol değil, yazı.
    if (ctrl && alt && !meta && char != null && char != ' ') {
        onText(char.toString())
        return true
    }
    if (mapped != null && (ctrl || alt || meta)) {
        val asCmd = ctrlIsCmd && ctrl && !mapped.isNonPrinting && mapped != ShortcutKey.SPACE
        onShortcut(RemoteShortcutEvent(mapped, ctrl && !asCmd, alt, isShiftPressed, meta || asCmd))
        return true
    }
    if (mapped != null && mapped.isNonPrinting) {
        plain(mapped, isShiftPressed)
        return true
    }
    if (char != null) {
        // Düz harf/rakam/boşluk basış olarak gider (panoyu bozmaz, hızlıdır); Shift'li rakam ve diğer
        // karakterler (Türkçe harfler, noktalama) klavye düzeninden bağımsız olsun diye metin olarak gider.
        val direct = if (char.code < 128) charToShortcutKey(char) else null
        if (direct != null) {
            plain(direct, isShiftPressed && char != ' ')
        } else {
            onText(char.toString())
        }
        return true
    }
    return false
}

private val ShortcutKey.isNonPrinting: Boolean
    get() = when {
        this == ShortcutKey.SPACE -> false
        name.length == 1 -> false
        name.length == 2 && name[0] == 'D' && name[1].isDigit() -> false
        else -> true
    }

/** Düzenleyici tuş seçiciler + sık kullanılan kısayollar. [hostPlatform]: panodaki birincil tuşu (Ctrl/Cmd) belirler. */
@Composable
fun ShortcutBar(
    sticky: StickyModifiers,
    hostPlatform: DevicePlatform,
    onShortcut: (RemoteShortcutEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hostMac = hostPlatform == DevicePlatform.MACOS
    val metaLabel = if (hostMac) "Cmd" else "Win"
    // Pano kısayolları host'un kendi geleneğine göre gider: macOS'ta Cmd+C, diğerlerinde Ctrl+C.
    fun primary(key: ShortcutKey) = RemoteShortcutEvent(key, ctrl = !hostMac, meta = hostMac)
    ScrollingRow(modifier) {
        FilterChip(selected = sticky.ctrl, onClick = { sticky.ctrl = !sticky.ctrl }, label = { Text("Ctrl") })
        FilterChip(selected = sticky.alt, onClick = { sticky.alt = !sticky.alt }, label = { Text("Alt") })
        FilterChip(selected = sticky.shift, onClick = { sticky.shift = !sticky.shift }, label = { Text("Shift") })
        FilterChip(selected = sticky.meta, onClick = { sticky.meta = !sticky.meta }, label = { Text(metaLabel) })
        KeyButton("Kopyala") { onShortcut(primary(ShortcutKey.C)) }
        KeyButton("Yapıştır") { onShortcut(primary(ShortcutKey.V)) }
        KeyButton("Kes") { onShortcut(primary(ShortcutKey.X)) }
        KeyButton("Tümü") { onShortcut(primary(ShortcutKey.A)) }
        KeyButton("Geri al") { onShortcut(primary(ShortcutKey.Z)) }
        KeyButton("Alt+Tab") { onShortcut(RemoteShortcutEvent(ShortcutKey.TAB, alt = !hostMac, meta = hostMac)) }
        KeyButton(metaLabel) { onShortcut(RemoteShortcutEvent(ShortcutKey.META)) }
    }
}
