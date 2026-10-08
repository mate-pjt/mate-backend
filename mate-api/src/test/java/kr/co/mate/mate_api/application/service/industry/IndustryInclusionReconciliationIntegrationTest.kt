package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class IndustryInclusionReconciliationIntegrationTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var useCase: IndustryInclusionReconciliationUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var reconciliationStore:
        kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitReconciliationStorePort

    @Autowired
    private lateinit var assembly: kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitFinalIndustryAssemblyPort

    @Autowired private lateinit var industryIngestion: IndustrySourcePayloadIngestionUseCase

    @Autowired private lateinit var fullRuns: kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunUseCase

    @Autowired private lateinit var fullCompletion:
        kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionUseCase

    @Autowired private lateinit var fullCoordinator:
        kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator

    @MockitoBean private lateinit var industryDispatcher:
        kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher

    @Autowired private lateinit var relationPort: kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionRelationPort

    @Autowired private lateinit var relationParser:
        kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryInclusionRelationParser

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE industry_master_sync_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industry_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("requirement page가 공고 중간에서 잘려도 현재 원문 전체를 재계산하고 다음 page는 no-op으로 수렴한다")
    fun reconcile_requirementPageExpandsWholeSourceAndConverges() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()

        val first = useCase.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 1))
        val itemUpdatedAtAfterFirst = currentIndustryUpdatedAt(fixture.bidNoticeId)
        val second = useCase.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = first.nextRequirementId, limit = 1))

        assertThat(first.processedRequirementCount).isEqualTo(1)
        assertThat(first.updatedSnapshotCount).isEqualTo(4)
        assertThat(first.nextRequirementId).isEqualTo(fixture.requirementIds.first())
        assertThat(first.hasMore).isTrue()
        assertThat(second.processedRequirementCount).isEqualTo(1)
        assertThat(second.updatedSnapshotCount).isZero()
        assertThat(second.nextRequirementId).isEqualTo(fixture.requirementIds.last())
        assertThat(second.hasMore).isFalse()
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isEqualTo(2)
        assertThat(activeSnapshotStatuses(fixture.requirementIds.first()))
            .containsExactly("4013" to "LEGACY_COMPATIBLE", "5211" to "ACTIVE")
        assertThat(activeIndexCodes()).containsExactly("5211", "5246")
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "4013", "5211")
        assertThat(currentIndustryUpdatedAt(fixture.bidNoticeId)).isEqualTo(itemUpdatedAtAfterFirst)
        assertThat(finalFingerprint(fixture.bidNoticeId)).hasSize(64)
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("fingerprint가 같아도 current whole set이 누락됐으면 복구하고, 관계 제거·추가를 안정 순서로 교체한다")
    fun reconcile_sameFingerprintWithCorruptRowsAndMappingChanges_repairsWholeSet() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        val fingerprint = finalFingerprint(fixture.bidNoticeId)

        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_current_industries WHERE bid_notice_id = ? AND industry_code = '5211'",
            fixture.bidNoticeId,
        )
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "4013", "5211")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isEqualTo(fingerprint)

        val addedIndustryId = insertIndustry("7777", "추가 업종")
        jdbcTemplate.update(
            "UPDATE industry_inclusion_relations SET deleted_at = CURRENT_TIMESTAMP WHERE included_industry_code = '4013'",
        )
        insertInclusionRelation(fixture.sourceIndustryId, "7777", "추가 업종", sequenceNo = 3)
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "5211", "7777")
        assertThat(activeIndexCodes()).containsExactly("5211", "5246", "7777")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNotEqualTo(fingerprint)
        assertThat(addedIndustryId).isPositive()
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("outer transaction이 실패하면 snapshot, current whole set, fingerprint와 legacy index가 함께 원복된다")
    fun reconcile_outerRollback_preservesEveryDerivedValue() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        val beforeCodes = currentIndustryCodes(fixture.bidNoticeId)
        val beforeFingerprint = finalFingerprint(fixture.bidNoticeId)
        val beforeIndex = activeIndexCodes()
        insertIndustry("7777", "rollback 업종")
        insertInclusionRelation(fixture.sourceIndustryId, "7777", "rollback 업종", sequenceNo = 3)

        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
                error("의도적 outer rollback")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).isEqualTo(beforeCodes)
        assertThat(finalFingerprint(fixture.bidNoticeId)).isEqualTo(beforeFingerprint)
        assertThat(activeIndexCodes()).isEqualTo(beforeIndex)
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("NO publication과 publication 없는 raw hierarchy는 재계산 후보가 아니다")
    fun reconcile_noPublicationAndRawOnly_areExcluded() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_publications
            SET outcome = 'NO_ROWS', source_payload_id = NULL, final_industry_fingerprint = NULL
            WHERE bid_notice_id = ?
            """.trimIndent(),
            fixture.bidNoticeId,
        )
        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_current_industries WHERE bid_notice_id = ?",
            fixture.bidNoticeId,
        )
        jdbcTemplate.update("UPDATE bid_notices SET is_industry_restricted = FALSE WHERE id = ?", fixture.bidNoticeId)

        val noRows = useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(noRows.processedRequirementCount).isZero()

        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
            fixture.bidNoticeId,
        )
        val rawOnly = useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(rawOnly.processedRequirementCount).isZero()
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
    }

    @Test
    @DisplayName("현재 source 전체에서 게시 가능한 업종을 만들 수 없으면 기존 current와 게시 identity를 보존한다")
    fun reconcile_emptyAssembledWholeSet_rollsBackAndPreservesPublication() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_requirements
            SET required_industry_id = NULL,
                raw_license_name = NULL,
                parsed_license_name = NULL,
                parsed_license_code = NULL,
                mapping_status = 'UNMAPPED'
            WHERE source_payload_id = ?
            """.trimIndent(),
            fixture.sourcePayloadId,
        )

        assertThatThrownBy {
            useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
        assertThat(activeIndexCodes()).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("current source 아래 요구조건의 source root가 어긋나면 첫 write 전에 거부한다")
    fun reconcile_corruptRequirementSourceRoot_rejectsWithoutMutation() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val processingJobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        collection_run_id, collection_operation, payload_type, request_key, status,
                        processing_attempt_count, item_count, succeeded_item_count, failed_item_count, excluded_item_count
                    ) VALUES (?, 'LICENSE_LIMIT', 'LICENSE_LIMIT', ?, 'PROCESSED', 1, 1, 1, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    fixture.collectionRunId,
                    "corrupt-job-${UUID.randomUUID()}",
                ),
            )
        val corruptSourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_source_payloads (
                        processing_job_id, source, operation, request_key, request_params, payload_json,
                        fetched_at, item_count, raw_bid_ntce_no, raw_bid_ntce_ord, request_scope
                    ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, 1, 'RECONCILE-1', '00', 'BID_NOTICE')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    processingJobId,
                    "corrupt-reconciliation-${UUID.randomUUID()}",
                ),
            )
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_requirements SET source_payload_id = ? WHERE id = ?",
            corruptSourcePayloadId,
            fixture.requirementIds.last(),
        )

        assertThatThrownBy {
            useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
        assertThat(activeIndexCodes()).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    fun reconcile_recordedTwoPagePublication_preservesUnionAtLimitOneAndConverges() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val second = addSelectedPage(fixture)
        val before = membershipSnapshot(fixture.bidNoticeId)
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1))
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).contains("5246", "7777", "4013", "5211")
        assertThat(activeIndexCodes()).contains("5246", "7777", "5211")
        val stable = currentIndustryUpdatedAt(fixture.bidNoticeId)
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1))
        assertThat(currentIndustryUpdatedAt(fixture.bidNoticeId)).isEqualTo(stable)
        assertThat(membershipSnapshot(fixture.bidNoticeId)).isEqualTo(before)
        assertThat(second).isNotEqualTo(fixture.sourcePayloadId)
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    fun reconcile_recordedMembershipMissing_reachesValidationThroughRepresentative() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        addSelectedPage(fixture)
        jdbcTemplate.update("DELETE FROM bid_notice_license_limit_publication_sources WHERE bid_notice_id=?", fixture.bidNoticeId)
        assertThatThrownBy { useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
            .isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
    }

    @Test
    fun reconcile_selectedPageHierarchyMissing_rejectsInsteadOfPublishingPartialUnion() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val second = addSelectedPage(fixture)
        jdbcTemplate.update("UPDATE bid_notice_license_limit_requirements SET deleted_at=now() WHERE source_payload_id=?", second)
        assertThatThrownBy { useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
    }

    @Test
    fun reconcile_crossedRequirementRootsWithinSelectedSet_rejectsBeforeWrites() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val second = addSelectedPage(fixture)
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_requirements SET source_payload_id=? WHERE source_payload_id=?",
            fixture.sourcePayloadId,
            second,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_requirements SET source_payload_id=? WHERE id=?",
            second,
            fixture.requirementIds.last(),
        )
        assertThatThrownBy { useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
    }

    @Test
    fun reconcile_softDeletedSelectedRaw_keepsStoredPublicationIdentity() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val second = addSelectedPage(fixture)
        jdbcTemplate.update("UPDATE bid_notice_license_limit_source_payloads SET deleted_at=now() WHERE id=?", second)
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1))
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).contains("5246", "7777")
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    fun reconcile_recordedMembershipOuterRollback_preservesWholeSnapshot() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        addSelectedPage(fixture)
        val before = membershipSnapshot(fixture.bidNoticeId)
        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1))
                error("rollback")
            }
        }.isInstanceOf(IllegalStateException::class.java)
        assertThat(membershipSnapshot(fixture.bidNoticeId)).isEqualTo(before)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
    }

    private fun membershipSnapshot(noticeId: Long) =
        jdbcTemplate.queryForList(
            """
            SELECT p.selected_source_count,m.source_payload_id FROM bid_notice_license_limit_publications p
            LEFT JOIN bid_notice_license_limit_publication_sources m ON m.bid_notice_id=p.bid_notice_id WHERE
            p.bid_notice_id=? ORDER BY m.source_payload_id
            """.trimIndent(),
            noticeId,
        )

    @Test
    fun reconcile_legacyStrayMembership_rejectsInsteadOfGuessingSelection() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        jdbcTemplate.update(
            "INSERT INTO bid_notice_license_limit_publication_sources VALUES (?,?)",
            fixture.bidNoticeId,
            fixture.sourcePayloadId,
        )
        assertThatThrownBy { useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
            .isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
    }

    @Test
    fun reconcile_recordedRepresentativeMissing_rejectsEvenWhenCountMatches() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        addSelectedPage(fixture)
        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_publication_sources WHERE bid_notice_id=? AND source_payload_id=?",
            fixture.bidNoticeId,
            fixture.sourcePayloadId,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_publications SET selected_source_count=1 WHERE bid_notice_id=?",
            fixture.bidNoticeId,
        )
        assertThatThrownBy { useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
            .isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
    }

    private fun addSelectedPage(fixture: Fixture): Long {
        val key = "page-${UUID.randomUUID()}"
        val job =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(collection_run_id,collection_operation,payload_type,
                request_key,status,processing_attempt_count,item_count,succeeded_item_count,failed_item_count,
                excluded_item_count)
                VALUES (?,'LICENSE_LIMIT','LICENSE_LIMIT',?,'PROCESSED',1,1,1,0,0) RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                fixture.collectionRunId,
                key,
            )!!
        val source =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_source_payloads(processing_job_id,source,operation,request_key,
                request_params,payload_json,fetched_at,item_count,collection_run_id,collection_operation,
                request_scope,raw_bid_ntce_no,raw_bid_ntce_ord)
                VALUES (?,'NARA','getBidPblancListInfoLicenseLimit',?,'{}','{}',now(),1,?,'LICENSE_LIMIT','BID_NOTICE','RECONCILE-1','00')
                RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                job,
                key,
                fixture.collectionRunId,
            )!!
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_source_payloads SET fetched_at=? WHERE id=?",
            fixture.publishedAt.minusSeconds(1),
            source,
        )
        val group =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_groups(bid_notice_id,source_payload_id,group_no,raw_bid_ntce_no,raw_bid_ntce_ord)
                VALUES (?,?,1,'RECONCILE-1','00') RETURNING id
                """.trimIndent(),
                Long::class.javaObjectType,
                fixture.bidNoticeId,
                source,
            )!!
        val industry = insertIndustry("7777", "둘째 페이지 업종")
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_requirements(group_id,source_payload_id,sequence_no,
            required_industry_id,parsed_license_name,parsed_license_code,mapping_status)
            VALUES (?,?,1,?,'둘째 페이지 업종','7777','MATCHED_BY_CODE')
            """.trimIndent(),
            group,
            source,
            industry,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_source_payloads SET collection_run_id=?,collection_operation='LICENSE_LIMIT' WHERE id=?",
            fixture.collectionRunId,
            fixture.sourcePayloadId,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_publications SET selected_source_count=2 WHERE bid_notice_id=?",
            fixture.bidNoticeId,
        )
        listOf(fixture.sourcePayloadId, source).forEach {
            jdbcTemplate.update(
                "INSERT INTO bid_notice_license_limit_publication_sources(bid_notice_id,source_payload_id) VALUES (?,?)",
                fixture.bidNoticeId,
                it,
            )
        }
        return source
    }

    @Test
    fun reconcile_partialMembershipAndForeignRunEachRejectWithoutMutation() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val second = addSelectedPage(fixture)
        val before = membershipSnapshot(fixture.bidNoticeId)
        listOf("partial", "foreign-run").forEach { corruption ->
            TransactionTemplate(transactionManager).executeWithoutResult { tx ->
                if (corruption == "partial") {
                    jdbcTemplate.update(
                        "DELETE FROM bid_notice_license_limit_publication_sources WHERE bid_notice_id=? AND source_payload_id=?",
                        fixture.bidNoticeId,
                        second,
                    )
                } else {
                    val otherRun =
                        jdbcTemplate.queryForObject(
                            """
                            INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end) VALUES
                            (?,'BACKFILL',now(),now()) RETURNING id
                            """.trimIndent(),
                            Long::class.javaObjectType,
                            "foreign-${UUID.randomUUID()}",
                        )!!
                    jdbcTemplate.update(
                        "UPDATE bid_notice_license_limit_source_payloads SET collection_run_id=? WHERE id=?",
                        otherRun,
                        second,
                    )
                }
                assertThatThrownBy { useCase.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
                    .describedAs(corruption)
                    .isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)
                assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
                assertThat(activeIndexCodes()).containsExactly("5246")
                assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
                tx.setRollbackOnly()
            }
            assertThat(membershipSnapshot(fixture.bidNoticeId)).isEqualTo(before)
        }
    }

    @Test
    fun store_selectionChangedAfterPlanning_rejectsWithSameRepresentativeRunAndFingerprint() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val oldPlan =
            IndustryInclusionReconciliationPlanner(
                kr.co.mate.mate_api.application.service.bid.restriction
                    .BidNoticeLicenseLimitFinalIndustryFingerprint(),
            ).plan(
                listOf(
                    IndustryInclusionReconciliationSource(
                        fixture.bidNoticeId,
                        fixture.sourcePayloadId,
                        fixture.collectionRunId,
                        null,
                        fixture.requirementIds,
                    ),
                ),
                assembly.read(mapOf(fixture.bidNoticeId to fixture.sourcePayloadId)),
            )
        addSelectedPage(fixture)
        val before = membershipSnapshot(fixture.bidNoticeId)
        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbcTemplate.queryForObject(
                    "SELECT id FROM bid_notices WHERE id=? FOR UPDATE",
                    Long::class.javaObjectType,
                    fixture.bidNoticeId,
                )
                reconciliationStore.store(oldPlan, fixture.publishedAt.plusSeconds(1))
            }
        }.isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)
        assertThat(membershipSnapshot(fixture.bidNoticeId)).isEqualTo(before)
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
        assertThat(activeIndexCodes()).containsExactly("5246")
    }

    @Test
    fun reconcile_newRelationVersionPreservesOldSnapshotUntilExplicitReconciliation() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        val snapshots = jdbcTemplate.queryForList("SELECT * FROM bid_notice_license_limit_inclusion_snapshots ORDER BY id")
        val fingerprint = finalFingerprint(fixture.bidNoticeId)
        insertIndustry("7777", "추가 업종")
        ingestRelations("[1^5246^식품판매업^4013^바뀐 허용명],[3^5246^식품판매업^7777^추가 업종]", OffsetDateTime.parse("2026-01-02T00:00:00Z"))
        assertThat(jdbcTemplate.queryForList("SELECT * FROM bid_notice_license_limit_inclusion_snapshots ORDER BY id")).isEqualTo(snapshots)
        assertThat(finalFingerprint(fixture.bidNoticeId)).isEqualTo(fingerprint)
        assertThat(
            jdbcTemplate.queryForObject(
                """SELECT COUNT(*) FROM bid_notice_license_limit_inclusion_snapshots s
               LEFT JOIN industry_inclusion_relations r ON r.id=s.industry_inclusion_relation_id AND r.source_payload_id=s.industry_source_payload_id
               WHERE r.id IS NULL""",
                Int::class.java,
            ),
        ).isZero()
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "4013", "5211", "7777")
        assertThat(activeIndexCodes()).containsExactly("5211", "5246", "7777")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNotEqualTo(fingerprint)
        val unchanged = currentIndustryUpdatedAt(fixture.bidNoticeId)
        assertThat(useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10)).updatedSnapshotCount).isZero()
        assertThat(currentIndustryUpdatedAt(fixture.bidNoticeId)).isEqualTo(unchanged)
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    fun reconcile_snapshotLocksSerializeCrossSourceNormalizationWithoutMixedEvidence() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val writerPid = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val reader =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
                        locked.countDown()
                        check(release.await(15, TimeUnit.SECONDS))
                    }
                }
            check(locked.await(15, TimeUnit.SECONDS))
            val writer =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        writerPid.set(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        writerStarted.countDown()
                        ingestRelations(
                            "[1^5246^식품판매업^4013^새 허용명],[2^5211^식품소분업^5246^식품판매업]",
                            OffsetDateTime.parse("2026-01-02T00:00:00Z"),
                        )
                    }
                }
            check(writerStarted.await(15, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked =
                    jdbcTemplate.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean::class.java, writerPid.get()) == true
                if (!blocked) Thread.sleep(10)
            }
            assertThat(blocked).isTrue()
            release.countDown()
            reader.get(20, TimeUnit.SECONDS)
            writer.get(20, TimeUnit.SECONDS)
            assertThat(
                jdbcTemplate.queryForList(
                    "SELECT DISTINCT industry_name FROM bid_notice_license_limit_inclusion_snapshots WHERE industry_code='4013' AND deleted_at IS NULL",
                    String::class.java,
                ),
            ).containsExactly("축산물판매업")
            assertThat(
                jdbcTemplate.queryForObject(
                    """SELECT COUNT(*) FROM bid_notice_license_limit_inclusion_snapshots s
                   JOIN industry_inclusion_relations r ON r.id=s.industry_inclusion_relation_id
                       AND r.source_payload_id=s.industry_source_payload_id
                   WHERE s.deleted_at IS NULL""",
                    Int::class.java,
                ),
            ).isEqualTo(4)
            useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
            assertThat(
                jdbcTemplate.queryForList(
                    "SELECT DISTINCT industry_name FROM bid_notice_license_limit_inclusion_snapshots WHERE industry_code='4013' AND deleted_at IS NULL",
                    String::class.java,
                ),
            ).containsExactly("새 허용명")
            assertThat(useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10)).updatedSnapshotCount).isZero()
            assertPublicationIdentityUnchanged(fixture)
        } finally {
            release.countDown()
            executor.shutdown()
            check(executor.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    @Test
    fun fullPublicationWaitsForSnapshotAndPreservesEveryPriorEvidenceFk() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val run = prepareFullRelations()
        val readerLocked = CountDownLatch(1)
        val releaseReader = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val readerPid = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val reader =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        readerPid.set(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
                        readerLocked.countDown()
                        check(releaseReader.await(20, TimeUnit.SECONDS))
                    }
                }
            check(readerLocked.await(15, TimeUnit.SECONDS))
            val writer =
                executor.submit<kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult> {
                    writerStarted.countDown()
                    fullCompletion.complete(
                        kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand(
                            run,
                            fullRuns.get(run).runRevision,
                        ),
                    )
                }
            check(writerStarted.await(15, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked = jdbcTemplate.queryForObject(
                    """SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                    WHERE ?=ANY(pg_blocking_pids(pid)) AND query LIKE 'SELECT id,code,deleted_at FROM industries%')""",
                    Boolean::class.java,
                    readerPid.get(),
                ) == true
                if (!blocked) Thread.yield()
            }
            assertThat(blocked).isTrue()
            releaseReader.countDown()
            reader.get(20, TimeUnit.SECONDS)
            assertThat(writer.get(20, TimeUnit.SECONDS).runStatus).isEqualTo("APPLIED")
            assertThat(
                jdbcTemplate.queryForList(
                    """SELECT DISTINCT industry_name FROM bid_notice_license_limit_inclusion_snapshots
                WHERE industry_code='4013' AND deleted_at IS NULL""",
                    String::class.java,
                ),
            ).containsExactly("축산물판매업")
            assertThat(
                jdbcTemplate.queryForObject(
                    """SELECT count(*) FROM bid_notice_license_limit_inclusion_snapshots s
                LEFT JOIN industry_inclusion_relations r ON r.id=s.industry_inclusion_relation_id
                AND r.source_payload_id=s.industry_source_payload_id WHERE r.id IS NULL""",
                    Int::class.java,
                ),
            ).isZero()
            useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
            assertThat(
                jdbcTemplate.queryForList(
                    """SELECT DISTINCT industry_name FROM bid_notice_license_limit_inclusion_snapshots
                WHERE industry_code='4013' AND deleted_at IS NULL""",
                    String::class.java,
                ),
            ).containsExactly("새 허용명")
            assertPublicationIdentityUnchanged(fixture)
        } finally {
            releaseReader.countDown()
            executor.shutdown()
            check(executor.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    private fun prepareFullRelations(): Long {
        val mapper = JsonMapper.builder().build()
        val run =
            fullRuns
                .register(
                    kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunCommand(
                        UUID.randomUUID().toString(),
                        "FULL",
                        1,
                        2,
                        "NARA",
                        "getIndstrytyBaseLawrgltInfoList",
                        mapper.readTree("""{"type":"json"}"""),
                    ),
                ).syncRunId
        val receipt =
            industryIngestion.ingest(
                IndustrySourcePayloadIngestCommand(
                    "NARA",
                    "getIndstrytyBaseLawrgltInfoList",
                    "NARA:getIndstrytyBaseLawrgltInfoList:syncRunId=$run:page=1",
                    mapper.readTree("""{"pageNo":1,"numOfRows":2,"type":"json","snapshotDate":"2030-01-01"}"""),
                    mapper.readTree(
                        """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":1,"numOfRows":2,"totalCount":2,"items":[
                {"indstrytyCd":"5246","indstrytyNm":"식품판매업","inclsnLcns":"[1^5246^식품판매업^4013^새 허용명],[2^5211^식품소분업^5246^식품판매업]"},
                {"indstrytyCd":"5211","indstrytyNm":"식품소분업"}]}}}""",
                    ),
                    java.time.OffsetDateTime.parse("2030-01-01T00:00:00Z"),
                    run,
                    1,
                ),
            )
        fullCoordinator.process(receipt.processingJobId)
        return run
    }

    private fun ingestRelations(
        raw: String,
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-01-01T00:00:00Z"),
    ) {
        val mapper = JsonMapper.builder().build()
        val receipt =
            industryIngestion.ingest(
                IndustrySourcePayloadIngestCommand(
                    source = "NARA",
                    operation = "getIndstrytyBaseLawrgltInfoList",
                    requestKey = "mat259-reconcile-${UUID.randomUUID()}",
                    requestParams = mapper.readTree("{}"),
                    fetchedAt = fetchedAt,
                    payloadJson =
                        mapper.readTree(
                            """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":
                {"indstrytyCd":"5246","indstrytyNm":"식품판매업","inclsnLcns":"$raw"}
            }}}}""",
                        ),
                ),
            )
        // 이 테스트의 소유 경계는 기존 공고 snapshot 보존이다. 접수와 독립적으로 과거 관측 저장소를 통해 근거를 준비한다.
        val parsed = relationParser.parse(includedLicenseText = raw, currentIndustryCode = "5246")
        check(parsed.isSuccess)
        val commands =
            parsed.relations.groupBy { it.sourceIndustryCode }.map { (source, relations) ->
                kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand(
                    source,
                    relations.map {
                        kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand(
                            it.sequenceNo,
                            it.includedIndustryCode,
                            it.includedIndustryName,
                        )
                    },
                )
            }
        TransactionTemplate(transactionManager).executeWithoutResult {
            relationPort.lockForNormalization(commands.map { it.sourceIndustryCode })
            relationPort.synchronize(receipt.sourcePayloadId, fetchedAt, commands, fetchedAt)
        }
    }

    private fun insertPublishedLicenseRequirementWithInclusionRelations(): Fixture {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        insertIndustry("5211", "식품소분업")
        ingestRelations("[1^5246^식품판매업^4013^축산물판매업],[2^5246^식품판매업^5211^식품소분업]")

        val bidNoticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                    VALUES ('RECONCILE-1', '00', '보강 테스트 공고', 'CONSTRUCTION', 'NORMAL')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                ),
            )
        val requestKey = "reconciliation-license-${UUID.randomUUID()}"
        val collectionRunId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status
                    ) VALUES (?, 'BACKFILL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'COMPLETED')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "reconciliation-run-${UUID.randomUUID()}",
                ),
            )
        val processingJobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        collection_run_id, collection_operation, payload_type, request_key, status, processing_attempt_count,
                        item_count, succeeded_item_count, failed_item_count, excluded_item_count
                    ) VALUES (?, 'LICENSE_LIMIT', 'LICENSE_LIMIT', ?, 'PROCESSED', 1, 2, 2, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    collectionRunId,
                    requestKey,
                ),
            )
        val sourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_source_payloads (
                        processing_job_id, source, operation, request_key, request_params, payload_json,
                        fetched_at, item_count, raw_bid_ntce_no, raw_bid_ntce_ord, request_scope
                    ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, 1, 'RECONCILE-1', '00', 'BID_NOTICE')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    processingJobId,
                    requestKey,
                ),
            )
        val groupId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_groups (
                        bid_notice_id, source_payload_id, group_no, raw_bid_ntce_no, raw_bid_ntce_ord
                    ) VALUES (?, ?, 1, 'RECONCILE-1', '00')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNoticeId,
                    sourcePayloadId,
                ),
            )
        val requirementIds =
            (1..2).map { sequenceNo ->
                requireNotNull(
                    jdbcTemplate.queryForObject(
                        """
                        INSERT INTO bid_notice_license_limit_requirements (
                            group_id, source_payload_id, sequence_no, required_industry_id,
                            parsed_license_name, parsed_license_code, mapping_status
                        ) VALUES (?, ?, ?, ?, '식품판매업', '5246', 'MATCHED_BY_CODE')
                        RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        groupId,
                        sourcePayloadId,
                        sequenceNo,
                        sourceIndustryId,
                    ),
                )
            }
        jdbcTemplate.update(
            "UPDATE bid_notices SET is_industry_restricted = TRUE WHERE id = ?",
            bidNoticeId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_publications (
                bid_notice_id, outcome, collection_run_id, source_payload_id,
                final_industry_fingerprint, published_at
            ) VALUES (?, 'HAS_ROWS', ?, ?, NULL, CURRENT_TIMESTAMP)
            """.trimIndent(),
            bidNoticeId,
            collectionRunId,
            sourcePayloadId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_current_industries (
                bid_notice_id, industry_key, industry_id, industry_code, industry_name,
                mapped_to_master, reference_status, from_notice_api, from_industry_master, display_order
            ) VALUES (?, 'code:5246', ?, '5246', '식품판매업', TRUE, 'ACTIVE', TRUE, FALSE, 1)
            """.trimIndent(),
            bidNoticeId,
            sourceIndustryId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_industries (
                bid_notice_id, industry_id, is_main, source_type
            ) VALUES (?, ?, FALSE, 'LICENSE_LIMIT')
            """.trimIndent(),
            bidNoticeId,
            sourceIndustryId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id, enrichment_type, status, collection_run_id, source_payload_id, processed_at
            ) VALUES (?, 'LICENSE_LIMIT', 'HAS_ROWS', ?, ?, CURRENT_TIMESTAMP)
            """.trimIndent(),
            bidNoticeId,
            collectionRunId,
            sourcePayloadId,
        )
        val publishedAt =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT published_at FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                    OffsetDateTime::class.java,
                    bidNoticeId,
                ),
            )
        val processedAt =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    SELECT processed_at FROM bid_notice_enrichment_statuses
                    WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                    """.trimIndent(),
                    OffsetDateTime::class.java,
                    bidNoticeId,
                ),
            )
        return Fixture(
            bidNoticeId,
            collectionRunId,
            sourcePayloadId,
            sourceIndustryId,
            requirementIds,
            publishedAt,
            processedAt,
        )
    }

    private fun insertInclusionRelation(
        sourceIndustryId: Long,
        code: String,
        name: String,
        sequenceNo: Int,
        sourcePayloadId: Long? = null,
    ) {
        val effectivePayloadId =
            sourcePayloadId ?: requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    SELECT source_payload_id
                    FROM industry_inclusion_relations
                    WHERE source_industry_id = ?
                    ORDER BY id DESC
                    LIMIT 1
                    """.trimIndent(),
                    Long::class.java,
                    sourceIndustryId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO industry_inclusion_relations (
                source_industry_id, source_payload_id, sequence_no,
                included_industry_code, included_industry_name
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            sourceIndustryId,
            effectivePayloadId,
            sequenceNo,
            code,
            name,
        )
    }

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

    private fun countActiveSnapshots(requirementId: Long): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_license_limit_inclusion_snapshots WHERE requirement_id = ? AND deleted_at IS NULL",
            Int::class.java,
            requirementId,
        ) ?: 0

    private fun activeSnapshotStatuses(requirementId: Long): List<Pair<String, String>> =
        jdbcTemplate.query(
            """
            SELECT industry_code, reference_status
            FROM bid_notice_license_limit_inclusion_snapshots
            WHERE requirement_id = ? AND deleted_at IS NULL
            ORDER BY industry_code
            """.trimIndent(),
            { row, _ -> row.getString("industry_code") to row.getString("reference_status") },
            requirementId,
        )

    private fun activeIndexCodes(): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT i.code
            FROM bid_notice_industries bni
            JOIN industries i ON i.id = bni.industry_id
            WHERE bni.source_type = 'LICENSE_LIMIT' AND bni.deleted_at IS NULL
            ORDER BY i.code
            """.trimIndent(),
            String::class.java,
        )

    private fun currentIndustryCodes(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT industry_code
            FROM bid_notice_license_limit_current_industries
            WHERE bid_notice_id = ?
            ORDER BY display_order
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun currentIndustryUpdatedAt(bidNoticeId: Long): List<OffsetDateTime> =
        jdbcTemplate.queryForList(
            """
            SELECT updated_at
            FROM bid_notice_license_limit_current_industries
            WHERE bid_notice_id = ?
            ORDER BY display_order
            """.trimIndent(),
            OffsetDateTime::class.java,
            bidNoticeId,
        )

    private fun finalFingerprint(bidNoticeId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT final_industry_fingerprint FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
            String::class.java,
            bidNoticeId,
        )

    private fun assertPublicationIdentityUnchanged(fixture: Fixture) {
        val publication =
            jdbcTemplate.queryForMap(
                """
                SELECT outcome, collection_run_id, source_payload_id
                FROM bid_notice_license_limit_publications
                WHERE bid_notice_id = ?
                """.trimIndent(),
                fixture.bidNoticeId,
            )
        assertThat(publication["outcome"]).isEqualTo("HAS_ROWS")
        assertThat(publication["collection_run_id"]).isEqualTo(fixture.collectionRunId)
        assertThat(publication["source_payload_id"]).isEqualTo(fixture.sourcePayloadId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT published_at FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                OffsetDateTime::class.java,
                fixture.bidNoticeId,
            ),
        ).isEqualTo(fixture.publishedAt)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT is_industry_restricted FROM bid_notices WHERE id = ?",
                Boolean::class.java,
                fixture.bidNoticeId,
            ),
        ).isTrue()
        val attempt =
            jdbcTemplate.queryForMap(
                """
                SELECT status, collection_run_id, source_payload_id, error_message
                FROM bid_notice_enrichment_statuses
                WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                """.trimIndent(),
                fixture.bidNoticeId,
            )
        assertThat(attempt["status"]).isEqualTo("HAS_ROWS")
        assertThat(attempt["collection_run_id"]).isEqualTo(fixture.collectionRunId)
        assertThat(attempt["source_payload_id"]).isEqualTo(fixture.sourcePayloadId)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT processed_at FROM bid_notice_enrichment_statuses
                WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                """.trimIndent(),
                OffsetDateTime::class.java,
                fixture.bidNoticeId,
            ),
        ).isEqualTo(fixture.attemptProcessedAt)
        assertThat(attempt["error_message"]).isNull()
    }

    private data class Fixture(
        val bidNoticeId: Long,
        val collectionRunId: Long,
        val sourcePayloadId: Long,
        val sourceIndustryId: Long,
        val requirementIds: List<Long>,
        val publishedAt: OffsetDateTime,
        val attemptProcessedAt: OffsetDateTime,
    )
}
