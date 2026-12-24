package org.percin.ultimatelink

import com.sun.jna.Library
import com.sun.jna.Native
import java.util.concurrent.locks.LockSupport

private interface Kernel32Lib : Library {
    fun SetThreadExecutionState(flags: Int): Int
}

/**
 * Masaüstünde oturum sürerken ekranın kapanmasını ve sistemin uykuya geçmesini engeller.
 * macOS: `caffeinate`, Windows: SetThreadExecutionState (JNA), Linux: `systemd-inhibit`.
 * Herhangi biri yoksa ya da başarısız olursa sessizce atlanır; uygulama etkilenmez.
 */
object KeepAwake {
    private const val ES_CONTINUOUS = 0x80000000.toInt()
    private const val ES_SYSTEM_REQUIRED = 0x00000001
    private const val ES_DISPLAY_REQUIRED = 0x00000002

    private var process: Process? = null
    private var windowsThread: Thread? = null

    /** Masaüstü kabuğu açılışta bir kez çağırır. */
    fun install() {
        PlatformUi.setKeepAwake = { enabled -> set(enabled) }
    }

    @Synchronized
    fun set(enabled: Boolean) {
        release()
        if (!enabled) return
        val os = System.getProperty("os.name").orEmpty().lowercase()
        runCatching {
            when {
                "mac" in os || "darwin" in os -> {
                    // -d ekran, -i boşta kalma, -s güç kaynağındayken sistem uykusu; üst süreç bitince kendiliğinden kalkar.
                    process = ProcessBuilder("caffeinate", "-d", "-i", "-s", "-w", ProcessHandle.current().pid().toString())
                        .redirectErrorStream(true).start()
                }
                "win" in os -> startWindows()
                else -> {
                    process = ProcessBuilder(
                        "systemd-inhibit", "--what=idle:sleep", "--who=UltimateLink",
                        "--why=Uzaktan oturum sürüyor", "sleep", "infinity",
                    ).redirectErrorStream(true).start()
                }
            }
        }
    }

    private fun startWindows() {
        // Uyku durumu çağıran iş parçacığına bağlıdır: ayrı bir iş parçacığı onu tutar ve bırakırken sıfırlar.
        val thread = Thread({
            val lib = Native.load("kernel32", Kernel32Lib::class.java)
            lib.SetThreadExecutionState(ES_CONTINUOUS or ES_SYSTEM_REQUIRED or ES_DISPLAY_REQUIRED)
            while (!Thread.currentThread().isInterrupted) LockSupport.park()
            lib.SetThreadExecutionState(ES_CONTINUOUS)
        }, "ultimatelink-keep-awake")
        thread.isDaemon = true
        thread.start()
        windowsThread = thread
    }

    private fun release() {
        process?.destroy()
        process = null
        windowsThread?.interrupt()
        windowsThread = null
    }
}
