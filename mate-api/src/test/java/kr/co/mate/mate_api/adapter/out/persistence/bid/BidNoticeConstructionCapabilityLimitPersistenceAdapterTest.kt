package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReplacement
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimit
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeConstructionCapabilityLimitPersistenceAdapterTest {
    @Autowired
    private lateinit var persistencePort: BidNoticeConstructionCapabilityLimitPersistencePort

    @Autowired
    private lateinit var queryPort: BidNoticeConstructionCapabilityLimitQueryPort

    @Autowired
    private lateinit var noticePort: BidNoticePersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    @DisplayName("current 제한은 source provenance와 공식 세부 공종을 보존하고 group·sequence 순으로 조회된다")
    fun replaceAndQuery_preservesProvenanceMappingAndOrder() {
        val noticeId = insertNotice("LIMIT-ORDER")
        val sourcePayloadId = insertSourcePayload("order")
        val current = industry("4989")
        val official = officialMapping("토공사업")
        val processedAt = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")

        persistencePort.replaceAll(
            sourcePayloadId,
            processedAt,
            listOf(
                replacement(
                    "LIMIT-ORDER",
                    7,
                    limit(2, 1, "토공사업", "0045", BigDecimal("9007199254740993"), official),
                    limit(1, 2, "지반조성ㆍ포장공사업", "4989", BigDecimal.ZERO, current),
                ),
            ),
        )

        val found = requireNotNull(queryPort.findByBidNoticeId(noticeId))
        assertThat(found.limits.map { it.groupNo to it.sequenceNo }).containsExactly(1 to 2, 2 to 1)
        assertThat(found.limits.map { it.requiredAmountKrw })
            .containsExactly(BigDecimal.ZERO, BigDecimal("9007199254740993"))
        assertThat(found.limits[0].mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE)
        assertThat(found.limits[0].displaySubcategoryName).isNull()
        assertThat(found.limits[1].mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR)
        assertThat(found.limits[1].matchedIndustryCode).isEqualTo(official.target.code)
        assertThat(found.limits[1].displaySubcategoryName).isEqualTo(official.displaySubcategoryName)

        val provenance =
            jdbc.queryForMap(
                """
                SELECT source_payload_id, source_notice_item_index, industry_reference_mapping_id
                FROM bid_notice_construction_capability_limits
                WHERE bid_notice_id=? AND group_no=2 AND sequence_no=1 AND deleted_at IS NULL
                """.trimIndent(),
                noticeId,
            )
        assertThat(provenance["source_payload_id"]).isEqualTo(sourcePayloadId)
        assertThat(provenance["source_notice_item_index"]).isEqualTo(7)
        assertThat(provenance["industry_reference_mapping_id"]).isEqualTo(official.mappingId)
    }

    @Test
    @DisplayName("새 source version은 이전 current를 history로 닫고 빈 목록도 기존 current를 모두 지운다")
    fun replaceThenEmpty_softDeletesOldAndClearsCurrent() {
        val noticeId = insertNotice("LIMIT-REPLACE")
        val target = industry("4989")
        val firstAt = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        val secondAt = firstAt.plusMinutes(1)
        val clearAt = secondAt.plusMinutes(1)
        persistencePort.replaceAll(
            insertSourcePayload("first"),
            firstAt,
            listOf(replacement("LIMIT-REPLACE", 0, limit(1, 1, "old", "4989", BigDecimal("100"), target))),
        )
        val oldId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM bid_notice_construction_capability_limits WHERE bid_notice_id=? AND deleted_at IS NULL",
                    Long::class.java,
                    noticeId,
                ),
            )

        persistencePort.replaceAll(
            insertSourcePayload("second"),
            secondAt,
            listOf(replacement("LIMIT-REPLACE", 1, limit(1, 1, "new", "4989", BigDecimal("200"), target))),
        )

        assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at FROM bid_notice_construction_capability_limits WHERE id=?",
                OffsetDateTime::class.java,
                oldId,
            ),
        ).isEqualTo(secondAt)
        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).limits.single().requiredAmountKrw)
            .isEqualByComparingTo("200")

        persistencePort.replaceAll(
            insertSourcePayload("empty"),
            clearAt,
            listOf(replacement("LIMIT-REPLACE", 2)),
        )

        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).limits).isEmpty()
        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_construction_capability_limits WHERE bid_notice_id=? AND deleted_at IS NULL",
                Int::class.java,
                noticeId,
            ),
        ).isZero()
    }

    @Test
    @DisplayName("한 원문 페이지의 공고가 100건을 넘어도 모든 공고의 제한을 교체한다")
    fun replace_moreThanHundredNotices_replacesAll() {
        val numbers = (1..150).map { "LIMIT-MANY-%03d".format(it) }
        val target = industry("4989")
        numbers.forEach(::insertNotice)

        persistencePort.replaceAll(
            insertSourcePayload("many"),
            OffsetDateTime.parse("2026-08-15T10:00:00+09:00"),
            numbers.mapIndexed { index, number ->
                replacement(number, index, limit(1, 1, "토공사업", "4989", BigDecimal("100"), target))
            },
        )

        assertThat(
            jdbc.queryForObject(
                """
                SELECT COUNT(DISTINCT limits.bid_notice_id)
                FROM bid_notice_construction_capability_limits limits
                JOIN bid_notices notices ON notices.id=limits.bid_notice_id
                WHERE notices.bid_ntce_no LIKE 'LIMIT-MANY-%' AND limits.deleted_at IS NULL
                """.trimIndent(),
                Int::class.java,
            ),
        ).isEqualTo(150)
    }

    @Test
    @DisplayName("중복 공고 key와 중복 group·sequence는 기존 current 변경 전에 거부한다")
    fun replace_invalidBatch_rejectsBeforeChangingCurrent() {
        val noticeId = insertNotice("LIMIT-INVALID")
        val sourcePayloadId = insertSourcePayload("invalid")
        val target = industry("4989")
        val preserved = replacement("LIMIT-INVALID", 0, limit(1, 1, "preserved", "4989", BigDecimal.ONE, target))
        persistencePort.replaceAll(sourcePayloadId, OffsetDateTime.now(), listOf(preserved))

        assertThatThrownBy {
            persistencePort.replaceAll(insertSourcePayload("duplicate-key"), OffsetDateTime.now(), listOf(preserved, preserved))
        }.isInstanceOf(MateException::class.java)
        assertThatThrownBy {
            persistencePort.replaceAll(
                insertSourcePayload("duplicate-position"),
                OffsetDateTime.now(),
                listOf(
                    replacement(
                        "LIMIT-INVALID",
                        1,
                        limit(1, 1, "one", "4989", BigDecimal.ONE, target),
                        limit(1, 1, "two", "4989", BigDecimal.TEN, target),
                    ),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).limits.single().rawIndustryName)
            .isEqualTo("preserved")
    }

    @Test
    @DisplayName("active 공고가 없으면 null이고 제한이 없으면 빈 목록이며 삭제된 공고도 null이다")
    fun query_noticeLifecycle_distinguishesMissingEmptyAndDeleted() {
        val noticeId = insertNotice("LIMIT-EMPTY")

        assertThat(queryPort.findByBidNoticeId(Long.MAX_VALUE)).isNull()
        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).limits).isEmpty()

        jdbc.update("UPDATE bid_notices SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", noticeId)
        assertThat(queryPort.findByBidNoticeId(noticeId)).isNull()
    }

    @Test
    @DisplayName("DB 모순으로 current가 101건이면 sentinel 조회가 consistency error로 차단한다")
    fun query_moreThanMaximum_throwsConsistencyError() {
        val noticeId = insertNotice("LIMIT-SENTINEL")
        val sourcePayloadId = insertSourcePayload("sentinel")
        repeat(101) { index ->
            jdbc.update(
                """
                INSERT INTO bid_notice_construction_capability_limits(
                    source_payload_id,bid_notice_id,source_notice_item_index,group_no,sequence_no,
                    raw_entry,raw_industry_name,raw_industry_code,required_amount_krw,mapping_status
                ) VALUES (?,?,0,1,?,'entry','unknown','0000',1,'UNMAPPED')
                """.trimIndent(),
                sourcePayloadId,
                noticeId,
                index + 1,
            )
        }

        assertThatThrownBy { queryPort.findByBidNoticeId(noticeId) }
            .isInstanceOf(MateException::class.java)
    }

    private fun insertNotice(number: String): Long {
        noticePort.upsertAll(
            listOf(
                BidNoticeUpsertCommand(
                    bidNtceNo = number,
                    bidNtceOrd = "00",
                    sourceVersionAt = OffsetDateTime.parse("2026-08-15T09:00:00+09:00"),
                    noticeName = "notice-$number",
                ),
            ),
        )
        return requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM bid_notices WHERE bid_ntce_no=? AND bid_ntce_ord='00'",
                Long::class.java,
                number,
            ),
        )
    }

    private fun insertSourcePayload(label: String): Long {
        val key = "limit-$label-${UUID.randomUUID()}"
        return requireNotNull(
            jdbc.queryForObject(
                """
                WITH job AS (
                    INSERT INTO nara_source_payload_processing_jobs(
                        payload_type,request_key,business_type,query_type,status,item_count
                    ) VALUES ('BID_NOTICE_LIST',?,'CONSTRUCTION','REGISTERED_AT','RECEIVED',1)
                    RETURNING id
                )
                INSERT INTO bid_notice_source_payloads(
                    source,operation,collection_mode,request_key,request_params,payload_json,fetched_at,item_count,processing_job_id
                ) SELECT 'NARA','GET_BID_PBLANC_LIST_INFO_CNSTWK','AUTO',?,'{}','{}',CURRENT_TIMESTAMP,1,id FROM job
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                key,
                key,
            ),
        )
    }

    private fun industry(code: String): TargetFixture =
        jdbc.queryForObject(
            "SELECT id,code,name FROM industries WHERE code=?",
            { resultSet, _ ->
                TargetFixture(
                    target = IndustryReferenceTarget(resultSet.getLong("id"), resultSet.getString("code"), resultSet.getString("name")),
                )
            },
            code,
        ) ?: error("industry fixture missing")

    private fun officialMapping(sourceName: String): TargetFixture =
        jdbc.queryForObject(
            """
            SELECT mapping.id AS mapping_id,mapping.display_subcategory_name,industry.id,industry.code,industry.name
            FROM industry_reference_mappings mapping
            JOIN industries industry ON industry.id=mapping.target_industry_id
            WHERE mapping.source_system='COMMON' AND mapping.normalized_source_name=?
              AND mapping.mapping_kind='OFFICIAL_SUCCESSOR' AND mapping.is_active=TRUE AND mapping.deleted_at IS NULL
            LIMIT 1
            """.trimIndent(),
            { resultSet, _ ->
                TargetFixture(
                    target = IndustryReferenceTarget(resultSet.getLong("id"), resultSet.getString("code"), resultSet.getString("name")),
                    mappingId = resultSet.getLong("mapping_id"),
                    displaySubcategoryName = resultSet.getString("display_subcategory_name"),
                )
            },
            sourceName,
        ) ?: error("official mapping fixture missing")

    private fun replacement(
        number: String,
        sourceIndex: Int,
        vararg limits: BidNoticeConstructionCapabilityLimit,
    ) = BidNoticeConstructionCapabilityLimitReplacement(BidNoticeSourceKey(number, "00"), sourceIndex, limits.toList())

    private fun limit(
        group: Int,
        sequence: Int,
        name: String,
        code: String,
        amount: BigDecimal,
        fixture: TargetFixture,
    ) = BidNoticeConstructionCapabilityLimit(
        groupNo = group,
        sequenceNo = sequence,
        rawEntry = "[$group^$name^$code^$amount]",
        rawIndustryName = name,
        rawIndustryCode = code,
        requiredAmountKrw = amount,
        mappingStatus =
            if (fixture.mappingId == null) {
                BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE
            } else {
                BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR
            },
        matchedIndustry = fixture.target,
        industryReferenceMappingId = fixture.mappingId,
    )

    private data class TargetFixture(
        val target: IndustryReferenceTarget,
        val mappingId: Long? = null,
        val displaySubcategoryName: String? = null,
    )
}
