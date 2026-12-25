package org.percin.ultimatelink.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Sunucu (gelen bağlantı) tarafının son olayları: Tanılama ekranında gösterilir. "Karşı cihaz bağlanıyor ama bu cihazda
 * hiçbir şey olmuyor" gibi durumlarda isteğin nerede takıldığını (bağlantı kabul / Hello / anahtar değişimi / onay) gösterir.
 */
object ServerLog {
    private const val MAX = 14
    private val _events = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = _events.asStateFlow()

    fun add(text: String) {
        _events.update { (it + text).takeLast(MAX) }
    }
}
