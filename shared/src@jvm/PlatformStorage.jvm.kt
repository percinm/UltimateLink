package org.percin.ultimatelink

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties
import java.util.UUID

actual object PlatformStorage {
    private val file = File(System.getProperty("user.home"), ".ultimatelink/settings.properties")
    private val lock = Any()

    actual fun getString(key: String): String? = synchronized(lock) { load().getProperty(key) }

    actual fun putString(key: String, value: String) {
        synchronized(lock) {
            val properties = load()
            properties.setProperty(key, value)
            write(properties)
        }
    }

    actual fun getSecret(key: String): String? = getString(key)

    actual fun putSecret(key: String, value: String) = putString(key, value)

    actual fun nowMillis(): Long = System.currentTimeMillis()

    actual fun newToken(): String = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")

    /**
     * Güven belirteçleri burada durur: dizin ve dosya baştan yalnızca bu kullanıcıya açık oluşturulur
     * (önce geniş izinle yazıp sonra kısmak yerine), dosya geçici dosyadan atomik taşınır.
     * POSIX olmayan dosya sistemlerinde (Windows) kullanıcı profilinin kendi erişim denetimi geçerlidir.
     */
    private fun write(properties: Properties) {
        val dir = file.parentFile.toPath()
        val posix = runCatching { PosixFilePermissions.fromString("rwx------") }.getOrNull()
        if (!Files.exists(dir)) {
            try {
                Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            } catch (e: UnsupportedOperationException) {
                Files.createDirectories(dir)
            }
        } else if (posix != null) {
            runCatching { Files.setPosixFilePermissions(dir, posix) }
        }
        val tmp = try {
            Files.createTempFile(dir, "settings", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } catch (e: UnsupportedOperationException) {
            Files.createTempFile(dir, "settings", ".tmp")
        }
        try {
            Files.newOutputStream(tmp).use { properties.store(it, "UltimateLink") }
            try {
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    private fun load(): Properties = Properties().also { properties ->
        if (file.exists()) runCatching { file.inputStream().use { properties.load(it) } }
    }
}
