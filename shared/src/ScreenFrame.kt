package org.percin.ultimatelink

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Ekranda gösterilecek bir kare. Boyut baştan okunur: masaüstünde eskiyen karenin belleği hemen bırakılır ve [image]
 * artık okunamaz. Bu yüzden [image] yalnızca [videoFrameLock] içinde ve o anki son kare için kullanılmalıdır.
 */
class ScreenFrame(val image: ImageBitmap) {
    val width: Int = image.width
    val height: Int = image.height
}

/**
 * Son karenin çizilmesi ile yenisi gelince eskisinin bırakılmasını birbirinden ayırır. Kareleri kendisi bırakmayan
 * platformlarda yalnızca [block] çalışır.
 */
expect fun videoFrameLock(block: () -> Unit)
