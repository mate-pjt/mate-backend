package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReplacement
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimit
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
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
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeListSourcePayloadJobFinalizerTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var finalizer: BidNoticeListSourcePayloadJobFinalizer

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var bidNoticePort: BidNoticePersistencePort

    @Autowired
    private lateinit var attachmentPort: BidNoticeAttachmentPersistencePort

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("응답 전체 오류는 성공 0, 실패 itemCount와 메시지를 함께 FAILED로 확정한다")
    fun finalize_batchFailure_atomicallyCompletesFailedJob() {
        val claim = insertProcessingJob(itemCount = 4)
        val processedAt = claim.processingStartedAt.plusSeconds(1)

        val finalized =
            finalizer.finalize(
                claim,
                BidNoticeListSourcePayloadPreparedResult.BatchFailure(
                    sourcePayloadId = 11L,
                    itemCount = 4,
                    processedAt = processedAt,
                    errorMessage = "invalid envelope",
                ),
            )

        val row = jdbcTemplate.queryForMap("SELECT * FROM nara_source_payload_processing_jobs WHERE id = ?", claim.jobId)
        assertThat(finalized).isTrue()
        assertThat(row["status"]).isEqualTo("FAILED")
        assertThat(row["succeeded_item_count"]).isEqualTo(0)
        assertThat(row["failed_item_count"]).isEqualTo(4)
        assertThat(row["excluded_item_count"]).isEqualTo(0)
        assertThat(row["error_message"]).isEqualTo("invalid envelope")
    }

    @Test
    @DisplayName("현재 token이 아닌 worker는 응답 전체 오류도 확정하지 않는다")
    fun finalize_batchFailureWithStaleToken_skipsCompletion() {
        val claim = insertProcessingJob(itemCount = 2)

        val finalized =
            finalizer.finalize(
                claim.copy(processingToken = UUID.randomUUID()),
                BidNoticeListSourcePayloadPreparedResult.BatchFailure(
                    sourcePayloadId = 11L,
                    itemCount = 2,
                    processedAt = claim.processingStartedAt.plusSeconds(1),
                    errorMessage = "invalid envelope",
                ),
            )

        val status =
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
                String::class.java,
                claim.jobId,
            )
        assertThat(finalized).isFalse()
        assertThat(status).isEqualTo("PROCESSING")
    }

    @Test
    @DisplayName("다른 run의 Page는 공고와 Job 완료를 쓰기 전에 거절한다")
    fun finalize_wrongRun_rejectsBeforeNoticeAndJobCompletion() {
        val claim = insertProcessingJob(itemCount = 1)
        val prepared =
            BidNoticeListSourcePayloadPreparedResult.Page(
                sourcePayloadId = 11L,
                itemCount = 1,
                processedAt = claim.processingStartedAt.plusSeconds(1),
                collectionRunId = Long.MAX_VALUE,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                parseResult =
                    NaraBidNoticeListParseResult(
                        parsedItems =
                            listOf(
                                NaraBidNoticeListParsedItem(
                                    itemIndex = 0,
                                    bidNtceNo = "ROLLBACK-NOTICE",
                                    bidNtceOrd = "00",
                                    bidType = BidType.CONSTRUCTION,
                                    sourceVersionAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00"),
                                    noticeName = "롤백 공고",
                                    noticePublishedAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00"),
                                    qualificationRegistrationDeadlineAt = null,
                                    contractMethod = ContractMethod.GENERAL,
                                    successfulBidMethod = null,
                                    status = BidNoticeStatus.NORMAL,
                                    noticeChangedAt = null,
                                    changeReason = null,
                                    sourceItemKey = "ROLLBACK-NOTICE-00",
                                    rawItemJson = jsonMapper.readTree("{\"bidNtceNm\":\"rollback\"}"),
                                ),
                            ),
                        itemFailures = emptyList(),
                    ),
                upsertCommands =
                    listOf(
                        BidNoticeUpsertCommand(
                            bidNtceNo = "ROLLBACK-NOTICE",
                            bidNtceOrd = "00",
                            sourceVersionAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00"),
                            noticeName = "rollback",
                        ),
                    ),
            )

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            }

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notices WHERE bid_ntce_no = ?",
                Int::class.java,
                "ROLLBACK-NOTICE",
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo("PROCESSING")
    }

    @Test
    @DisplayName("다른 run의 Page는 기존 공고와 첨부파일을 변경하지 않는다")
    fun finalize_wrongRun_preservesNoticeAndAttachment() {
        val key = BidNoticeSourceKey("ROLLBACK-ATTACHMENT", "00")
        val oldVersion = OffsetDateTime.parse("2026-07-15T08:00:00+09:00")
        bidNoticePort.upsertAll(
            listOf(BidNoticeUpsertCommand(key.bidNtceNo, key.bidNtceOrd, oldVersion, "old notice")),
        )
        attachmentPort.replaceAll(
            listOf(
                BidNoticeAttachmentReplaceCommand(
                    key,
                    listOf(BidNoticeAttachmentReplaceCommand.Item(1, "old.pdf", "https://www.g2b.go.kr/old")),
                ),
            ),
        )
        val claim = insertProcessingJob(itemCount = 1)
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = key.bidNtceNo,
                bidNtceOrd = key.bidNtceOrd,
                bidType = BidType.CONSTRUCTION,
                sourceVersionAt = oldVersion.plusSeconds(1),
                noticeName = "신규 공고",
                noticePublishedAt = oldVersion.plusSeconds(1),
                qualificationRegistrationDeadlineAt = null,
                contractMethod = ContractMethod.GENERAL,
                successfulBidMethod = null,
                status = BidNoticeStatus.NORMAL,
                noticeChangedAt = null,
                changeReason = null,
                sourceItemKey = "${key.bidNtceNo}-${key.bidNtceOrd}",
                rawItemJson = jsonMapper.readTree("{\"bidNtceNm\":\"new notice\"}"),
            )
        val prepared =
            BidNoticeListSourcePayloadPreparedResult.Page(
                sourcePayloadId = 11L,
                itemCount = 1,
                processedAt = claim.processingStartedAt.plusSeconds(1),
                collectionRunId = Long.MAX_VALUE,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                parseResult = NaraBidNoticeListParseResult(listOf(parsedItem), emptyList()),
                upsertCommands =
                    listOf(
                        BidNoticeUpsertCommand(
                            key.bidNtceNo,
                            key.bidNtceOrd,
                            parsedItem.sourceVersionAt,
                            "new notice",
                        ),
                    ),
                attachmentReplacements =
                    listOf(
                        BidNoticeAttachmentReplaceCommand(
                            key,
                            listOf(
                                BidNoticeAttachmentReplaceCommand.Item(
                                    1,
                                    "new.pdf",
                                    "https://www.g2b.go.kr/new",
                                ),
                            ),
                        ),
                    ),
            )

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            }

        val notice =
            jdbcTemplate.queryForMap(
                "SELECT notice_name, source_version_at FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
                key.bidNtceNo,
                key.bidNtceOrd,
            )
        assertThat(notice["notice_name"]).isEqualTo("old notice")
        assertThat((notice["source_version_at"] as java.sql.Timestamp).toInstant()).isEqualTo(oldVersion.toInstant())
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT file_name FROM bid_notice_attachments WHERE deleted_at IS NULL",
                String::class.java,
            ),
        ).containsExactly("old.pdf")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id = ?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo("PROCESSING")
    }

    @Test
    @DisplayName("다른 raw의 Page는 공고·첨부·시공능력·Job을 변경하지 않는다")
    fun finalize_wrongRaw_preservesNoticeAttachmentAndCompletion() {
        val key = BidNoticeSourceKey("ROLLBACK-CAPABILITY", "00")
        val claim = insertProcessingJob(itemCount = 1)
        val sourceVersion = claim.processingStartedAt.plusSeconds(1)
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = key.bidNtceNo,
                bidNtceOrd = key.bidNtceOrd,
                bidType = BidType.CONSTRUCTION,
                sourceVersionAt = sourceVersion,
                noticeName = "시공능력 롤백 공고",
                noticePublishedAt = sourceVersion,
                qualificationRegistrationDeadlineAt = null,
                contractMethod = ContractMethod.GENERAL,
                successfulBidMethod = null,
                status = BidNoticeStatus.NORMAL,
                noticeChangedAt = null,
                changeReason = null,
                sourceItemKey = "${key.bidNtceNo}-${key.bidNtceOrd}",
                rawItemJson = jsonMapper.readTree("{\"bidNtceNm\":\"rollback capability\"}"),
            )
        val industry =
            jdbcTemplate
                .queryForMap(
                    """
                    INSERT INTO industries(code, name, is_active)
                    VALUES ('9706', '시공능력 롤백 테스트 업종', TRUE)
                    ON CONFLICT (code) DO UPDATE
                    SET name=EXCLUDED.name, is_active=TRUE, deleted_at=NULL
                    RETURNING id, code, name
                    """.trimIndent(),
                ).let { row ->
                    IndustryReferenceTarget(row["id"] as Long, row["code"] as String, row["name"] as String)
                }
        val prepared =
            BidNoticeListSourcePayloadPreparedResult.Page(
                sourcePayloadId = Long.MAX_VALUE,
                itemCount = 1,
                processedAt = sourceVersion,
                collectionRunId = null,
                collectionOperation = null,
                parseResult = NaraBidNoticeListParseResult(listOf(parsedItem), emptyList()),
                upsertCommands = listOf(BidNoticeUpsertCommand(key.bidNtceNo, key.bidNtceOrd, sourceVersion, "new notice")),
                attachmentReplacements =
                    listOf(
                        BidNoticeAttachmentReplaceCommand(
                            key,
                            listOf(BidNoticeAttachmentReplaceCommand.Item(1, "new.pdf", "https://www.g2b.go.kr/new")),
                        ),
                    ),
                constructionCapabilityLimitReplacements =
                    listOf(
                        BidNoticeConstructionCapabilityLimitReplacement(
                            key,
                            0,
                            listOf(
                                BidNoticeConstructionCapabilityLimit(
                                    groupNo = 1,
                                    sequenceNo = 1,
                                    rawEntry = "[1^시공능력 롤백 테스트 업종^9706^100]",
                                    rawIndustryName = "시공능력 롤백 테스트 업종",
                                    rawIndustryCode = "9706",
                                    requiredAmountKrw = BigDecimal("100"),
                                    mappingStatus = BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE,
                                    matchedIndustry = industry,
                                    industryReferenceMappingId = null,
                                ),
                            ),
                        ),
                    ),
            )

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            }

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notices WHERE bid_ntce_no=?",
                Int::class.java,
                key.bidNtceNo,
            ),
        ).isZero()
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bid_notice_attachments", Int::class.java)).isZero()
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bid_notice_construction_capability_limits", Int::class.java)).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM nara_source_payload_processing_jobs WHERE id=?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo("PROCESSING")
    }

    private fun insertProcessingJob(itemCount: Int): NaraSourcePayloadJobClaimResult {
        val token = UUID.randomUUID()
        val startedAt = OffsetDateTime.now()
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, business_type, query_type, status, processing_token,
                        processing_started_at, processing_attempt_count, item_count
                    ) VALUES ('BID_NOTICE_LIST', ?, 'CONSTRUCTION', 'REGISTERED_AT', 'PROCESSING', ?, ?, 1, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "request-${UUID.randomUUID()}",
                    token,
                    startedAt,
                    itemCount,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_source_payloads
                (id, source, operation, collection_mode, request_key, request_params, payload_json,
                 fetched_at, item_count, processing_job_id)
            VALUES (11, 'NARA', 'GET_BID_PBLANC_LIST_INFO_CNSTWK', 'REALTIME', ?, '{}'::jsonb, '{}'::jsonb, ?, ?, ?)
            """.trimIndent(),
            "raw-${UUID.randomUUID()}",
            startedAt,
            itemCount,
            jobId,
        )
        return NaraSourcePayloadJobClaimResult(
            jobId = jobId,
            payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
            requestKey = "request-key",
            processingToken = token,
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = startedAt,
            businessType = BidType.CONSTRUCTION,
            itemCount = itemCount,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )
    }
}
