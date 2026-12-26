package org.percin.ultimatelink.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.percin.ultimatelink.*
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
            val fill by AppSettings.fillScreen.collectAsState()
            SettingsSection("Uzak ekranı sığdırma") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !fill, onClick = { AppSettings.setFillScreen(false) }, label = { Text("Tam sığdır (siyah kenarlı)") })
                    FilterChip(selected = fill, onClick = { AppSettings.setFillScreen(true) }, label = { Text("Ekranı doldur (kırpar)") })
                }
                Text(
                    "Tam sığdır: görüntü hiç bozulmaz ve kırpılmaz, en-boy oranı farklıysa kenarlarda siyah boşluk kalır. " +
                        "Ekranı doldur: kenar kalmaz ama uzak ekranın taşan kısımları görünmez.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        item {
            val quality by AppSettings.streamQuality.collectAsState()
            SettingsSection("Görüntü kalitesi") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StreamQuality.entries.forEach { option ->
                        FilterChip(
                            selected = quality == option,
                            onClick = { AppSettings.setStreamQuality(option) },
                            label = { Text(option.label) },
                        )
                    }
                }
                Text(
                    quality.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    "Başka bir cihazın ekranını izlerken geçerlidir; bir sonraki bağlantıda devreye girer. " +
                        "Gerçek hızı aşağıdaki Tanılama'da (kare/sn, Mbps, sınır nedeni) görebilirsin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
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
                if (PlatformUi.backgroundHostSupported) {
                    val backgroundHost by AppSettings.backgroundHost.collectAsState()
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Arka planda hazır bekle", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Uygulamayı kapatsan bile bu cihaz bulunur ve bağlantı kabul eder (sürekli bir bildirim gösterilir). " +
                                    "Pil kullanımını biraz artırır. Tamamen durdurmak için bildirimden ya da buradan kapat.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = backgroundHost, onCheckedChange = { AppSettings.setBackgroundHost(it) })
                    }
                }
                val clipboardSync by AppSettings.clipboardSync.collectAsState()
                if (ClipboardBridge.read != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Panoyu eşitle", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Kontrol oturumunda kopyaladığın metin karşı cihazın panosuna da gider (iki yönlü, yalnızca metin). " +
                                    "Şifre yöneticisinden kopyaladıkların da geçeceğini unutma; istemezsen kapat.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = clipboardSync, onCheckedChange = { AppSettings.setClipboardSync(it) })
                    }
                }
                val autoReconnect by AppSettings.autoReconnect.collectAsState()
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Kopunca otomatik yeniden bağlan", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Bağlantı beklenmedik şekilde kesilirse aynı cihaza, aynı modda sessizce yeniden bağlanılır. " +
                                "Yalnızca daha önce güvenilen cihazlarda çalışır; Kes'e basarsanız denenmez.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = autoReconnect, onCheckedChange = { AppSettings.setAutoReconnect(it) })
                }
            }
        }

        if (PlatformUi.supportsWindowFullscreen) {
            item {
                val compatible by AppSettings.compatibleCapture.collectAsState()
                SettingsSection("Ekran yakalama (bu bilgisayar paylaşılırken)") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Uyumlu yakalama (JPEG)", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Karşıdan görünen ekranda üst menü çubuğu ya da alttaki Dock/görev çubuğu eksikse aç: " +
                                    "bu yöntem sistem öğeleri dahil tüm ekranı alır. Daha yüksek gecikme ve daha düşük görüntü kalitesi demektir. " +
                                    "Sonraki bağlantıda geçerli olur.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = compatible, onCheckedChange = { AppSettings.setCompatibleCapture(it) })
                    }
                }
            }
        }

        if (PlatformUi.listAudioInputs != null) {
            item { HostAudioCard() }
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
            val serverEvents by org.percin.ultimatelink.net.ServerLog.events.collectAsState()
            SettingsSection("Tanılama") {
                Text(
                    stats.summary() + PlatformInfo.details.let { if (it.isEmpty()) "" else "\n$it" } +
                        serverEvents.let { if (it.isEmpty()) "" else "\n\nBağlantı olayları (→ giden, diğerleri gelen):\n" + it.joinToString("\n") },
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

/** Masaüstü host: bilgisayarın sesini göndermek için geri döngü giriş aygıtı seçimi. */
@Composable
private fun HostAudioCard() {
    val selected by AppSettings.hostAudioDevice.collectAsState()
    var devices by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) {
        devices = withContext(Dispatchers.IO) { runCatching { PlatformUi.listAudioInputs?.invoke().orEmpty() }.getOrDefault(emptyList()) }
    }
    SettingsSection("Bu bilgisayarın sesini gönder") {
        Text(
            "Bağlanan cihaz bu bilgisayarın sesini duyabilsin istiyorsan, sistem sesini yakalayan bir \"geri döngü\" giriş aygıtı seç: " +
                "macOS'ta BlackHole (sesi Çoklu Çıkış Aygıtı ile hem hoparlöre hem BlackHole'a yönlendir), " +
                "Windows'ta Stereo Mix ya da VB-Cable, Linux'ta \"Monitor of …\". MİKROFON SEÇME: sesin karşıya gider. " +
                "Değişiklik uygulamayı yeniden başlatınca geçerli olur.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        val list = devices
        if (list == null) {
            Text("Aygıtlar listeleniyor…", style = MaterialTheme.typography.bodySmall)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = selected.isBlank(),
                    onClick = { AppSettings.setHostAudioDevice("") },
                    label = { Text("Kapalı (ses gönderme)") },
                )
                list.forEach { name ->
                    FilterChip(
                        selected = selected == name,
                        onClick = { AppSettings.setHostAudioDevice(name) },
                        label = { Text(name) },
                    )
                }
                if (selected.isNotBlank() && selected !in list) {
                    Text("Seçili aygıt şu an bulunamıyor: $selected", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
