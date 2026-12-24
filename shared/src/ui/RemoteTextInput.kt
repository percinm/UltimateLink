package org.percin.ultimatelink.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import org.percin.ultimatelink.protocol.SpecialKey

/** Alanın içinde hep bulunan görünmez karakter: silme tuşu, silecek bir şey olsun diye. */
private const val SENTINEL = "\u200B"

private fun fresh() = TextFieldValue(SENTINEL, TextRange(SENTINEL.length))

/**
 * Uzak cihaza yazmak için alan. Yazılan her şey anında [onText] ile gider ve alan boşaltılır.
 *
 * Silme: alan boşken telefon klavyesi silme için olay üretmez. Bu yüzden alanda hep görünmez bir
 * karakter durur; klavyenin silme tuşu onu silerse bu, uzak cihaza Backspace olarak gider.
 * Fiziksel klavyeden gelen Backspace, Delete, Enter, Tab, Esc ve ok tuşları da doğrudan iletilir.
 */
@Composable
fun RemoteTextInput(
    onText: (String) -> Unit,
    onKey: (SpecialKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    var field by remember { mutableStateOf(fresh()) }
    // Alan açılır açılmaz odaklanır: telefon klavyesi hemen çıkar, silme tuşu doğrudan çalışır.
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    OutlinedTextField(
        value = field,
        onValueChange = { value ->
            val text = value.text
            when {
                // Görünmez karakter silindi: klavyenin silme tuşu uzak cihazda Backspace olur.
                !text.contains(SENTINEL) && text.isEmpty() -> onKey(SpecialKey.BACKSPACE)
                else -> text.replace(SENTINEL, "").takeIf { it.isNotEmpty() }?.let(onText)
            }
            field = fresh()
        },
        label = { Text("Yaz (anında gönderilir)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onKey(SpecialKey.ENTER) }),
        modifier = modifier.focusRequester(focus).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val special = when (event.key) {
                Key.Backspace -> SpecialKey.BACKSPACE
                Key.Delete -> SpecialKey.DELETE
                Key.Enter, Key.NumPadEnter -> SpecialKey.ENTER
                Key.Tab -> SpecialKey.TAB
                Key.Escape -> SpecialKey.ESCAPE
                Key.DirectionLeft -> SpecialKey.LEFT
                Key.DirectionRight -> SpecialKey.RIGHT
                Key.DirectionUp -> SpecialKey.UP
                Key.DirectionDown -> SpecialKey.DOWN
                else -> null
            }
            if (special != null) {
                onKey(special)
                true
            } else {
                false
            }
        },
    )
}
