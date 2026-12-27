package org.percin.ultimatelink

import java.io.File
import java.nio.file.Files

/**
 * Testler kullanıcının gerçek ayarlarına (~/.ultimatelink) dokunmasın: depo ilk kullanılmadan önce geçici bir klasöre
 * yönlendirilir. Depoya dolaylı da olsa erişen her test sınıfı `init` içinde [install] çağırmalıdır.
 */
internal object TestHome {
    init {
        val home = Files.createTempDirectory("ultimatelink-test").toFile()
        home.deleteOnExit()
        System.setProperty("user.home", home.path)
        PlatformStorage.putString("probe", "1")
        check(File(home, ".ultimatelink/settings.properties").exists()) { "Test deposu yönlendirilemedi" }
    }

    fun install() = Unit
}
