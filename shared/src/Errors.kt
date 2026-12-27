package org.percin.ultimatelink

/** Durum satırı ve günlük için hatanın kısa açıklaması: iletisi, yoksa türünün adı. */
internal fun Throwable.describe(): String? = message ?: this::class.simpleName
