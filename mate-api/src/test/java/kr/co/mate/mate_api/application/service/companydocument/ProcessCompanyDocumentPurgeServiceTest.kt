package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgePersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class ProcessCompanyDocumentPurgeServiceTest {
    @Test
    fun `claim이 없으면 storage와 완료 transaction을 호출하지 않는다`() {
        val persistence = FakePersistence(null)
        val storage = FakeStorage(emptyMap())

        val processed = service(persistence, storage).processNext()

        assertThat(processed).isFalse()
        assertThat(storage.requested).isEmpty()
        assertThat(persistence.completed).isNull()
        assertThat(persistence.failed).isNull()
    }

    @Test
    fun `storage 일부 실패는 metadata를 완료하지 않고 1분 뒤 재시도를 남긴다`() {
        val managed = location("managed")
        val quarantine = location("quarantine")
        val claim = claim(listOf(managed, quarantine))
        val persistence = FakePersistence(claim)
        val storage = FakeStorage(mapOf(managed to true, quarantine to false))

        val processed = service(persistence, storage).processNext()

        assertThat(processed).isTrue()
        assertThat(storage.requested).containsExactly(managed, quarantine)
        assertThat(persistence.completed).isNull()
        assertThat(persistence.failed?.retryAt).isEqualTo(NOW.plusMinutes(1))
        assertThat(persistence.failed?.attemptCount).isEqualTo(1)
    }

    @Test
    fun `모든 exact key 삭제 성공 뒤에만 같은 lease로 metadata purge를 완료한다`() {
        val locations = listOf(location("managed"), location("quarantine"))
        val claim = claim(locations)
        val persistence = FakePersistence(claim)
        val storage = FakeStorage(locations.associateWith { true })

        val processed = service(persistence, storage).processNext()

        assertThat(processed).isTrue()
        assertThat(persistence.failed).isNull()
        assertThat(persistence.completed?.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(persistence.completed?.leaseOwner).isEqualTo(LEASE_OWNER)
        assertThat(persistence.completed?.attemptCount).isEqualTo(1)
    }

    @Test
    fun `storage 예외 메시지는 service 밖으로 전파하지 않고 재시도한다`() {
        val target = location("managed")
        val persistence = FakePersistence(claim(listOf(target)))
        val storage = FakeStorage(emptyMap(), throwOn = target)

        assertThat(service(persistence, storage).processNext()).isTrue()

        assertThat(persistence.completed).isNull()
        assertThat(persistence.failed).isNotNull()
    }

    @Test
    fun `재시도는 1분 5분 15분 1시간 6시간 뒤 24시간으로 고정된다`() {
        val properties = CompanyDocumentCleanupProperties()

        assertThat((1..8).map { Duration.between(NOW, properties.nextRetryAt(it, NOW)) })
            .containsExactly(
                Duration.ofMinutes(1),
                Duration.ofMinutes(5),
                Duration.ofMinutes(15),
                Duration.ofHours(1),
                Duration.ofHours(6),
                Duration.ofHours(24),
                Duration.ofHours(24),
                Duration.ofHours(24),
            )
    }

    @Test
    fun `claim 문자열은 bucket과 key를 노출하지 않는다`() {
        val claim = claim(listOf(location("sensitive-key")))

        assertThat(claim.toString()).doesNotContain("private-bucket", "sensitive-key")
        assertThat(claim.toString()).contains("storageLocations=[REDACTED]")
    }

    private fun service(
        persistence: FakePersistence,
        storage: FakeStorage,
    ) = ProcessCompanyDocumentPurgeService(
        persistence,
        storage,
        CompanyDocumentCleanupProperties(),
        Clock.fixed(Instant.parse("2026-09-13T00:00:00Z"), ZoneOffset.UTC),
    )

    private fun claim(locations: List<CompanyDocumentStorageLocation>) =
        CompanyDocumentPurgeClaim(DOCUMENT_ID, LEASE_OWNER, 1, NOW.plusMinutes(10), locations)

    private fun location(prefix: String) = CompanyDocumentStorageLocation("private-bucket", "$prefix/company-documents/sensitive-key")

    private class FakePersistence(
        private var claim: CompanyDocumentPurgeClaim?,
    ) : CompanyDocumentPurgePersistencePort {
        var completed: CompleteCompanyDocumentPurgeCommand? = null
        var failed: FailCompanyDocumentPurgeCommand? = null

        override fun claimNext(command: ClaimCompanyDocumentPurgeCommand): CompanyDocumentPurgeClaim? = claim.also { claim = null }

        override fun complete(command: CompleteCompanyDocumentPurgeCommand): Boolean {
            completed = command
            return true
        }

        override fun markFailed(command: FailCompanyDocumentPurgeCommand): Boolean {
            failed = command
            return true
        }
    }

    private class FakeStorage(
        private val outcomes: Map<CompanyDocumentStorageLocation, Boolean>,
        private val throwOn: CompanyDocumentStorageLocation? = null,
    ) : CompanyDocumentPurgeStoragePort {
        val requested = mutableListOf<CompanyDocumentStorageLocation>()

        override fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean {
            requested += location
            if (location == throwOn) throw IllegalStateException("bucket/private-key")
            return outcomes.getValue(location)
        }
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-09-13T00:00:00Z")
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000076")
        val LEASE_OWNER: UUID = UUID.fromString("20000000-0000-0000-0000-000000000076")
    }
}
