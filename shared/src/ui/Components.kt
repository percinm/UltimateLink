package org.percin.ultimatelink.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Birden çok ekranda kullanılan küçük bileşenler.

/** Düğme ve kartların en fazla genişliği: büyük pencerede uzamasınlar, küçük penceredeki boyutlarına yakın kalsınlar. */
internal val CONTENT_MAX_WIDTH = 640.dp

/** Ana ekran ve Ayarlar'ın kaydırılabilir sayfa düzeni; geniş pencerede içerik ortada durur. */
@Composable
internal fun PageList(content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    BoxWithConstraints(modifier = Modifier.fillMaxSize().safeContentPadding()) {
        // Kenar boşluğu listenin içindedir: imleç boşluktayken de sayfa kaydırılabilir.
        val side = ((maxWidth - CONTENT_MAX_WIDTH) / 2).coerceAtLeast(20.dp)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(horizontal = side, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
        PageScrollbar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(horizontal = 4.dp, vertical = 4.dp))
    }
}

/** İnce çerçeveli kart. */
@Composable
internal fun OutlinedSurface(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

/** Tam genişlikte, renkli zeminli kısa bildirim. */
@Composable
internal fun MessageBar(text: String, container: Color, content: Color) {
    Surface(shape = MaterialTheme.shapes.small, color = container) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = content,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** Küçük, soluk açıklama metni. */
@Composable
internal fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Solda başlık ve açıklama, sağda anahtar. */
@Composable
internal fun SwitchRow(title: String, detail: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            HintText(detail)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** Sığmazsa yana kaydırılan düğme satırı. */
@Composable
internal fun ScrollingRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** Bağlantıyı kesen kırmızı düğme. */
@Composable
internal fun DisconnectButton(
    label: String,
    onClick: () -> Unit,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        contentPadding = contentPadding,
    ) { Text(label) }
}

@Composable
internal fun KeyButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) { Text(label) }
}
