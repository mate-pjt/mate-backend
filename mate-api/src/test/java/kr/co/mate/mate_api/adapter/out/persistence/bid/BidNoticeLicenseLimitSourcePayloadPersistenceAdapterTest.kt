package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.job.BidNoticeLicenseLimitNormalizationCoordinator
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(
    BidNoticeLicenseLimitSourcePayloadPersistenceAdapter::class,
    BidNoticeLicenseLimitDirectNormalizationPersistenceAdapter::class,
    TestcontainersConfiguration::class,
)
class BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest {
    private val jsonMapper = JsonMapper.builder().build()
    private var nextProcessingJobId = PROCESSING_JOB_ID_START

    @Autowired
    private lateinit var port: BidNoticeLicenseLimitSourcePayloadPort

    @Autowired
    private lateinit var directNormalizationPort: BidNoticeLicenseLimitNormalizationCoordinator

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired private lateinit var industryIngestion: IndustrySourcePayloadIngestionUseCase

    @Autowired private lateinit var industryRuns: kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunUseCase

    @Autowired private lateinit var industryCompletion:
        kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionUseCase

    @Autowired private lateinit var industryCoordinator:
        kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator

    @MockitoBean private lateinit var dispatcher:
        kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher

    @BeforeEach
    fun setUp() {
        nextProcessingJobId = PROCESSING_JOB_ID_START
        cleanupOwnedRows()
    }

    @AfterEach
    fun tearDown() {
        cleanupOwnedRows()
    }

    @Test
    @DisplayName("원문 JSON은 공통 Job과 연결해 저장하고 Job ID로 다시 조회한다")
    fun insertAndFindByProcessingJobId_savesLinkedSourcePayload() {
        val inserted = insertPayload(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        val found = port.findByProcessingJobId(inserted.processingJobId)

        assertThat(inserted.itemCount).isEqualTo(2)
        assertThat(inserted.payloadJson["response"]["header"]["resultCode"].stringValue()).isEqualTo("00")
        assertThat(found).isEqualTo(inserted)
    }

    @Test
    @DisplayName("WINDOW 원문 JSON은 기준 공고번호 없이 수집 실행 정보를 저장한다")
    fun insertIfAbsent_windowRequest_savesCollectionRunContextWithoutBidNoticeKey() {
        val collectionRunId = insertCollectionRun()

        val inserted =
            insertPayload(
                insertCommand(
                    requestKey = "$REQUEST_KEY:window",
                    itemCount = 2,
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                    collectionRunId = collectionRunId,
                    collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )
        val row = findSourcePayloadRow(inserted.id)

        assertThat(inserted.bidNtceNo).isNull()
        assertThat(inserted.bidNtceOrd).isNull()
        assertThat(inserted.requestScope).isEqualTo(BidNoticeLicenseLimitRequestScope.WINDOW)
        assertThat(inserted.collectionRunId).isEqualTo(collectionRunId)
        assertThat(inserted.collectionOperation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(row["raw_bid_ntce_no"]).isNull()
        assertThat(row["raw_bid_ntce_ord"]).isNull()
        assertThat(row["request_scope"]).isEqualTo("WINDOW")
        assertThat(row["collection_run_id"]).isEqualTo(collectionRunId)
        assertThat(row["collection_operation"]).isEqualTo("LICENSE_LIMIT")
    }

    @Test
    @DisplayName("정규화는 그룹/요구조건/허용업종/검색 인덱스를 저장한다")
    fun normalize_validItems_persistsNormalizedModelAndIndustryIndexes() {
        val sourcePayload = insertPayload(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = REQUIRED_INDUSTRY_CODE, name = "전기공사업")
        insertIndustry(code = ALLOWED_INDUSTRY_CODE, name = "정보통신공사업")
        insertIndustry(code = SOFTWARE_INDUSTRY_CODE, name = "소프트웨어사업자")

        val result =
            directNormalizationPort.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(
                                itemIndex = 0,
                                groupNo = 1,
                                sequenceNo = 1,
                                requiredLicense =
                                    industryCandidate(
                                        "전기공사업/$REQUIRED_INDUSTRY_CODE",
                                        "전기공사업",
                                        REQUIRED_INDUSTRY_CODE,
                                    ),
                                allowedIndustries =
                                    listOf(
                                        industryCandidate(
                                            "정보통신공사업/$ALLOWED_INDUSTRY_CODE",
                                            "정보통신공사업",
                                            ALLOWED_INDUSTRY_CODE,
                                        ),
                                    ),
                            ),
                            normalizeItem(
                                itemIndex = 1,
                                groupNo = 1,
                                sequenceNo = 2,
                                requiredLicense =
                                    industryCandidate(
                                        "소프트웨어사업자/$SOFTWARE_INDUSTRY_CODE",
                                        "소프트웨어사업자",
                                        SOFTWARE_INDUSTRY_CODE,
                                    ),
                                allowedIndustries = emptyList(),
                            ),
                        ),
                    itemCount = 2,
                ),
            )

        assertThat(result.succeededItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(result.normalizedGroupCount).isEqualTo(1)
        assertThat(result.normalizedRequirementCount).isEqualTo(2)
        assertThat(result.normalizedAllowedIndustryCount).isEqualTo(1)
        assertThat(result.indexedIndustryCount).isZero()
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_groups")).isEqualTo(1)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_requirements")).isEqualTo(2)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_allowed_industries")).isEqualTo(1)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_industries WHERE source_type = 'LICENSE_LIMIT'")).isZero()
    }

    @Test
    @DisplayName("정규화는 active·legacy 포함 관계 snapshot을 저장하되 completion 전 raw 업종을 색인하지 않는다")
    fun normalize_inclusionRelations_persistsIdempotentSnapshotsWithoutPublishingIndex() {
        val sourcePayload = insertPayload(insertCommand(requestKey = "$REQUEST_KEY:inclusion", itemCount = 1))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = "5246", name = "식품판매업")
        insertIndustry(code = "1399", name = "식품제조·가공업")
        insertIndustryInclusionRelations(
            sourceCode = "5246",
            relations =
                listOf(
                    "1399" to "식품제조·가공업",
                    "4013" to "축산물판매업",
                    "5211" to "식품소분업",
                ),
        )
        val command =
            normalizeCommand(
                sourcePayloadId = sourcePayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            requiredLicense = industryCandidate("식품판매업/5246", "식품판매업", "5246"),
                            allowedIndustries = listOf(industryCandidate("식품제조·가공업/1399", "식품제조·가공업", "1399")),
                        ),
                    ),
                itemCount = 1,
            )

        directNormalizationPort.normalize(command)
        directNormalizationPort.normalize(command)

        val snapshots =
            jdbcTemplate.queryForList(
                """
                SELECT industry_code, reference_status, industry_id
                FROM bid_notice_license_limit_inclusion_snapshots
                WHERE deleted_at IS NULL
                ORDER BY industry_code
                """.trimIndent(),
            )
        assertThat(snapshots.map { it["industry_code"] }).containsExactly("1399", "4013", "5211")
        assertThat(snapshots.associate { it["industry_code"] to it["reference_status"] })
            .containsEntry("1399", "ACTIVE")
            .containsEntry("4013", "LEGACY_COMPATIBLE")
            .containsEntry("5211", "LEGACY_COMPATIBLE")
        assertThat(snapshots.single { it["industry_code"] == "1399" }["industry_id"]).isNotNull()
        assertThat(snapshots.filter { it["industry_code"] != "1399" }).allSatisfy { assertThat(it["industry_id"]).isNull() }
        assertThat(activeIndustryIndexCodes()).isEmpty()
    }

    @Test
    @DisplayName("업종 매칭은 이름 매칭과 미매핑, 동명이업종, null 후보를 구분해 저장한다")
    fun normalize_industryCandidates_persistsNameUnmappedAmbiguousAndNullStatuses() {
        val sourcePayload = insertPayload(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = REQUIRED_INDUSTRY_CODE, name = "전기공사업")
        insertIndustry(code = AMBIGUOUS_INDUSTRY_CODE_ONE, name = "동명이업종")
        insertIndustry(code = AMBIGUOUS_INDUSTRY_CODE_TWO, name = "동명이업종")

        val result =
            directNormalizationPort.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(
                                itemIndex = 0,
                                sequenceNo = 1,
                                requiredLicense = industryCandidate("전기공사업", "전기공사업", null),
                                allowedIndustries =
                                    listOf(
                                        industryCandidate("없는업종", "없는업종", null),
                                        industryCandidate("동명이업종", "동명이업종", null),
                                    ),
                            ),
                            normalizeItem(
                                itemIndex = 1,
                                sequenceNo = 2,
                                requiredLicense = null,
                            ),
                        ),
                    itemCount = 2,
                ),
            )

        assertThat(result.indexedIndustryCount).isZero()
        assertThat(activeIndustryIndexCodes()).isEmpty()

        val requirements =
            jdbcTemplate.queryForList(
                """
                SELECT sequence_no, mapping_status, required_industry_id
                FROM bid_notice_license_limit_requirements
                ORDER BY sequence_no
                """.trimIndent(),
            )
        assertThat(requirements.map { it["mapping_status"] }).containsExactly("MATCHED_BY_NAME", "UNMAPPED")
        assertThat(requirements.first()["required_industry_id"]).isNotNull()
        assertThat(requirements.last()["required_industry_id"]).isNull()

        val allowedByRawName =
            jdbcTemplate
                .queryForList(
                    """
                    SELECT raw_industry_name, mapping_status, industry_id
                    FROM bid_notice_license_limit_allowed_industries
                    ORDER BY raw_industry_name
                    """.trimIndent(),
                ).associateBy { it["raw_industry_name"] as String }
        assertThat(allowedByRawName.getValue("없는업종")["mapping_status"]).isEqualTo("UNMAPPED")
        assertThat(allowedByRawName.getValue("없는업종")["industry_id"]).isNull()
        assertThat(allowedByRawName.getValue("동명이업종")["mapping_status"]).isEqualTo("AMBIGUOUS_NAME")
        assertThat(allowedByRawName.getValue("동명이업종")["industry_id"]).isNull()
    }

    @Test
    @DisplayName("재정규화만으로는 publication 전 공고-업종 검색 인덱스를 만들지 않는다")
    fun normalize_reprocessedBidNotice_doesNotPublishIndustryIndexes() {
        val firstPayload = insertPayload(insertCommand(requestKey = "$REQUEST_KEY:first", itemCount = 1))
        val secondPayload = insertPayload(insertCommand(requestKey = "$REQUEST_KEY:second", itemCount = 1))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = REQUIRED_INDUSTRY_CODE, name = "전기공사업")
        insertIndustry(code = ALLOWED_INDUSTRY_CODE, name = "정보통신공사업")

        directNormalizationPort.normalize(
            normalizeCommand(
                sourcePayloadId = firstPayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            requiredLicense =
                                industryCandidate(
                                    "전기공사업/$REQUIRED_INDUSTRY_CODE",
                                    "전기공사업",
                                    REQUIRED_INDUSTRY_CODE,
                                ),
                            allowedIndustries =
                                listOf(
                                    industryCandidate(
                                        "정보통신공사업/$ALLOWED_INDUSTRY_CODE",
                                        "정보통신공사업",
                                        ALLOWED_INDUSTRY_CODE,
                                    ),
                                ),
                        ),
                    ),
                itemCount = 1,
            ),
        )

        directNormalizationPort.normalize(
            normalizeCommand(
                sourcePayloadId = secondPayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            requiredLicense =
                                industryCandidate(
                                    "전기공사업/$REQUIRED_INDUSTRY_CODE",
                                    "전기공사업",
                                    REQUIRED_INDUSTRY_CODE,
                                ),
                        ),
                    ),
                itemCount = 1,
            ),
        )

        assertThat(activeIndustryIndexCodes()).isEmpty()
        assertThat(deletedIndustryIndexCodes()).isEmpty()
    }

    @Test
    @DisplayName("정규화는 parse failure와 공고 미매칭을 실패로 저장하고 부분 성공 상태를 계산한다")
    fun normalize_failures_persistsFailuresAndPartialStatus() {
        val sourcePayload = insertPayload(insertCommand(requestKey = REQUEST_KEY, itemCount = 3))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = REQUIRED_INDUSTRY_CODE, name = "전기공사업")

        val result =
            directNormalizationPort.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(
                                itemIndex = 0,
                                bidNtceNo = "R25BK00937461",
                                requiredLicense =
                                    industryCandidate(
                                        "전기공사업/$REQUIRED_INDUSTRY_CODE",
                                        "전기공사업",
                                        REQUIRED_INDUSTRY_CODE,
                                    ),
                            ),
                            normalizeItem(
                                itemIndex = 1,
                                bidNtceNo = "MISSING",
                                requiredLicense = industryCandidate("없는업종/9999", "없는업종", "9999"),
                            ),
                        ),
                    failures =
                        listOf(
                            BidNoticeLicenseLimitNormalizeFailure(
                                itemIndex = 2,
                                sourceItemKey = "R25BK00937461:000:9:9",
                                bidNtceNo = "R25BK00937461",
                                bidNtceOrd = "000",
                                errorCode = "INVALID_GROUP_NO",
                                errorField = "lmtGrpNo",
                                errorMessage = "invalid group",
                                rawItemJson = json("""{"bad":true}"""),
                            ),
                        ),
                    itemCount = 3,
                ),
            )

        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.failedItemCount).isEqualTo(2)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_failures")).isEqualTo(2)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT error_code FROM bid_notice_license_limit_failures ORDER BY item_index",
                String::class.java,
            ),
        ).containsExactly("BID_NOTICE_NOT_FOUND", "INVALID_GROUP_NO")
    }

    @Test
    @DisplayName("정규화 가능한 item이 없으면 실패 건수를 반환한다")
    fun normalize_allItemsFailed_returnsFailedCount() {
        val sourcePayload = insertPayload(insertCommand(requestKey = REQUEST_KEY, itemCount = 1))

        val result =
            directNormalizationPort.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items = listOf(normalizeItem(itemIndex = 0, bidNtceNo = "MISSING")),
                    itemCount = 1,
                ),
            )

        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isEqualTo(1)
    }

    @Test
    @DisplayName("WINDOW 범위 밖 item은 원문 건수에 남기고 성공과 실패 건수에는 포함하지 않는다")
    fun normalize_windowOutOfScopeItems_preservesRawItemCountAndReturnsZeroCounts() {
        val collectionRunId = insertCollectionRun()
        val sourcePayload =
            insertPayload(
                insertCommand(
                    requestKey = REQUEST_KEY,
                    itemCount = 2,
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                    collectionRunId = collectionRunId,
                    collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )

        val result =
            directNormalizationPort.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items = emptyList(),
                    itemCount = 2,
                ),
            )

        assertThat(result.itemCount).isEqualTo(2)
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isZero()
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_failures")).isZero()
    }

    private fun insertCommand(
        requestKey: String,
        itemCount: Int,
        payloadJson: JsonNode = payloadJson(),
        bidNtceNo: String? = BID_NTCE_NO,
        bidNtceOrd: String? = BID_NTCE_ORD,
        requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
    ): BidNoticeLicenseLimitSourcePayloadInsertCommand =
        BidNoticeLicenseLimitSourcePayloadInsertCommand(
            processingJobId = nextProcessingJobId++,
            source = "NARA",
            operation = "getBidPblancListInfoLicenseLimit",
            requestKey = requestKey,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            requestParams = json("""{"pageNo":1}"""),
            payloadJson = payloadJson,
            fetchedAt = SAVED_AT,
            itemCount = itemCount,
            savedAt = SAVED_AT,
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
        )

    private fun insertPayload(command: BidNoticeLicenseLimitSourcePayloadInsertCommand): BidNoticeLicenseLimitSourcePayloadResult {
        jdbcTemplate.update(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                id, payload_type, request_key, collection_run_id, collection_operation, page_no, status, item_count
            ) VALUES (?, 'LICENSE_LIMIT', ?, ?, ?, ?, 'RECEIVED', ?)
            """.trimIndent(),
            command.processingJobId,
            command.requestKey,
            command.collectionRunId,
            command.collectionOperation?.name,
            if (command.collectionRunId == null) null else 1,
            command.itemCount,
        )
        return port.insert(command)
    }

    private fun normalizeCommand(
        sourcePayloadId: Long,
        items: List<BidNoticeLicenseLimitNormalizeItem>,
        failures: List<BidNoticeLicenseLimitNormalizeFailure> = emptyList(),
        itemCount: Int,
    ): BidNoticeLicenseLimitNormalizeCommand =
        BidNoticeLicenseLimitNormalizeCommand(
            sourcePayloadId = sourcePayloadId,
            parsedItems = items,
            itemFailures = failures,
            itemCount = itemCount,
            normalizedAt = SAVED_AT,
        )

    private fun normalizeItem(
        itemIndex: Int,
        bidNtceNo: String = "R25BK00937461",
        bidNtceOrd: String = "000",
        groupNo: Int = 1,
        sequenceNo: Int = 1,
        requiredLicense: BidNoticeLicenseLimitIndustryCandidate? = null,
        allowedIndustries: List<BidNoticeLicenseLimitIndustryCandidate> = emptyList(),
    ): BidNoticeLicenseLimitNormalizeItem =
        BidNoticeLicenseLimitNormalizeItem(
            itemIndex = itemIndex,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            sourceItemKey = "$bidNtceNo:$bidNtceOrd:$groupNo:$sequenceNo",
            groupNo = groupNo,
            sequenceNo = sequenceNo,
            requiredLicense = requiredLicense,
            allowedIndustries = allowedIndustries,
            majorFieldRaw = "[1^토공사]",
            rawLicenseName = requiredLicense?.rawText,
            rawItemJson = json("""{"itemIndex":$itemIndex}"""),
        )

    private fun industryCandidate(
        rawText: String,
        name: String,
        code: String?,
    ): BidNoticeLicenseLimitIndustryCandidate =
        BidNoticeLicenseLimitIndustryCandidate(
            rawText = rawText,
            name = name,
            code = code,
        )

    private fun insertBidNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, ?, ?, 'CONSTRUCTION', 'NORMAL')
            """.trimIndent(),
            bidNtceNo,
            bidNtceOrd,
            "테스트 공고",
        )
    }

    @Test
    fun normalize_realOfficialIngestionExpandsAtoBButNeverBtoA() {
        ingestOfficialRelation()
        val sourcePayload = insertPayload(insertCommand(requestKey = "$REQUEST_KEY:official-forward", itemCount = 2))
        insertBidNotice("R25BK00937461", "000")
        directNormalizationPort.normalize(
            normalizeCommand(
                sourcePayloadId = sourcePayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            sequenceNo = 1,
                            requiredLicense = industryCandidate("토목공사업/0001", "토목공사업", "0001"),
                            allowedIndustries = emptyList(),
                        ),
                        normalizeItem(
                            itemIndex = 1,
                            sequenceNo = 2,
                            requiredLicense = industryCandidate("토목건축공사업/0003", "토목건축공사업", "0003"),
                            allowedIndustries = emptyList(),
                        ),
                    ),
                itemCount = 2,
            ),
        )
        val rows =
            jdbcTemplate.queryForList(
                """SELECT r.parsed_license_code, s.industry_code FROM bid_notice_license_limit_inclusion_snapshots s
               JOIN bid_notice_license_limit_requirements r ON r.id=s.requirement_id
               WHERE r.source_payload_id=? AND s.deleted_at IS NULL ORDER BY r.id""",
                sourcePayload.id,
            )
        assertThat(rows).containsExactly(mapOf("parsed_license_code" to "0001", "industry_code" to "0003"))
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM industry_inclusion_relations r JOIN industries i ON i.id=r.source_industry_id WHERE i.code='0003'",
                Int::class.java,
            ),
        ).isZero()
    }

    @ParameterizedTest
    @ValueSource(strings = ["MISSING", "INACTIVE", "DELETED"])
    fun normalize_realIngestionKeepsLegacyCodeAndNameWhenIncludedMasterUnavailable(state: String) {
        ingestOfficialRelation(includeAllowedMaster = state != "MISSING")
        when (state) {
            "INACTIVE" -> jdbcTemplate.update("UPDATE industries SET is_active=FALSE WHERE code='0003'")
            "DELETED" -> jdbcTemplate.update("UPDATE industries SET deleted_at=CURRENT_TIMESTAMP WHERE code='0003'")
        }
        val sourcePayload = insertPayload(insertCommand(requestKey = "$REQUEST_KEY:official-legacy", itemCount = 1))
        insertBidNotice("R25BK00937461", "000")
        directNormalizationPort.normalize(
            normalizeCommand(
                sourcePayloadId = sourcePayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            requiredLicense = industryCandidate("토목공사업/0001", "토목공사업", "0001"),
                            allowedIndustries = emptyList(),
                        ),
                    ),
                itemCount = 1,
            ),
        )
        val row =
            jdbcTemplate.queryForMap(
                """SELECT s.industry_code, s.industry_name, s.industry_id, s.reference_status
               FROM bid_notice_license_limit_inclusion_snapshots s JOIN bid_notice_license_limit_requirements r ON r.id=s.requirement_id
               WHERE r.source_payload_id=? AND s.deleted_at IS NULL""",
                sourcePayload.id,
            )
        assertThat(row)
            .containsEntry("industry_code", "0003")
            .containsEntry("industry_name", "토목건축공사업")
            .containsEntry("reference_status", "LEGACY_COMPATIBLE")
            .containsEntry("industry_id", null)
    }

    private fun ingestOfficialRelation(includeAllowedMaster: Boolean = true) {
        val allowed =
            if (includeAllowedMaster) {
                "," +
                    """{"indstrytyCd":"0003","indstrytyNm":"토목건축공사업","inclsnLcns":"[1^0001^토목공사업^0003^토목건축공사업]"}"""
            } else {
                ""
            }
        val total = if (includeAllowedMaster) 2 else 1
        val run =
            industryRuns
                .register(
                    kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunCommand(
                        "mat260-bid-${UUID.randomUUID()}",
                        "FULL",
                        1,
                        total,
                        "NARA",
                        "getIndstrytyBaseLawrgltInfoList",
                        jsonMapper.readTree("""{"type":"json"}"""),
                    ),
                ).syncRunId
        val receipt =
            industryIngestion.ingest(
                IndustrySourcePayloadIngestCommand(
                    source = "NARA",
                    operation = "getIndstrytyBaseLawrgltInfoList",
                    requestKey = "NARA:getIndstrytyBaseLawrgltInfoList:syncRunId=$run:page=1",
                    requestParams = jsonMapper.readTree("""{"pageNo":1,"numOfRows":$total,"type":"json","snapshotDate":"2026-01-01"}"""),
                    fetchedAt = OffsetDateTime.parse("2026-01-01T00:00:00Z"),
                    syncRunId = run,
                    pageNo = 1,
                    payloadJson =
                        jsonMapper.readTree(
                            """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":1,"numOfRows":$total,"totalCount":$total,"items":{"item":[
                {"indstrytyCd":"0001","indstrytyNm":"토목공사업","inclsnLcns":"[1^0001^토목공사업^0003^토목건축공사업]"}$allowed
            ]}}}}""",
                        ),
                ),
            )
        industryCoordinator.process(requireNotNull(receipt.processingJobId))
        assertThat(queryForInt("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        assertThat(
            industryCompletion
                .complete(
                    kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand(
                        run,
                        industryRuns.get(run).runRevision,
                    ),
                ).runStatus,
        ).isEqualTo("APPLIED")
    }

    private fun insertIndustry(
        code: String,
        name: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO industries (code, name, is_active)
            VALUES (?, ?, TRUE)
            """.trimIndent(),
            code,
            name,
        )
    }

    private fun insertIndustryInclusionRelations(
        sourceCode: String,
        relations: List<Pair<String, String>>,
    ) {
        val sourceIndustryId =
            requireNotNull(jdbcTemplate.queryForObject("SELECT id FROM industries WHERE code = ?", Long::class.java, sourceCode))
        val industrySourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                            WITH j AS (
                        INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,processing_attempt_count,processed_at)
                        VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,'PROCESSED',1,CURRENT_TIMESTAMP) RETURNING id
                    ), r AS (
                        INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,current_processing_job_id)
                        SELECT 'NARA','getIndstrytyBaseLawrgltInfoList',?,'{}'::jsonb,'{}'::jsonb,CURRENT_TIMESTAMP,j.id FROM j RETURNING id,current_processing_job_id
                    ), l AS (
                        INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,created_at,
                            saved_master_item_count,deferred_relation_item_count,inserted_master_count,updated_master_count,skipped_deleted_master_count,skipped_stale_master_count)
                        SELECT current_processing_job_id,id,'INITIAL','industry-master-v2',CURRENT_TIMESTAMP,0,0,0,0,0,0 FROM r RETURNING source_payload_id
                    ) SELECT source_payload_id FROM l
                    """.trimIndent(),
                    Long::class.java,
                    "license-snapshot-${UUID.randomUUID()}",
                ),
            )
        relations.forEachIndexed { index, (code, name) ->
            jdbcTemplate.update(
                """
                INSERT INTO industry_inclusion_relations (
                    source_industry_id, source_payload_id, sequence_no,
                    included_industry_code, included_industry_name
                ) VALUES (?, ?, ?, ?, ?)
                """.trimIndent(),
                sourceIndustryId,
                industrySourcePayloadId,
                index + 1,
                code,
                name,
            )
        }
    }

    private fun insertCollectionRun(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key,
                collection_mode,
                window_start,
                window_end,
                status,
                started_at
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            COLLECTION_RUN_KEY,
            SAVED_AT.minusMinutes(30),
            SAVED_AT,
            SAVED_AT.minusMinutes(30),
        ) ?: error("수집 실행 테스트 데이터 id를 만들 수 없습니다.")

    private fun findSourcePayloadRow(id: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_license_limit_source_payloads WHERE id = ?",
            id,
        )

    private fun payloadJson(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {"items": {"item": []}}
              }
            }
            """.trimIndent(),
        )

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    private fun queryForInt(sql: String): Int = jdbcTemplate.queryForObject(sql, Int::class.java) ?: 0

    private fun activeIndustryIndexCodes(): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT i.code
            FROM bid_notice_industries bni
            JOIN industries i ON i.id = bni.industry_id
            WHERE bni.source_type = 'LICENSE_LIMIT'
              AND bni.deleted_at IS NULL
            ORDER BY i.code
            """.trimIndent(),
            String::class.java,
        )

    private fun deletedIndustryIndexCodes(): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT i.code
            FROM bid_notice_industries bni
            JOIN industries i ON i.id = bni.industry_id
            WHERE bni.source_type = 'LICENSE_LIMIT'
              AND bni.deleted_at IS NOT NULL
            ORDER BY i.code
            """.trimIndent(),
            String::class.java,
        )

    private fun cleanupOwnedRows() {
        // 이 클래스 전용 DB에서 commit된 FULL 회차와 불변 Job 이력을 다음 사례에 섞지 않는다.
        jdbcTemplate.execute(
            "TRUNCATE TABLE industry_master_sync_runs,industry_source_payloads,nara_source_payload_processing_jobs RESTART IDENTITY CASCADE",
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_license_limit_inclusion_snapshots
            WHERE requirement_id IN (
                SELECT r.id
                FROM bid_notice_license_limit_requirements r
                JOIN bid_notice_license_limit_source_payloads p ON p.id = r.source_payload_id
                WHERE p.request_key LIKE ?
            )
            """.trimIndent(),
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_license_limit_allowed_industries
            WHERE requirement_id IN (
                SELECT r.id
                FROM bid_notice_license_limit_requirements r
                JOIN bid_notice_license_limit_source_payloads p ON p.id = r.source_payload_id
                WHERE p.request_key LIKE ?
            )
            """.trimIndent(),
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_license_limit_requirements
            WHERE source_payload_id IN (
                SELECT id FROM bid_notice_license_limit_source_payloads WHERE request_key LIKE ?
            )
            """.trimIndent(),
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_license_limit_groups
            WHERE source_payload_id IN (
                SELECT id FROM bid_notice_license_limit_source_payloads WHERE request_key LIKE ?
            )
            """.trimIndent(),
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_license_limit_failures
            WHERE source_payload_id IN (
                SELECT id FROM bid_notice_license_limit_source_payloads WHERE request_key LIKE ?
            )
            """.trimIndent(),
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_source_payloads WHERE request_key LIKE ?",
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            "DELETE FROM nara_source_payload_processing_jobs WHERE request_key LIKE ?",
            "$REQUEST_KEY%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM nara_collection_run_operations
            WHERE collection_run_id IN (
                SELECT id FROM nara_collection_runs WHERE collection_run_key = ?
            )
            """.trimIndent(),
            COLLECTION_RUN_KEY,
        )
        jdbcTemplate.update("DELETE FROM nara_collection_runs WHERE collection_run_key = ?", COLLECTION_RUN_KEY)
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_industries
            WHERE bid_notice_id IN (
                SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?
            )
            """.trimIndent(),
            TEST_NOTICE_NO,
            TEST_NOTICE_ORD,
        )
        jdbcTemplate.update(
            "DELETE FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            TEST_NOTICE_NO,
            TEST_NOTICE_ORD,
        )
        jdbcTemplate.update(
            "DELETE FROM industries WHERE code IN (?, ?, ?, ?, ?)",
            REQUIRED_INDUSTRY_CODE,
            ALLOWED_INDUSTRY_CODE,
            SOFTWARE_INDUSTRY_CODE,
            AMBIGUOUS_INDUSTRY_CODE_ONE,
            AMBIGUOUS_INDUSTRY_CODE_TWO,
        )
    }

    private companion object {
        private const val REQUEST_KEY = "nara-license-limit:2026-07-05:1"
        private const val BID_NTCE_NO = "20260700001"
        private const val BID_NTCE_ORD = "00"
        private const val TEST_NOTICE_NO = "R25BK00937461"
        private const val TEST_NOTICE_ORD = "000"
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
        private const val REQUIRED_INDUSTRY_CODE = "9401"
        private const val ALLOWED_INDUSTRY_CODE = "9402"
        private const val SOFTWARE_INDUSTRY_CODE = "9403"
        private const val AMBIGUOUS_INDUSTRY_CODE_ONE = "9404"
        private const val AMBIGUOUS_INDUSTRY_CODE_TWO = "9405"
        private const val PROCESSING_JOB_ID_START = 9_400_001L
        private val SAVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-07-05T10:30:00+09:00")
    }
}
