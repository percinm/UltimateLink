package org.percin.ultimatelink

// iOS dışarıdan girdi enjeksiyonuna izin vermez; bu cihaz yalnızca izleyici/kontrol eden olabilir.
actual fun createInputInjector(): InputInjector? = null
