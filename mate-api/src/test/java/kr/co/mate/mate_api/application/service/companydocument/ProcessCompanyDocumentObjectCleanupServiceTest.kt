package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedCleanup
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPromotionReconciliationClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPromotionReconciliationOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentQuarantinePurge
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentSourceCleanup
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentManagedCleanupCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentQuarantinePurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentSourceCleanupCommand
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class ProcessCompanyDocumentObjectCleanupServiceTest {
    @Test
    fun `DB가 exact managed version을 참조하면 삭제하지 않고 COMMITTED로 수렴한다`() {
        val persistence = FakePersistence(promotion = promotion(referenced = true, targetVersion = VERSION))
        val storage = FakeStorage()

        service(persistence, storage).processNext()

        assertThat(persistence.promotionCompletion?.outcome)
            .isEqualTo(CompanyDocumentPromotionReconciliationOutcome.COMMITTED)
        assertThat(storage.deleted).isEmpty()
        assertThat(storage.purged).isEmpty()
    }

    @Test
    fun `DB가 참조하지 않는 COPIED 승격은 exact version만 삭제한다`() {
        val persistence = FakePersistence(promotion = promotion(referenced = false, targetVersion = VERSION))
        val storage = FakeStorage()

        service(persistence, storage).processNext()

        assertThat(storage.deleted).containsExactly(LOCATION to VERSION)
        assertThat(persistence.promotionCompletion?.outcome)
            .isEqualTo(CompanyDocumentPromotionReconciliationOutcome.CLEANED)
    }

    @Test
    fun `version 미상 PREPARED 승격은 첫 purge 성공 뒤 간격을 둔 두 번째 pass를 예약한다`() {
        val persistence = FakePersistence(promotion = promotion(referenced = false, targetVersion = null))
        val storage = FakeStorage()

        service(persistence, storage).processNext()

        assertThat(storage.purged).containsExactly(LOCATION)
        assertThat(persistence.promotionCompletion?.outcome)
            .isEqualTo(CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY)
        assertThat(persistence.promotionCompletion?.expectedPurgePassCount).isZero()
        assertThat(persistence.promotionCompletion?.nextReconcileAt).isEqualTo(NOW.plusMinutes(1))
    }

    @Test
    fun `원격 purge가 오래 걸려도 완료 시각부터 retry 간격을 보장한다`() {
        val clock = MutableClock(NOW.toInstant())
        val persistence = FakePersistence(promotion = promotion(referenced = false, targetVersion = null))
        val storage = FakeStorage { clock.advance(Duration.ofMinutes(2)) }

        service(persistence, storage, clock).processNext()

        assertThat(persistence.promotionCompletion?.completedAt).isEqualTo(NOW.plusMinutes(2))
        assertThat(persistence.promotionCompletion?.nextReconcileAt).isEqualTo(NOW.plusMinutes(3))
    }

    @Test
    fun `version 미상 PREPARED 승격은 간격 뒤 두 번째 purge가 성공해야 CLEANED가 된다`() {
        val persistence = FakePersistence(promotion = promotion(referenced = false, targetVersion = null, purgePassCount = 1))
        val storage = FakeStorage()

        service(persistence, storage).processNext()

        assertThat(storage.purged).containsExactly(LOCATION)
        assertThat(persistence.promotionCompletion?.outcome)
            .isEqualTo(CompanyDocumentPromotionReconciliationOutcome.CLEANED)
        assertThat(persistence.promotionCompletion?.expectedPurgePassCount).isEqualTo(1)
        assertThat(persistence.promotionCompletion?.nextReconcileAt).isNull()
    }

    @Test
    fun `source backlog가 있어도 같은 tick의 managed 승격 reconciliation을 굶기지 않는다`() {
        val source = CompanyDocumentSourceCleanup(DOCUMENT_ID, VERSION_ID, LOCATION, VERSION)
        val persistence = FakePersistence(source = source, promotion = promotion(false, null))
        val storage = FakeStorage()

        service(persistence, storage).processNext()

        assertThat(persistence.sourceCompletion).isNotNull()
        assertThat(persistence.promotionCompletion?.outcome)
            .isEqualTo(CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY)
        assertThat(storage.deleted).containsExactly(LOCATION to VERSION)
        assertThat(storage.purged).containsExactly(LOCATION)
    }

    @Test
    fun `교체된 candidate의 quarantine key 전체를 purge한 뒤 exact identity로 완료한다`() {
        val purge = CompanyDocumentQuarantinePurge(VERSION_ID, QUARANTINE_LOCATION)
        val persistence = FakePersistence(quarantinePurge = purge)
        val storage = FakeStorage()

        service(persistence, storage).processNext()

        assertThat(storage.purged).containsExactly(QUARANTINE_LOCATION)
        assertThat(persistence.quarantinePurgeCompletion?.versionId).isEqualTo(VERSION_ID)
        assertThat(persistence.quarantinePurgeCompletion?.storageLocation).isEqualTo(QUARANTINE_LOCATION)
        assertThat(purge.toString()).doesNotContain(QUARANTINE_LOCATION.bucket, QUARANTINE_LOCATION.key)
        assertThat(persistence.quarantinePurgeCompletion.toString())
            .doesNotContain(QUARANTINE_LOCATION.bucket, QUARANTINE_LOCATION.key)
    }

    @Test
    fun `managed 승격 완료 command는 모순된 purge 상태와 retry 시각을 거부한다`() {
        val invalidCommands =
            listOf(
                { completion(expectedPurgePassCount = 3) },
                { completion(outcome = CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY) },
                {
                    completion(
                        outcome = CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY,
                        unknownTargetPurge = false,
                        nextReconcileAt = NOW.plusMinutes(1),
                    )
                },
                { completion(unknownTargetPurge = true) },
                {
                    completion(
                        outcome = CompanyDocumentPromotionReconciliationOutcome.CLEANED,
                        unknownTargetPurge = true,
                        expectedPurgePassCount = 0,
                    )
                },
                { completion(expectedPurgePassCount = 1) },
                {
                    completion(
                        outcome = CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY,
                        unknownTargetPurge = true,
                        nextReconcileAt = NOW,
                    )
                },
            )

        invalidCommands.forEach { invalidCommand ->
            assertThatThrownBy { invalidCommand() }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `저장소 cleanup 실패는 어떤 durable pending도 완료 처리하지 않는다`() {
        val source = CompanyDocumentSourceCleanup(DOCUMENT_ID, VERSION_ID, QUARANTINE_LOCATION, VERSION)
        val managed = CompanyDocumentManagedCleanup(VERSION_ID, LOCATION, VERSION)
        val quarantinePurge = CompanyDocumentQuarantinePurge(VERSION_ID, QUARANTINE_LOCATION)
        val persistence =
            FakePersistence(
                source = source,
                managed = managed,
                quarantinePurge = quarantinePurge,
                promotion = promotion(referenced = false, targetVersion = VERSION),
            )
        val storage = FakeStorage(deleteSucceeds = false, purgeSucceeds = false)

        assertThat(service(persistence, storage).processNext()).isTrue()

        assertThat(persistence.sourceCompletion).isNull()
        assertThat(persistence.managedCompletion).isNull()
        assertThat(persistence.quarantinePurgeCompletion).isNull()
        assertThat(persistence.promotionCompletion).isNull()
    }

    private fun service(
        persistence: FakePersistence,
        storage: FakeStorage,
        clock: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
    ) = ProcessCompanyDocumentObjectCleanupService(
        persistence,
        storage,
        CompanyDocumentCleanupProperties(),
        clock,
    )

    private fun completion(
        outcome: CompanyDocumentPromotionReconciliationOutcome = CompanyDocumentPromotionReconciliationOutcome.COMMITTED,
        expectedPurgePassCount: Int = 0,
        unknownTargetPurge: Boolean = false,
        nextReconcileAt: OffsetDateTime? = null,
    ) = CompleteCompanyDocumentPromotionReconciliationCommand(
        promotionId = PROMOTION_ID,
        leaseOwner = LEASE_OWNER,
        outcome = outcome,
        completedAt = NOW,
        expectedPurgePassCount = expectedPurgePassCount,
        unknownTargetPurge = unknownTargetPurge,
        nextReconcileAt = nextReconcileAt,
    )

    private fun promotion(
        referenced: Boolean,
        targetVersion: CompanyDocumentStorageVersionId?,
        purgePassCount: Int = 0,
    ) = CompanyDocumentPromotionReconciliationClaim(
        PROMOTION_ID,
        LEASE_OWNER,
        LOCATION,
        targetVersion,
        referenced,
        purgePassCount,
    )

    private class FakePersistence(
        private var source: CompanyDocumentSourceCleanup? = null,
        private var managed: CompanyDocumentManagedCleanup? = null,
        private var quarantinePurge: CompanyDocumentQuarantinePurge? = null,
        private var promotion: CompanyDocumentPromotionReconciliationClaim? = null,
    ) : CompanyDocumentObjectCleanupPersistencePort {
        var sourceCompletion: CompleteCompanyDocumentSourceCleanupCommand? = null
        var managedCompletion: CompleteCompanyDocumentManagedCleanupCommand? = null
        var quarantinePurgeCompletion: CompleteCompanyDocumentQuarantinePurgeCommand? = null
        var promotionCompletion: CompleteCompanyDocumentPromotionReconciliationCommand? = null

        override fun findNextPendingSourceCleanup(): CompanyDocumentSourceCleanup? = source.also { source = null }

        override fun completeSourceCleanup(command: CompleteCompanyDocumentSourceCleanupCommand): Boolean {
            sourceCompletion = command
            return true
        }

        override fun findNextPendingManagedCleanup(): CompanyDocumentManagedCleanup? = managed.also { managed = null }

        override fun completeManagedCleanup(command: CompleteCompanyDocumentManagedCleanupCommand): Boolean {
            managedCompletion = command
            return true
        }

        override fun findNextPendingQuarantinePurge(): CompanyDocumentQuarantinePurge? = quarantinePurge.also { quarantinePurge = null }

        override fun completeQuarantinePurge(command: CompleteCompanyDocumentQuarantinePurgeCommand): Boolean {
            quarantinePurgeCompletion = command
            return true
        }

        override fun claimNextPromotionReconciliation(
            command: ClaimCompanyDocumentPromotionReconciliationCommand,
        ): CompanyDocumentPromotionReconciliationClaim? = promotion.also { promotion = null }

        override fun completePromotionReconciliation(command: CompleteCompanyDocumentPromotionReconciliationCommand): Boolean {
            promotionCompletion = command
            return true
        }
    }

    private class FakeStorage(
        private val deleteSucceeds: Boolean = true,
        private val purgeSucceeds: Boolean = true,
        private val onPurge: () -> Unit = {},
    ) : CompanyDocumentObjectCleanupStoragePort {
        val deleted = mutableListOf<Pair<CompanyDocumentStorageLocation, CompanyDocumentStorageVersionId>>()
        val purged = mutableListOf<CompanyDocumentStorageLocation>()

        override fun deleteObjectVersion(
            location: CompanyDocumentStorageLocation,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean {
            deleted += location to versionId
            return deleteSucceeds
        }

        override fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean {
            purged += location
            onPurge()
            return purgeSucceeds
        }
    }

    private class MutableClock(
        private var current: Instant,
    ) : Clock() {
        fun advance(duration: Duration) {
            current = current.plus(duration)
        }

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this

        override fun instant(): Instant = current
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.ofInstant(Instant.parse("2026-08-13T00:00:00Z"), ZoneOffset.UTC)
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000053")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000053")
        val PROMOTION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000053")
        val LEASE_OWNER: UUID = UUID.fromString("40000000-0000-0000-0000-000000000053")
        val LOCATION = CompanyDocumentStorageLocation("private", "managed/company-documents/2026/08/document/version")
        val QUARANTINE_LOCATION =
            CompanyDocumentStorageLocation("private", "quarantine/company-documents/2026/08/document/version")
        val VERSION = requireNotNull(CompanyDocumentStorageVersionId.from("managed-version"))
    }
}
