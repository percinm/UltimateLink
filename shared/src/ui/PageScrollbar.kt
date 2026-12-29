package org.percin.ultimatelink.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Sayfanın sağ kenarındaki, tutulup sürüklenebilen kaydırma çubuğu. Yalnızca masaüstünde görünür ve içerik ekrana
 * sığıyorsa gizlenir; telefonda sayfa parmakla kaydırıldığı için boştur.
 */
@Composable
internal expect fun PageScrollbar(state: LazyListState, modifier: Modifier)
