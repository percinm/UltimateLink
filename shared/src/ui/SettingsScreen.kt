package org.percin.ultimatelink.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.percin.ultimatelink.AppController
import org.percin.ultimatelink.WakeOnLanStatus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.percin.ultimatelink.AppSettings
import org.percin.ultimatelink.PlatformInfo
import org.percin.ultimatelink.PlatformUi
import org.percin.ultimatelink.ThemeMode
import org.percin.ultimatelink.net.DiscoveryStats

/** Ana ekranın sağ üstündeki ayarlar çarkı (elle çizilir; ikon paketi gerekmez). */
@Composable
internal fun SettingsButton(onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "Ayarlar" }) {
        Canvas(modifier = Modifier.size(24.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val stroke = 2.dp.toPx()
            val body = size.minDimension * 0.28f
            // Dişler: sekiz kısa çizgi.
            for (i in 0 until 8) {
                rotate(degrees = i * 45f, pivot = c) {
                    drawLine(
                        color = color,
                        start = Offset(c.x, c.y - body - stroke * 0.4f),
                        end = Offset(c.x, c.y - size.minDimension * 0.46f),
                        strokeWidth = stroke * 1.4f,
                        cap = StrokeCap.Round,
                    )
                }
            }
            drawCircle(color, radius = body, center = c, style = Stroke(width = stroke))
            drawCircle(color, radius = body * 0.35f, center = c)
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

/** Ayarlar: görünüm, cihaz adı, uyanık kalma, izinler, güvenilen cihazlar ve tanılama. */
@Composable
fun SettingsScreen(controller: AppController, stats: DiscoveryStats, onBack: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().safeContentPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ Geri") }
                Text("Ayarlar", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 4.dp))
            }
        }

        item {
            val mode by AppSettings.theme.collectAsState()
            SettingsSection("Görünüm") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { option ->
                        FilterChip(
                            selected = mode == option,
                            onClick = { AppSettings.setTheme(option) },
                            label = { Text(option.label) },
                        )
                    }
                }
            }
        }

        item {
            val saved by AppSettings.deviceName.collectAsState()
            var draft by remember(saved) { mutableStateOf(saved) }
            SettingsSection("Cihaz adı") {
                Text(
                    "Diğer cihazların listesinde böyle görünürsün. Boş bırakırsan cihazın kendi adı kullanılır. " +
                        "Değişiklik uygulama yeniden başlayınca geçerli olur.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(AppSettings.MAX_NAME_LENGTH) },
                    label = { Text("Şu an: ${controller.self.name}") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { AppSettings.setDeviceName(draft) },
                    enabled = draft.trim() != saved,
                ) { Text("Kaydet") }
            }
        }

        item {
            val keepAwake by AppSettings.keepAwake.collectAsState()
            SettingsSection("Bağlantı sürerken") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ekranı ve sistemi uyanık tut", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Bir oturum açıkken ekran kapanmaz, bilgisayar uykuya geçmez. Oturum bitince bırakılır.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = keepAwake, onCheckedChange = { AppSettings.setKeepAwake(it) })
                }
            }
        }

        val hasPermissions = PlatformUi.openControlSettings != null || PlatformUi.openAccessibilitySettings != null
        if (hasPermissions) {
            item {
                SettingsSection("Bu cihazın izinleri") {
                    PlatformUi.openControlSettings?.let { open ->
                        // Bu cihazın uzaktan kontrol edilebilmesi için Erişilebilirlik servisi elle açılmalı.
                        OutlinedButton(onClick = open) { Text("Kontrol edilmeye izin ver (Erişilebilirlik)") }
                    }
                    PermissionsCard()
                }
            }
        }

        if (PlatformUi.checkWakeOnLan != null) {
            item { WakeOnLanCard() }
        }

        item { TrustedClientsCard(controller) }

        item {
            SettingsSection("Tanılama") {
                Text(
                    stats.summary() + PlatformInfo.details.let { if (it.isEmpty()) "" else "\n$it" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Bu cihazın Wake-on-LAN ile kapalıyken uyandırılabilir olup olmadığı. Durum işletim sisteminden okunur;
 * okunamazsa "bilinmiyor" denir ve nasıl açılacağı yazılır.
 */
@Composable
private fun WakeOnLanCard() {
    val check = PlatformUi.checkWakeOnLan ?: return
    var status by remember { mutableStateOf<WakeOnLanStatus?>(null) }
    var checking by remember { mutableStateOf(true) }
    var round by remember { mutableStateOf(0) }
    LaunchedEffect(round) {
        checking = true
        status = withContext(Dispatchers.IO) { runCatching { check() }.getOrElse { WakeOnLanStatus(null, it.message.orEmpty()) } }
        checking = false
    }
    SettingsSection("Uzaktan uyandırma (Wake-on-LAN)") {
        val current = status
        Text(
            when {
                checking || current == null -> "Kontrol ediliyor…"
                current.enabled == true -> "Açık ✓"
                current.enabled == false -> "Kapalı ✗"
                else -> "Bilinmiyor"
            },
            style = MaterialTheme.typography.titleMedium,
            color = when (current?.enabled) {
                true -> MaterialTheme.colorScheme.primary
                false -> MaterialTheme.colorScheme.error
                null -> MaterialTheme.colorScheme.onSurface
            },
        )
        current?.let {
            Text(it.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = { round++ }, enabled = !checking) { Text("Yeniden kontrol et") }
    }
}
