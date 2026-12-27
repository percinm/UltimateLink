package org.percin.ultimatelink

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Bu bilgisayarın işletim sistemi. "darwin" içinde "win" geçtiği için macOS önce denetlenir. */
internal object HostOs {
    private val name = System.getProperty("os.name").orEmpty().lowercase()

    val isMac = "mac" in name || "darwin" in name
    val isWindows = !isMac && "win" in name
    val isLinux = !isMac && !isWindows && ("nux" in name || "nix" in name)
}

/** İşleri sırayla yürüten, uygulamanın kapanmasını engellemeyen tek iş parçacığı. */
internal fun daemonExecutor(threadName: String): ExecutorService =
    Executors.newSingleThreadExecutor { Thread(it, threadName).apply { isDaemon = true } }
