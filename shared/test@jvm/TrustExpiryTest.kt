package org.percin.ultimatelink

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.percin.ultimatelink.protocol.DeviceInfo
import org.percin.ultimatelink.protocol.SessionMode
import kotlin.test.*

/** Güven kaydının 90 günlük süresi cihaz başına ayarlanır. */
class TrustExpiryTest {
    init {
        TestHome.install()
    }

    private val now = PlatformStorage.nowMillis()
    private val expired = now - TrustStore.TRUST_TTL_MS - 60_000

    private fun client(id: String, lastUsed: Long = now, neverExpires: Boolean = false) =
        TrustedClient(id, "Cihaz $id", "belirtec-$id", SessionMode.CONTROL, lastUsed, neverExpires)

    @BeforeTest
    @AfterTest
    fun reset() {
        TrustStore.saveClients(emptyList())
        PlatformStorage.putString("setting.trustNeverExpires", "false")
    }

    @Test
    fun onlyDevicesWithExpiryAreDropped() {
        TrustStore.saveClients(listOf(client("a", expired), client("b", expired, neverExpires = true), client("c")))
        assertEquals(listOf("b", "c"), TrustStore.loadClients().map { it.id })
    }

    /** Alanı olmayan eski kayıt süreli sayılır. */
    @Test
    fun recordFromOlderVersionExpires() {
        PlatformStorage.putSecret("trusted_clients", """[{"id":"a","name":"A","token":"t","level":"VIEW","lastUsed":$now}]""")
        assertFalse(TrustStore.loadClients().single().neverExpires)
    }

    /** Eski genel ayar açıksa o anki kayıtlara bir kez aktarılır; sonradan eklenenleri etkilemez. */
    @Test
    fun legacyGlobalSettingMovesToExistingDevicesOnce() {
        PlatformStorage.putString("setting.trustNeverExpires", "true")
        TrustStore.saveClients(listOf(client("a", expired)))
        assertTrue(TrustStore.loadClients().single().neverExpires)
        TrustStore.saveClients(TrustStore.loadClients() + client("b"))
        assertEquals(listOf(true, false), TrustStore.loadClients().map { it.neverExpires })
    }

    @Test
    fun choiceIsPerDeviceAndPersisted() {
        TrustStore.saveClients(listOf(client("a"), client("b")))
        val approval = HostApproval(testContext())
        approval.setNeverExpires("a", true)
        assertEquals(listOf(true, false), approval.trusted.value.map { it.neverExpires })
        assertEquals(approval.trusted.value, TrustStore.loadClients())
    }

    /** Süre yeniden açılınca uzun süredir kullanılmayan kayıt hemen düşmez, 90 gün o andan başlar. */
    @Test
    fun enablingExpiryAgainStartsFromToday() {
        TrustStore.saveClients(listOf(client("a", expired, neverExpires = true)))
        HostApproval(testContext()).setNeverExpires("a", false)
        val saved = TrustStore.loadClients().single()
        assertFalse(saved.neverExpires)
        assertTrue(saved.lastUsed >= now)
    }

    private fun testContext() = SessionContext(DeviceInfo("host", "Host"), CoroutineScope(Job()))

    /** Kanıtlı cihaz yeniden hatırlanınca tercihi korunur; yalnızca aynı kimliği söyleyen cihaz devralamaz. */
    @Test
    fun choiceIsInheritedOnlyWithProof() {
        val known = client("a", neverExpires = true)
        TrustStore.saveClients(listOf(known))
        val approval = HostApproval(testContext())
        approval.remember(DeviceInfo("a", "A"), SessionMode.VIEW, known)
        assertTrue(approval.trusted.value.single().neverExpires)
        approval.remember(DeviceInfo("a", "A"), SessionMode.VIEW, known = null)
        assertFalse(approval.trusted.value.single().neverExpires)
    }
}
