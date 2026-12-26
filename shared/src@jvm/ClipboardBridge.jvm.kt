package org.percin.ultimatelink

import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

/** Masaüstü pano erişimi (AWT sistem panosu). Başsız ortamda bağlanmaz. */
object JvmClipboard {
    fun install() {
        if (GraphicsEnvironment.isHeadless()) return
        ClipboardBridge.read = {
            try {
                val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                    clipboard.getData(DataFlavor.stringFlavor) as? String
                } else {
                    null
                }
            } catch (e: Throwable) {
                null // Pano başka uygulamada meşgul olabilir; sonraki yoklamada tekrar denenir.
            }
        }
        ClipboardBridge.write = { text ->
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }
}
