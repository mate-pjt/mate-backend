package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterSourcePayloadNormalizationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionRelationUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationItem
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionRelationPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryInclusionRelationParser
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class IndustrySourcePayloadIngestionServiceIntegrationTest {
    @Autowired
    private lateinit var useCase: IndustrySourcePayloadIngestionUseCase

    @Autowired
    private lateinit var normalizationUseCase: IndustryMasterSourcePayloadNormalizationUseCase

    @Autowired
    private lateinit var relationPort: IndustryInclusionRelationPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        cleanupOwnedRows()
    }

    @AfterEach
    fun tearDown() {
        cleanupOwnedRows()
    }

    @Test
    @DisplayName("실제 raw payload ingest는 PROCESSED snapshot을 저장하고 업종 master와 ETC mapping을 갱신한다")
    fun ingest_validPayload_persistsProcessedSnapshotAndIndustryMaster() {
        val command = command(requestKey = "$REQUEST_KEY_PREFIX:processed")

        val result = useCase.ingest(command)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(result.duplicate).isFalse()
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(result.insertedCount).isEqualTo(2)
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedCount).isZero()
        assertThat(countSourcePayloadRows(command.requestKey)).isOne()
        assertThat(findSourcePayloadStatus(command.requestKey)).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(findIndustryName(ELECTRIC_INDUSTRY_CODE)).isEqualTo("전기공사업")
        assertThat(findIndustryName(ICT_INDUSTRY_CODE)).isEqualTo("정보통신공사업")
        assertThat(findActiveCategoryCodes(ELECTRIC_INDUSTRY_CODE)).containsExactly("ETC")
        assertThat(findActiveCategoryCodes(ICT_INDUSTRY_CODE)).containsExactly("ETC")
    }

    @Test
    @DisplayName("동일 requestKey 재호출은 기존 snapshot을 반환하고 source payload와 industry row를 늘리지 않는다")
    fun ingest_sameRequestKeyTwice_returnsDuplicateAndKeepsSingleRows() {
        val command = command(requestKey = "$REQUEST_KEY_PREFIX:duplicate")

        val first = useCase.ingest(command)
        val second = useCase.ingest(command)

        assertThat(first.duplicate).isFalse()
        assertThat(second.duplicate).isTrue()
        assertThat(second.sourcePayloadId).isEqualTo(first.sourcePayloadId)
        assertThat(second.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(countSourcePayloadRows(command.requestKey)).isOne()
        assertThat(countIndustriesByCodes(ELECTRIC_INDUSTRY_CODE, ICT_INDUSTRY_CODE)).isEqualTo(2)
    }

    @Test
    @DisplayName("비정상 NARA resultCode는 FAILED snapshot을 남기고 업종 row를 저장하지 않는다")
    fun ingest_naraErrorPayload_marksFailedAndDoesNotPersistIndustry() {
        val command =
            command(
                requestKey = "$REQUEST_KEY_PREFIX:nara-error",
                payloadJson = naraErrorPayload(),
            )

        val result = useCase.ingest(command)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(result.duplicate).isFalse()
        assertThat(result.receivedItemCount).isZero()
        assertThat(result.processedItemCount).isZero()
        assertThat(result.failedItemCount).isZero()
        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedCount).isZero()
        assertThat(countSourcePayloadRows(command.requestKey)).isOne()
        assertThat(findSourcePayloadStatus(command.requestKey)).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(findSourcePayloadErrorMessage(command.requestKey)).contains("resultCode=99")
        assertThat(countIndustriesByCodes(ELECTRIC_INDUSTRY_CODE, ICT_INDUSTRY_CODE)).isZero()
    }

    @Test
    @DisplayName("inclsnLcns 관계는 원문과 함께 저장되고 legacy 허용 코드는 active 업종으로 생성하지 않는다")
    fun ingest_inclusionRelations_persistsRelationsWithoutCreatingLegacyIndustries() {
        val includedIndustryCountBefore = countIndustriesByCodes("4013", "5211")
        val command =
            command(
                requestKey = "$REQUEST_KEY_PREFIX:relations",
                payloadJson = inclusionPayload("[1^5246^식품판매업^4013^축산물판매업],[2^5246^식품판매업^5211^식품소분업]"),
            )

        val result = useCase.ingest(command)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(findActiveRelations("5246"))
            .containsExactly(
                mapOf("sequence_no" to 1, "included_industry_code" to "4013", "included_industry_name" to "축산물판매업"),
                mapOf("sequence_no" to 2, "included_industry_code" to "5211", "included_industry_name" to "식품소분업"),
            )
        assertThat(countIndustriesByCodes("5246")).isOne()
        assertThat(countIndustriesByCodes("4013", "5211")).isEqualTo(includedIndustryCountBefore)
    }

    @Test
    @DisplayName("같은 업종 관계 payload replay는 relation version과 active whole-set을 변경하지 않는다")
    fun synchronize_sameInclusionPayloadReplay_keepsRelationVersionsIdempotent() {
        val result =
            useCase.ingest(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:relation-replay",
                    payloadJson = inclusionPayload("[1^5246^식품판매업^4013^축산물판매업],[2^5246^식품판매업^5211^식품소분업]"),
                ),
            )
        val before = findRelationVersions("5246")

        val replay =
            synchronize(
                sourcePayloadId = result.sourcePayloadId,
                commands =
                    listOf(
                        IndustryInclusionRelationSyncCommand(
                            sourceIndustryCode = "5246",
                            relations =
                                listOf(
                                    IndustryInclusionRelationSaveCommand(1, "4013", "축산물판매업"),
                                    IndustryInclusionRelationSaveCommand(2, "5211", "식품소분업"),
                                ),
                        ),
                    ),
                synchronizedAt = OffsetDateTime.parse("2026-07-04T00:00:00+09:00"),
            )

        assertThat(replay.activeRelationCount).isEqualTo(2)
        assertThat(replay.deactivatedRelationCount).isZero()
        assertThat(findRelationVersions("5246")).containsExactlyElementsOf(before)
    }

    @Test
    @DisplayName("cutoff 이후 empty와 non-empty payload는 marker를 만들고 empty replay가 최신 active 집합을 보존한다")
    fun synchronize_emptyThenNonEmptyThenReplayEmpty_keepsLatestActiveWholeSet() {
        val preMarkerPayloadIdCutoff = findPreMarkerPayloadIdCutoff()
        val emptyResult =
            useCase.ingest(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:empty-whole-set-a",
                    payloadJson = inclusionPayload(""),
                ),
            )
        val initialEmptyMarker = requireNotNull(findSyncVersion("5246", emptyResult.sourcePayloadId))

        assertThat(emptyResult.sourcePayloadId).isGreaterThan(preMarkerPayloadIdCutoff)
        assertThat(initialEmptyMarker.relationCount).isZero()

        val nonEmptyResult =
            useCase.ingest(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:empty-whole-set-b",
                    payloadJson = inclusionPayload("[1^5246^식품판매업^4013^축산물판매업]"),
                ),
            )
        val beforeReplayRelations = findRelationVersions("5246")
        val beforeReplayEmptyMarker = requireNotNull(findSyncVersion("5246", emptyResult.sourcePayloadId))

        assertThat(nonEmptyResult.sourcePayloadId).isGreaterThan(preMarkerPayloadIdCutoff)
        assertThat(findSyncVersion("5246", nonEmptyResult.sourcePayloadId)?.relationCount).isEqualTo(1)

        val replay =
            synchronize(
                sourcePayloadId = emptyResult.sourcePayloadId,
                commands = listOf(IndustryInclusionRelationSyncCommand("5246", emptyList())),
                synchronizedAt = OffsetDateTime.parse("2026-07-05T00:00:00+09:00"),
            )

        assertThat(replay.synchronizedSourceCount).isOne()
        assertThat(replay.activeRelationCount).isOne()
        assertThat(replay.deactivatedRelationCount).isZero()
        assertThat(findActiveRelationCodes("5246")).containsExactly("4013")
        assertThat(findRelationVersions("5246")).containsExactlyElementsOf(beforeReplayRelations)
        assertThat(findSyncVersion("5246", emptyResult.sourcePayloadId)).isEqualTo(beforeReplayEmptyMarker)
    }

    @Test
    @DisplayName("empty payload id를 non-empty whole-set으로 재사용하면 C006이고 상태를 변경하지 않는다")
    fun synchronize_emptyPayloadAlteredToNonEmpty_returnsC006AndKeepsState() {
        val emptyResult =
            useCase.ingest(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:altered-empty-whole-set",
                    payloadJson = inclusionPayload(""),
                ),
            )
        val beforeMarker = requireNotNull(findSyncVersion("5246", emptyResult.sourcePayloadId))
        val beforeRelations = findRelationVersions("5246")

        assertThatThrownBy {
            synchronize(
                sourcePayloadId = emptyResult.sourcePayloadId,
                commands =
                    listOf(
                        IndustryInclusionRelationSyncCommand(
                            sourceIndustryCode = "5246",
                            relations = listOf(IndustryInclusionRelationSaveCommand(1, "4013", "축산물판매업")),
                        ),
                    ),
                synchronizedAt = OffsetDateTime.parse("2026-07-05T00:00:00+09:00"),
            )
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode.code).isEqualTo("C006")
        }

        assertThat(findSyncVersion("5246", emptyResult.sourcePayloadId)).isEqualTo(beforeMarker)
        assertThat(findRelationVersions("5246")).containsExactlyElementsOf(beforeRelations)
        assertThat(findActiveRelationCodes("5246")).isEmpty()
    }

    @Test
    @DisplayName("부분 관측은 다른 쌍을 남기고 같은 쌍의 새 관측은 과거 근거를 보존한다")
    fun ingest_changedInclusionRelations_createsImmutableRelationVersion() {
        val firstResult =
            useCase.ingest(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:whole-set-1",
                    payloadJson = inclusionPayload("[1^5246^식품판매업^4013^축산물판매업],[2^5246^식품판매업^5211^식품소분업]"),
                ),
            )
        val firstRelationId = findRelationId("5246", "4013")

        useCase.ingest(
            command(
                requestKey = "$REQUEST_KEY_PREFIX:whole-set-2",
                payloadJson = inclusionPayload("[1^5246^식품판매업^5211^식품소분업]"),
            ),
        )

        assertThat(findActiveRelationCodes("5246")).containsExactlyInAnyOrder("4013", "5211")
        assertThat(findRelationDeletedAt("5246", "4013")).isNull()

        val thirdResult =
            useCase.ingest(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:whole-set-3",
                    payloadJson = inclusionPayload("[1^5246^식품판매업^4013^축산물판매업]"),
                ),
            )

        assertThat(findActiveRelationCodes("5246")).containsExactlyInAnyOrder("4013", "5211")
        val versions = findRelationVersions("5246").filter { it.includedIndustryCode == "4013" }
        assertThat(versions).hasSize(2)
        assertThat(versions.first().id).isEqualTo(firstRelationId)
        assertThat(versions.first().sourcePayloadId).isEqualTo(firstResult.sourcePayloadId)
        assertThat(versions.first().deletedAt).isNotNull()
        assertThat(versions.last().id).isNotEqualTo(firstRelationId)
        assertThat(versions.last().sourcePayloadId).isEqualTo(thirdResult.sourcePayloadId)
        assertThat(versions.last().deletedAt).isNull()
    }

    @Test
    @DisplayName("저장 원문이 없으면 시각 검증에서 거절하고 같은 transaction의 업종 저장도 rollback한다")
    fun normalize_missingSourcePayload_rollsBackIndustryAndRelations() {
        val command =
            IndustryMasterSourcePayloadNormalizationCommand(
                sourcePayloadId = Long.MAX_VALUE,
                sourceFetchedAt = OffsetDateTime.parse("2026-07-03T21:20:00+09:00"),
                items =
                    listOf(
                        IndustryMasterSourcePayloadNormalizationItem(
                            industry = industryCommand("7777"),
                            inclusionRelations =
                                listOf(
                                    IndustryInclusionRelationUpsertCommand(1, "7777", "제한 업종", "8888", "rollback 허용 업종"),
                                ),
                        ),
                    ),
            )

        assertThatThrownBy { normalizationUseCase.normalize(command) }
            .isInstanceOf(RuntimeException::class.java)

        assertThat(countIndustriesByCodes("7777")).isZero()
        assertThat(findActiveRelationCodes("7777")).isEmpty()
    }

    @Test
    fun ingest_officialPairOnBothItemsDeduplicatesAndDoesNotReverse() {
        val result =
            useCase.ingest(
                command(
                    "$REQUEST_KEY_PREFIX:official",
                    payload(
                        item("M259A", "토목공사업", "[9^M259A^토목공사업^M259B^토목건축공사업]"),
                        item("M259B", "토목건축공사업", "[1^M259A^토목공사업^M259B^토목건축공사업]"),
                    ),
                ),
            )
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(findActiveRelations("M259A")).containsExactly(
            mapOf("sequence_no" to 1, "included_industry_code" to "M259B", "included_industry_name" to "토목건축공사업"),
        )
        assertThat(findActiveRelations("M259B")).isEmpty()
        assertThat(findSyncVersion("M259A", result.sourcePayloadId)?.relationCount).isOne()
        assertThat(findSyncVersion("M259B", result.sourcePayloadId)?.relationCount).isZero()
    }

    @Test
    fun ingest_pagesArriveAtEitherEndpointAndKeepForwardPair() {
        listOf(listOf("M259A", "M259B"), listOf("M259B", "M259A")).forEachIndexed { index, order ->
            useCase.ingest(command("$REQUEST_KEY_PREFIX:seed-$index", payload(item("M259A"), item("M259B"))))
            order.forEachIndexed { page, outer ->
                useCase.ingest(command("$REQUEST_KEY_PREFIX:page-$index-$page", payload(item(outer, "업종", "[1^M259A^제한^M259B^허용]"))))
            }
            assertThat(findActiveRelationCodes("M259A")).containsExactly("M259B")
            assertThat(findActiveRelationCodes("M259B")).isEmpty()
        }
    }

    @Test
    fun ingest_crossItemNameConflictRejectsBeforeMasterWrites() {
        val key = "$REQUEST_KEY_PREFIX:conflicting-pair"
        assertThatThrownBy {
            useCase.ingest(
                command(
                    key,
                    payload(
                        item("M259A", "기본A", "[1^M259A^제한^M259B^허용]"),
                        item("M259B", "기본B", "[1^M259A^다른제한명^M259B^허용]"),
                    ),
                ),
            )
        }.isInstanceOf(MateException::class.java)
        assertThat(countIndustriesByCodes("M259A", "M259B")).isZero()
        assertThat(findSourcePayloadStatus(key)).isEqualTo(IndustrySourcePayloadStatus.FAILED)
    }

    @Test
    fun ingest_missingOrDeletedSourceRollsBackOuterButInactiveSourceKeepsEvidence() {
        val raw = payload(item("M259B", "허용", "[1^M259A^제한^M259B^허용]"))
        assertThatThrownBy { useCase.ingest(command("$REQUEST_KEY_PREFIX:missing-source", raw)) }.isInstanceOf(MateException::class.java)
        assertThat(countIndustriesByCodes("M259B")).isZero()
        jdbcTemplate.update("INSERT INTO industries (code, name, is_active, deleted_at) VALUES ('M259A', '제한', FALSE, CURRENT_TIMESTAMP)")
        assertThatThrownBy { useCase.ingest(command("$REQUEST_KEY_PREFIX:deleted-source", raw)) }.isInstanceOf(MateException::class.java)
        assertThat(countIndustriesByCodes("M259B")).isZero()
        jdbcTemplate.update("UPDATE industries SET deleted_at = NULL WHERE code = 'M259A'")
        useCase.ingest(command("$REQUEST_KEY_PREFIX:inactive-source", raw))
        assertThat(findActiveRelationCodes("M259A")).containsExactly("M259B")
        assertThat(jdbcTemplate.queryForObject("SELECT is_active FROM industries WHERE code = 'M259A'", Boolean::class.java)).isFalse()
    }

    @Test
    fun ingest_manySourcesInOneOuterPreservesAllPairs() {
        useCase.ingest(command("$REQUEST_KEY_PREFIX:multi-seed", payload(item("M259C"), item("M259D"), item("M259E"))))
        useCase.ingest(
            command(
                "$REQUEST_KEY_PREFIX:multi-source",
                payload(
                    item(
                        "M259A",
                        "A",
                        "[1^M259A^A^M259B^B],[2^M259C^C^M259A^A],[3^M259D^D^M259A^A],[4^M259E^E^M259A^A]",
                    ),
                ),
            ),
        )
        assertThat(findActiveRelationCodes("M259A")).containsExactly("M259B")
        listOf("M259C", "M259D", "M259E").forEach { source ->
            assertThat(findActiveRelationCodes(source)).containsExactly("M259A")
        }
        assertThat(countIndustriesByCodes("M259B")).isZero()
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun ingest_official0001To0003PersistsOnlyForwardDirection() {
        useCase.ingest(
            command(
                "$REQUEST_KEY_PREFIX:official-codes",
                payload(
                    item("0001", "토목공사업", "[1^0001^토목공사업^0003^토목건축공사업]"),
                    item("0003", "토목건축공사업", "[1^0001^토목공사업^0003^토목건축공사업]"),
                ),
            ),
        )
        assertThat(findActiveRelationCodes("0001")).containsExactly("0003")
        assertThat(findActiveRelationCodes("0003")).isEmpty()
    }

    @Test
    fun ingest_relationSqlFailureRollsBackMasterAndMarkers() {
        val name = "X".repeat(201)
        assertThatThrownBy {
            useCase.ingest(
                command(
                    "$REQUEST_KEY_PREFIX:sql-failure",
                    payload(
                        item("M259A", "제한", "[1^M259A^제한^M259B^$name]"),
                    ),
                ),
            )
        }.isInstanceOf(RuntimeException::class.java)
        assertThat(countIndustriesByCodes("M259A")).isZero()
        assertThat(findRelationVersions("M259A")).isEmpty()
        assertThat(findSourcePayloadStatus("$REQUEST_KEY_PREFIX:sql-failure")).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(
            jdbcTemplate.queryForObject(
                """SELECT COUNT(*) FROM industry_inclusion_relation_sync_versions
                   WHERE source_payload_id IN (SELECT id FROM industry_source_payloads WHERE request_key = ?)""",
                Int::class.java,
                "$REQUEST_KEY_PREFIX:sql-failure",
            ),
        ).isZero()
    }

    @Test
    fun normalize_concurrentOppositeOuterOrderWaitsAtDatabaseAndPreservesOtherPairs() {
        useCase.ingest(
            command(
                "$REQUEST_KEY_PREFIX:concurrent-seed",
                payload(
                    item("M259A", "A", "[1^M259A^A^M259C^C]"),
                    item("M259B", "B"),
                ),
            ),
        )
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val secondPid = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        relationPort.lockForNormalization(listOf("M259B", "M259A"))
                        locked.countDown()
                        check(release.await(15, TimeUnit.SECONDS))
                        useCase.ingest(
                            command(
                                "$REQUEST_KEY_PREFIX:concurrent-first",
                                payload(
                                    item("M259A", "A", "[1^M259A^A^M259B^B]"),
                                    item("M259B", "B"),
                                ),
                            ),
                        )
                    }
                }
            check(locked.await(15, TimeUnit.SECONDS))
            val second =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        secondPid.set(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        secondStarted.countDown()
                        useCase.ingest(
                            command(
                                "$REQUEST_KEY_PREFIX:concurrent-second",
                                payload(
                                    item("M259B", "B", "[1^M259A^A^M259B^B]"),
                                    item("M259A", "A"),
                                ),
                            ),
                        )
                    }
                }
            check(secondStarted.await(15, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked =
                    jdbcTemplate.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean::class.java, secondPid.get()) == true
                if (!blocked) Thread.sleep(10)
            }
            assertThat(blocked).describedAs("두 번째 정규화가 실제 DB 잠금에서 대기한다").isTrue()
            release.countDown()
            first.get(20, TimeUnit.SECONDS)
            second.get(20, TimeUnit.SECONDS)
            assertThat(findActiveRelationCodes("M259A")).containsExactlyInAnyOrder("M259B", "M259C")
            assertThat(findActiveRelationCodes("M259B")).isEmpty()
            assertThat(findRelationVersions("M259A").count { it.includedIndustryCode == "M259B" && it.deletedAt == null }).isOne()
            val replay = useCase.ingest(command("$REQUEST_KEY_PREFIX:concurrent-second", payload(item("M259A"))))
            assertThat(replay.duplicate).isTrue()
            assertThat(findSyncVersion("M259A", replay.sourcePayloadId)?.relationCount).isOne()
        } finally {
            release.countDown()
            executor.shutdown()
            check(executor.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    @Test
    @DisplayName("관계 버전 교체 뒤 다른 관계 INSERT가 실패하면 기존 마스터와 관계 및 marker를 모두 원복한다")
    fun ingest_sqlFailureAfterDeactivation_rollsBackExistingAndNewState() {
        val first =
            command(
                "$REQUEST_KEY_PREFIX:rollback-existing-seed",
                payload(item("M259A", "기존 제한", "[1^M259A^기존 제한^M259B^기존 허용]")),
            )
        useCase.ingest(first)
        val industryBefore = jdbcTemplate.queryForMap("SELECT * FROM industries WHERE code = 'M259A'")
        val relationsBefore = findRelationVersions("M259A")
        val markersBefore =
            jdbcTemplate.queryForList(
                """SELECT * FROM industry_inclusion_relation_sync_versions
                   WHERE source_industry_id = (SELECT id FROM industries WHERE code = 'M259A') ORDER BY source_payload_id""",
            )
        val key = "$REQUEST_KEY_PREFIX:rollback-existing-failure"
        val tooLongName = "X".repeat(201)
        val failed =
            command(
                key,
                payload(
                    item("M259A", "새 제한", "[1^M259A^새 제한^M259B^새 허용]"),
                    item("M259C", "신규 제한", "[1^M259C^신규 제한^M259D^$tooLongName]"),
                ),
            ).copy(fetchedAt = first.fetchedAt.plusDays(1))

        assertThatThrownBy { useCase.ingest(failed) }
            .hasRootCauseInstanceOf(org.postgresql.util.PSQLException::class.java)
            .hasStackTraceContaining("value too long")

        assertThat(jdbcTemplate.queryForMap("SELECT * FROM industries WHERE code = 'M259A'")).isEqualTo(industryBefore)
        assertThat(countIndustriesByCodes("M259C")).isZero()
        assertThat(findRelationVersions("M259A")).isEqualTo(relationsBefore)
        assertThat(findRelationVersions("M259C")).isEmpty()
        assertThat(
            jdbcTemplate.queryForList(
                """SELECT * FROM industry_inclusion_relation_sync_versions
                   WHERE source_industry_id = (SELECT id FROM industries WHERE code = 'M259A') ORDER BY source_payload_id""",
            ),
        ).isEqualTo(markersBefore)
        assertThat(
            jdbcTemplate.queryForObject(
                """SELECT COUNT(*) FROM industry_inclusion_relation_sync_versions
                   WHERE source_payload_id IN (SELECT id FROM industry_source_payloads WHERE request_key = ?)""",
                Int::class.java,
                key,
            ),
        ).isZero()
        assertThat(findSourcePayloadStatus(key)).isEqualTo(IndustrySourcePayloadStatus.FAILED)
    }

    @Test
    @DisplayName("같은 저장 원문의 동시 정규화는 실제 DB 잠금 후 동일 관계와 marker 한 벌로 수렴한다")
    fun normalize_samePayloadConcurrentReplay_keepsOneImmutableRelationAndMarker() {
        val fetchedAt = OffsetDateTime.parse("2026-07-03T21:20:00+09:00")
        val raw = payload(item("M259A", "제한", "[1^M259A^제한^M259B^허용]"))
        val sourcePayloadId =
            jdbcTemplate.queryForObject(
                """INSERT INTO industry_source_payloads
                   (source, operation, request_key, request_params, payload_json, fetched_at, status)
                   VALUES ('NARA', 'getIndstrytyBaseLawrgltInfoList', ?, '{}'::jsonb, ?::jsonb, ?, 'RECEIVED') RETURNING id""",
                Long::class.java,
                "$REQUEST_KEY_PREFIX:concurrent-same-payload",
                raw.toString(),
                fetchedAt,
            )!!
        val parsed = NaraIndustryMasterPayloadParser(NaraIndustryInclusionRelationParser()).parse(raw)
        assertThat(parsed.batchFailure).isNull()
        assertThat(parsed.parsedItems).hasSize(1)
        val command = parsed.parsedItems.toNormalizationCommand(sourcePayloadId, fetchedAt)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val replayStarted = CountDownLatch(1)
        val replayPid = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<List<List<Map<String, Any?>>>> {
                    TransactionTemplate(transactionManager).execute {
                        normalizationUseCase.normalize(command)
                        val evidence = relationAndMarkerRows(sourcePayloadId)
                        locked.countDown()
                        check(release.await(15, TimeUnit.SECONDS))
                        evidence
                    }!!
                }
            check(locked.await(15, TimeUnit.SECONDS))
            val replay =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        replayPid.set(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        replayStarted.countDown()
                        normalizationUseCase.normalize(command)
                    }
                }
            check(replayStarted.await(15, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked =
                    jdbcTemplate.queryForObject(
                        "SELECT cardinality(pg_blocking_pids(?)) > 0",
                        Boolean::class.java,
                        replayPid.get(),
                    ) == true
                if (!blocked) Thread.sleep(10)
            }
            assertThat(blocked).describedAs("같은 원문 재처리가 첫 정규화의 DB 잠금을 기다린다").isTrue()
            release.countDown()
            val beforeReplay = first.get(20, TimeUnit.SECONDS)
            replay.get(20, TimeUnit.SECONDS)

            assertThat(beforeReplay[0]).hasSize(1)
            assertThat(beforeReplay[1]).hasSize(1)
            assertThat(relationAndMarkerRows(sourcePayloadId)).isEqualTo(beforeReplay)
            assertThat(findActiveRelationCodes("M259A")).containsExactly("M259B")
            assertThat(findSyncVersion("M259A", sourcePayloadId)?.relationCount).isOne()
            assertThat(countIndustriesByCodes("M259B")).isZero()
        } finally {
            release.countDown()
            executor.shutdown()
            check(executor.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    private fun relationAndMarkerRows(sourcePayloadId: Long) =
        listOf(
            jdbcTemplate.queryForList(
                "SELECT * FROM industry_inclusion_relations WHERE source_payload_id = ? ORDER BY id",
                sourcePayloadId,
            ),
            jdbcTemplate.queryForList(
                "SELECT * FROM industry_inclusion_relation_sync_versions WHERE source_payload_id = ? ORDER BY source_industry_id",
                sourcePayloadId,
            ),
        )

    private fun item(
        code: String,
        name: String = "업종",
        relations: String = "",
    ): String = """{"indstrytyCd":"$code","indstrytyNm":"$name","inclsnLcns":"$relations","indstrytyUseYn":"Y"}"""

    private fun payload(vararg items: String): JsonNode =
        json(
            """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[${items.joinToString(",")}]}}}}""",
        )

    private fun synchronize(
        sourcePayloadId: Long,
        commands: List<IndustryInclusionRelationSyncCommand>,
        synchronizedAt: OffsetDateTime,
    ) = TransactionTemplate(transactionManager).execute {
        val fetchedAt =
            jdbcTemplate.queryForObject(
                "SELECT fetched_at FROM industry_source_payloads WHERE id = ?",
                OffsetDateTime::class.java,
                sourcePayloadId,
            )!!
        relationPort.synchronize(sourcePayloadId, fetchedAt, commands, synchronizedAt)
    }!!

    private fun command(
        requestKey: String,
        payloadJson: JsonNode = validPayload(),
    ): IndustrySourcePayloadIngestCommand =
        IndustrySourcePayloadIngestCommand(
            source = "NARA",
            operation = "getIndstrytyBaseLawrgltInfoList",
            requestKey = requestKey,
            requestParams = json("""{"pageNo":1,"numOfRows":3000}"""),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse("2026-07-03T21:20:00+09:00"),
        )

    private fun validPayload(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {
                  "resultCode": "00",
                  "resultMsg": "NORMAL SERVICE."
                },
                "body": {
                  "items": {
                    "item": [
                      {
                        "indstrytyCd": "$ELECTRIC_INDUSTRY_CODE",
                        "indstrytyNm": "전기공사업",
                        "indstrytyClCd": "04",
                        "indstrytyClNm": "전기/통신/소방",
                        "bsisLawNm": "전기공사업법"
                      },
                      {
                        "indstrytyCd": "$ICT_INDUSTRY_CODE",
                        "indstrytyNm": "정보통신공사업",
                        "indstrytyClCd": "05",
                        "indstrytyClNm": "정보통신",
                        "bsisLawNm": "정보통신공사업법"
                      }
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
        )

    private fun naraErrorPayload(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {
                  "resultCode": "99",
                  "resultMsg": "SERVICE ERROR"
                },
                "body": {
                  "items": null
                }
              }
            }
            """.trimIndent(),
        )

    private fun inclusionPayload(includedLicenseText: String): JsonNode =
        json(
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                "body": {
                  "items": {
                    "item": {
                      "indstrytyCd": "5246",
                      "indstrytyNm": "식품판매업",
                      "inclsnLcns": "$includedLicenseText",
                      "indstrytyUseYn": "Y"
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )

    private fun industryCommand(code: String): IndustryMasterUpsertCommand =
        IndustryMasterUpsertCommand(
            code = code,
            name = "rollback 기준 업종",
            classificationCode = null,
            classificationName = null,
            baseLawName = null,
            baseLawArticle = null,
            baseLawUrl = null,
            relatedRegulation = null,
            includedLicenseText = null,
            isActive = true,
            registeredAt = LocalDateTime.parse("2026-01-01T00:00:00"),
            changedAt = LocalDateTime.parse("2026-01-01T00:00:00"),
            categoryCodes = listOf("ETC"),
        )

    private fun countSourcePayloadRows(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industry_source_payloads WHERE request_key = ?",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun findSourcePayloadStatus(requestKey: String): IndustrySourcePayloadStatus =
        IndustrySourcePayloadStatus.valueOf(
            jdbcTemplate.queryForObject(
                "SELECT status FROM industry_source_payloads WHERE request_key = ?",
                String::class.java,
                requestKey,
            ) ?: error("source payload status를 찾을 수 없습니다. requestKey=$requestKey"),
        )

    private fun findSourcePayloadErrorMessage(requestKey: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT error_message FROM industry_source_payloads WHERE request_key = ?",
            String::class.java,
            requestKey,
        )

    private fun findIndustryName(code: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT name FROM industries WHERE code = ?",
            String::class.java,
            code,
        )

    private fun countIndustriesByCodes(vararg codes: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industries WHERE code IN (${codes.joinToString(",") { "?" }})",
            Int::class.java,
            *codes,
        ) ?: 0

    private fun findActiveCategoryCodes(industryCode: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT c.code
            FROM industry_category_mappings m
            JOIN industries i ON i.id = m.industry_id
            JOIN industry_categories c ON c.id = m.category_id
            WHERE i.code = ?
              AND m.deleted_at IS NULL
            ORDER BY c.sort_order, c.id
            """.trimIndent(),
            String::class.java,
            industryCode,
        )

    private fun cleanupOwnedRows() {
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_license_limit_inclusion_snapshots
            WHERE industry_inclusion_relation_id IN (
                SELECT relation.id
                FROM industry_inclusion_relations relation
                JOIN industries industry ON industry.id = relation.source_industry_id
                WHERE industry.code = ?
            ) OR industry_source_payload_id IN (
                SELECT id FROM industry_source_payloads WHERE request_key LIKE ?
            )
            """.trimIndent(),
            INCLUSION_SOURCE_INDUSTRY_CODE,
            "$REQUEST_KEY_PREFIX%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM industry_inclusion_relation_sync_versions
            WHERE source_industry_id IN (
                SELECT id FROM industries WHERE code = ?
            ) OR source_payload_id IN (
                SELECT id FROM industry_source_payloads WHERE request_key LIKE ?
            )
            """.trimIndent(),
            INCLUSION_SOURCE_INDUSTRY_CODE,
            "$REQUEST_KEY_PREFIX%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM industry_inclusion_relations
            WHERE source_industry_id IN (
                SELECT id FROM industries WHERE code = ?
            ) OR source_payload_id IN (
                SELECT id FROM industry_source_payloads WHERE request_key LIKE ?
            )
            """.trimIndent(),
            INCLUSION_SOURCE_INDUSTRY_CODE,
            "$REQUEST_KEY_PREFIX%",
        )
        jdbcTemplate.update(
            "DELETE FROM industry_source_payloads WHERE request_key LIKE ?",
            "$REQUEST_KEY_PREFIX%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM industry_category_mappings
            WHERE industry_id IN (SELECT id FROM industries WHERE code IN (?, ?, ?))
            """.trimIndent(),
            ELECTRIC_INDUSTRY_CODE,
            ICT_INDUSTRY_CODE,
            INCLUSION_SOURCE_INDUSTRY_CODE,
        )
        jdbcTemplate.update(
            "DELETE FROM industry_category_mappings WHERE industry_id IN (SELECT id FROM industries WHERE code LIKE 'M259%')",
        )
        jdbcTemplate.update("DELETE FROM industries WHERE code LIKE 'M259%'")
        jdbcTemplate.update(
            "DELETE FROM industries WHERE code IN (?, ?)",
            ELECTRIC_INDUSTRY_CODE,
            ICT_INDUSTRY_CODE,
        )
    }

    private fun findActiveRelations(sourceIndustryCode: String): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            """
            SELECT r.sequence_no, r.included_industry_code, r.included_industry_name
            FROM industry_inclusion_relations r
            JOIN industries i ON i.id = r.source_industry_id
            WHERE i.code = ? AND r.deleted_at IS NULL
            ORDER BY r.sequence_no, r.included_industry_code
            """.trimIndent(),
            sourceIndustryCode,
        )

    private fun findActiveRelationCodes(sourceIndustryCode: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT r.included_industry_code
            FROM industry_inclusion_relations r
            JOIN industries i ON i.id = r.source_industry_id
            WHERE i.code = ? AND r.deleted_at IS NULL
            ORDER BY r.sequence_no, r.included_industry_code
            """.trimIndent(),
            String::class.java,
            sourceIndustryCode,
        )

    private fun findRelationVersions(sourceIndustryCode: String): List<RelationVersion> =
        jdbcTemplate.query(
            """
            SELECT r.id, r.source_payload_id, r.included_industry_code, r.deleted_at
            FROM industry_inclusion_relations r
            JOIN industries i ON i.id = r.source_industry_id
            WHERE i.code = ?
            ORDER BY r.id
            """.trimIndent(),
            { row, _ ->
                RelationVersion(
                    id = row.getLong("id"),
                    sourcePayloadId = row.getLong("source_payload_id"),
                    includedIndustryCode = row.getString("included_industry_code"),
                    deletedAt = row.getObject("deleted_at", OffsetDateTime::class.java),
                )
            },
            sourceIndustryCode,
        )

    private fun findSyncVersion(
        sourceIndustryCode: String,
        sourcePayloadId: Long,
    ): SyncVersionSnapshot? =
        jdbcTemplate
            .query(
                """
                SELECT v.relation_count, v.created_at, v.updated_at
                FROM industry_inclusion_relation_sync_versions v
                JOIN industries i ON i.id = v.source_industry_id
                WHERE i.code = ? AND v.source_payload_id = ?
                """.trimIndent(),
                { row, _ ->
                    SyncVersionSnapshot(
                        relationCount = row.getInt("relation_count"),
                        createdAt = row.getObject("created_at", OffsetDateTime::class.java),
                        updatedAt = row.getObject("updated_at", OffsetDateTime::class.java),
                    )
                },
                sourceIndustryCode,
                sourcePayloadId,
            ).singleOrNull()

    private fun findPreMarkerPayloadIdCutoff(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT pre_marker_payload_id_cutoff
                FROM industry_inclusion_relation_sync_state
                WHERE singleton_id = 1
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun findRelationId(
        sourceIndustryCode: String,
        includedIndustryCode: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            SELECT r.id
            FROM industry_inclusion_relations r
            JOIN industries i ON i.id = r.source_industry_id
            WHERE i.code = ? AND r.included_industry_code = ?
            ORDER BY r.id DESC
            LIMIT 1
            """.trimIndent(),
            Long::class.java,
            sourceIndustryCode,
            includedIndustryCode,
        ) ?: error("관계 id를 찾을 수 없습니다.")

    private fun findRelationDeletedAt(
        sourceIndustryCode: String,
        includedIndustryCode: String,
    ): OffsetDateTime? =
        jdbcTemplate.queryForObject(
            """
            SELECT r.deleted_at
            FROM industry_inclusion_relations r
            JOIN industries i ON i.id = r.source_industry_id
            WHERE i.code = ? AND r.included_industry_code = ?
            ORDER BY r.id DESC
            LIMIT 1
            """.trimIndent(),
            OffsetDateTime::class.java,
            sourceIndustryCode,
            includedIndustryCode,
        )

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    private data class RelationVersion(
        val id: Long,
        val sourcePayloadId: Long,
        val includedIndustryCode: String,
        val deletedAt: OffsetDateTime?,
    )

    private data class SyncVersionSnapshot(
        val relationCount: Int,
        val createdAt: OffsetDateTime,
        val updatedAt: OffsetDateTime,
    )

    companion object {
        private const val REQUEST_KEY_PREFIX = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-03"
        private const val ELECTRIC_INDUSTRY_CODE = "9201"
        private const val ICT_INDUSTRY_CODE = "9202"
        private const val INCLUSION_SOURCE_INDUSTRY_CODE = "5246"
    }
}
