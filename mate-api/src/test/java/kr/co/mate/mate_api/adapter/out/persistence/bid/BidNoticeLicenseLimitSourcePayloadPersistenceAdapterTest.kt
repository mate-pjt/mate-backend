package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeLicenseLimitSourcePayloadPersistenceAdapter::class, TestcontainersConfiguration::class)
class BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var port: BidNoticeLicenseLimitSourcePayloadPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_allowed_industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_requirements RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_groups RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_operations RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industries RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("원문 JSON 저장 데이터는 requestKey 기준으로 멱등 저장된다")
    fun insertIfAbsent_sameRequestKey_returnsDuplicateWithoutOverwrite() {
        val inserted = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        val duplicate =
            port.insertIfAbsent(
                insertCommand(requestKey = REQUEST_KEY, itemCount = 99, payloadJson = json("""{"changed":true}""")),
            )

        assertThat(inserted.duplicate).isFalse()
        assertThat(inserted.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.RECEIVED)
        assertThat(inserted.itemCount).isEqualTo(2)
        assertThat(inserted.payloadJson["response"]["header"]["resultCode"].stringValue()).isEqualTo("00")
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.id).isEqualTo(inserted.id)
        assertThat(duplicate.itemCount).isEqualTo(2)
        assertThat(duplicate.payloadJson.path("changed").isMissingNode).isTrue()
    }

    @Test
    @DisplayName("WINDOW 원문 JSON은 기준 공고번호 없이 수집 실행 정보를 저장한다")
    fun insertIfAbsent_windowRequest_savesCollectionRunContextWithoutBidNoticeKey() {
        val collectionRunId = insertCollectionRun()

        val inserted =
            port.insertIfAbsent(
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
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = "0037", name = "전기공사업")
        insertIndustry(code = "0036", name = "정보통신공사업")
        insertIndustry(code = "1468", name = "소프트웨어사업자")

        val result =
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(
                                itemIndex = 0,
                                groupNo = 1,
                                sequenceNo = 1,
                                requiredLicense = industryCandidate("전기공사업/0037", "전기공사업", "0037"),
                                allowedIndustries = listOf(industryCandidate("정보통신공사업/0036", "정보통신공사업", "0036")),
                            ),
                            normalizeItem(
                                itemIndex = 1,
                                groupNo = 1,
                                sequenceNo = 2,
                                requiredLicense = industryCandidate("소프트웨어사업자/1468", "소프트웨어사업자", "1468"),
                                allowedIndustries = emptyList(),
                            ),
                        ),
                    itemCount = 2,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(result.normalizedGroupCount).isEqualTo(1)
        assertThat(result.normalizedRequirementCount).isEqualTo(2)
        assertThat(result.normalizedAllowedIndustryCount).isEqualTo(1)
        assertThat(result.indexedIndustryCount).isEqualTo(3)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_groups")).isEqualTo(1)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_requirements")).isEqualTo(2)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_license_limit_allowed_industries")).isEqualTo(1)
        assertThat(queryForInt("SELECT COUNT(*) FROM bid_notice_industries WHERE source_type = 'LICENSE_LIMIT'")).isEqualTo(3)
    }

    @Test
    @DisplayName("업종 매칭은 이름 매칭과 미매핑, 동명이업종, null 후보를 구분해 저장한다")
    fun normalize_industryCandidates_persistsNameUnmappedAmbiguousAndNullStatuses() {
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 2))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = "0037", name = "전기공사업")
        insertIndustry(code = "9001", name = "동명이업종")
        insertIndustry(code = "9002", name = "동명이업종")

        val result =
            port.normalize(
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

        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED)
        assertThat(result.indexedIndustryCount).isEqualTo(1)
        assertThat(activeIndustryIndexCodes()).containsExactly("0037")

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
    @DisplayName("재정규화는 이번 결과에서 빠진 공고-업종 검색 인덱스를 soft-delete한다")
    fun normalize_reprocessedBidNotice_deactivatesStaleIndustryIndexes() {
        val firstPayload = port.insertIfAbsent(insertCommand(requestKey = "$REQUEST_KEY:first", itemCount = 1))
        val secondPayload = port.insertIfAbsent(insertCommand(requestKey = "$REQUEST_KEY:second", itemCount = 1))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = "0037", name = "전기공사업")
        insertIndustry(code = "0036", name = "정보통신공사업")

        port.normalize(
            normalizeCommand(
                sourcePayloadId = firstPayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            requiredLicense = industryCandidate("전기공사업/0037", "전기공사업", "0037"),
                            allowedIndustries = listOf(industryCandidate("정보통신공사업/0036", "정보통신공사업", "0036")),
                        ),
                    ),
                itemCount = 1,
            ),
        )

        port.normalize(
            normalizeCommand(
                sourcePayloadId = secondPayload.id,
                items =
                    listOf(
                        normalizeItem(
                            itemIndex = 0,
                            requiredLicense = industryCandidate("전기공사업/0037", "전기공사업", "0037"),
                        ),
                    ),
                itemCount = 1,
            ),
        )

        assertThat(activeIndustryIndexCodes()).containsExactly("0037")
        assertThat(deletedIndustryIndexCodes()).containsExactly("0036")
    }

    @Test
    @DisplayName("정규화는 parse failure와 공고 미매칭을 실패로 저장하고 부분 성공 상태를 계산한다")
    fun normalize_failures_persistsFailuresAndPartialStatus() {
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 3))
        insertBidNotice("R25BK00937461", "000")
        insertIndustry(code = "0037", name = "전기공사업")

        val result =
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items =
                        listOf(
                            normalizeItem(
                                itemIndex = 0,
                                bidNtceNo = "R25BK00937461",
                                requiredLicense = industryCandidate("전기공사업/0037", "전기공사업", "0037"),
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

        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PARTIALLY_PROCESSED)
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
    @DisplayName("정규화 가능한 item이 없으면 FAILED 상태가 된다")
    fun normalize_allItemsFailed_returnsFailedStatus() {
        val sourcePayload = port.insertIfAbsent(insertCommand(requestKey = REQUEST_KEY, itemCount = 1))

        val result =
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items = listOf(normalizeItem(itemIndex = 0, bidNtceNo = "MISSING")),
                    itemCount = 1,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.FAILED)
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isEqualTo(1)
    }

    @Test
    @DisplayName("WINDOW 범위 밖 item은 원문 건수에 남기고 성공과 실패 0건의 PROCESSED 상태로 완료한다")
    fun normalize_windowOutOfScopeItems_preservesRawItemCountAndReturnsProcessed() {
        val collectionRunId = insertCollectionRun()
        val sourcePayload =
            port.insertIfAbsent(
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
            port.normalize(
                normalizeCommand(
                    sourcePayloadId = sourcePayload.id,
                    items = emptyList(),
                    itemCount = 2,
                ),
            )

        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED)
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
            "nara-20260707-1000-1029-incremental",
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

    private companion object {
        private const val REQUEST_KEY = "nara-license-limit:2026-07-05:1"
        private const val BID_NTCE_NO = "20260700001"
        private const val BID_NTCE_ORD = "00"
        private val SAVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-07-05T10:30:00+09:00")
    }
}
