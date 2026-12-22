package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidateQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.SoftAssertions.assertSoftly
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class MatchedBidEmailFilterParityIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var candidates: MatchedBidEmailCandidatePersistenceAdapter

    @Autowired private lateinit var publicRows: PublicBidNoticeListRowQueryPort
    private val now = Instant.parse("2026-09-06T00:00:00Z")
    private val ids = linkedSetOf<Long>()

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE bid_notices RESTART IDENTITY CASCADE")
        ids.clear()
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    fun find_classificationBaseAmount_boundariesAndNullAreIndependentOfNoticeEstimate(type: BidType) {
        val id = notice(type, estimate = 999)
        base(id, type, listOf(99, 100, 200, 201))
        jdbc.update(
            "INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status) VALUES (?,'5','000','NOT_PUBLISHED')",
            id,
        )
        assertParity(
            PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 100, amountMax = 200),
            setOf(Triple(id, "2", 100L), Triple(id, "3", 200L)),
        )
        assertParity(
            PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.ESTIMATED_PRICE, amountMin = 999, amountMax = 999),
            setOf(Triple(id, "1", 99L), Triple(id, "2", 100L), Triple(id, "3", 200L), Triple(id, "4", 201L), Triple(id, "5", null)),
        )
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    fun find_decimalBaseAmount_comparesFractionAtIntegerBoundariesAndKeepsValue(type: BidType) {
        val id = notice(type)
        base(id, type, listOf("99.9999", "100.0001", "199.9999", "200.0001").map(::BigDecimal))
        assertDecimalParity(
            PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 100, amountMax = 200),
            setOf(Triple(id, "2", "100.0001"), Triple(id, "3", "199.9999")),
        )
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["CONSTRUCTION", "GOODS", "SERVICE"])
    fun find_officialZeroAndMissingAmount_preservesDistinctValues(type: BidType) {
        val zero = notice(type)
        val missing = notice(type)
        base(zero, type, listOf(0))
        val classification = if (type == BidType.CONSTRUCTION) null else "1"
        assertParity(PersonalBidNoticeFilter.empty(), setOf(Triple(zero, classification, 0L), Triple(missing, null, null)))
        assertParity(
            PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 0, amountMax = 0),
            setOf(Triple(zero, classification, 0L)),
        )
    }

    @Test
    fun find_constructionBaseAmountAndMissingValue_neverFallbackToEstimate() {
        val matching = notice(estimate = 999)
        base(matching, BidType.CONSTRUCTION, listOf(100))
        notice(estimate = 100)
        assertParity(
            PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 100, amountMax = 100),
            setOf(Triple(matching, null, 100L)),
        )
    }

    @ParameterizedTest
    @EnumSource(PersonalBidNoticeDateType::class)
    fun find_personalDateField_usesInclusiveKstDayAndNotSourcePublication(type: PersonalBidNoticeDateType) {
        val field =
            when (type) {
                PersonalBidNoticeDateType.BID_BEGIN -> "bid_begin_date"
                PersonalBidNoticeDateType.PARTICIPATION_DEADLINE -> "bid_qualification_registration_deadline_at"
                PersonalBidNoticeDateType.BID_CLOSE -> "bid_end_date"
            }
        val start = Instant.parse("2026-09-06T15:00:00Z")
        val before = notice()
        val lower = notice()
        val upper = notice()
        val after = notice()
        val missing = notice()
        listOf(
            before to start.minusNanos(1000),
            lower to start,
            upper to start.plusSeconds(86400).minusNanos(1000),
            after to start.plusSeconds(86400),
        ).forEach { (id, value) ->
            jdbc.update("UPDATE bid_notices SET $field=? WHERE id=?", value.atOffset(ZoneOffset.UTC), id)
        }
        jdbc.update("UPDATE bid_notices SET $field=NULL WHERE id=?", missing)
        assertParity(
            PersonalBidNoticeFilter(dateType = type, dateFrom = LocalDate.parse("2026-09-07"), dateTo = LocalDate.parse("2026-09-07")),
            setOf(Triple(lower, null, null), Triple(upper, null, null)),
        )
    }

    @Test
    fun find_regionRestriction_includesUnrestrictedButNotUnknownOrOtherRegion() {
        val selected = region("MAT178-A")
        val other = region("MAT178-B")
        val match = notice()
        val wrong = notice()
        val unrestricted = notice()
        notice()
        regionPublication(match, selected)
        regionPublication(wrong, other)
        regionPublication(unrestricted, null)
        assertParity(
            PersonalBidNoticeFilter(regionCodes = setOf("MAT178-A")),
            setOf(Triple(match, null, null), Triple(unrestricted, null, null)),
        )
        assertParity(PersonalBidNoticeFilter(regionCodes = setOf("MAT178-A"), regionOnly = true), setOf(Triple(match, null, null)))
        assertParity(PersonalBidNoticeFilter(regionCodes = setOf("missing")), emptySet())
    }

    @Test
    fun find_finalIndustry_includesPublishedCodeAndNoRestrictionButNotUnknown() {
        val match = notice()
        val wrong = notice()
        val unrestricted = notice()
        notice()
        industryPublication(match, "MAT178-A")
        industryPublication(wrong, "MAT178-B")
        industryPublication(unrestricted, null)
        assertParity(
            PersonalBidNoticeFilter(industryCodes = setOf("MAT178-A")),
            setOf(Triple(match, null, null), Triple(unrestricted, null, null)),
        )
    }

    @Test
    fun find_contractAndJointCondition_applyTogetherWithBidType() {
        val required = notice()
        val available = notice()
        val none = notice()
        val service = notice(BidType.SERVICE)
        jdbc.update("UPDATE bid_notices SET contract_method='GENERAL'")
        jdbc.update("UPDATE bid_notices SET contract_method='PRIVATE' WHERE id=?", none)
        jdbc.update(
            "UPDATE bid_notices SET regional_mandatory_joint_contract_rule='APPLICABLE',joint_supply_method_code='1' WHERE id=?",
            required,
        )
        jdbc.update("UPDATE bid_notices SET joint_supply_method_code='1' WHERE id IN (?,?)", available, service)
        val filter = PersonalBidNoticeFilter(bidTypes = setOf(BidType.CONSTRUCTION), contractMethods = setOf(ContractMethod.GENERAL))
        assertParity(filter.copy(jointContract = PersonalBidNoticeJointContract.REQUIRED), setOf(Triple(required, null, null)))
        assertParity(filter.copy(jointContract = PersonalBidNoticeJointContract.AVAILABLE), setOf(Triple(available, null, null)))
    }

    @Test
    fun find_unpublishedDeletedCancelledAndClosed_neverLeakThroughEmptyFilter() {
        val visible = notice(BidType.GOODS)
        val hidden = notice()
        val deleted = notice()
        val cancelled = notice()
        val closed = notice()
        jdbc.update("DELETE FROM bid_notice_user_publications WHERE bid_notice_id=?", hidden)
        jdbc.update("UPDATE bid_notices SET deleted_at=now() WHERE id=?", deleted)
        jdbc.update("UPDATE bid_notices SET status='CANCELLED' WHERE id=?", cancelled)
        jdbc.update("UPDATE bid_notices SET bid_end_date=? WHERE id=?", now.atOffset(ZoneOffset.UTC), closed)
        assertParity(PersonalBidNoticeFilter.empty(), setOf(Triple(visible, null, null)))
    }

    /** 동일 SQL 결과끼리만 비교하지 않고 각 시나리오가 지정한 ID/분류/금액도 양쪽에 강제한다. */
    private fun assertParity(
        filter: PersonalBidNoticeFilter,
        expected: Set<Triple<Long, String?, Long?>>,
    ) = assertDecimalParity(filter, expected.map { Triple(it.first, it.second, it.third?.toString()) }.toSet())

    /** 금액은 소수 부분을 잃지 않도록 끝자리 0을 뺀 문자열로 비교한다. */
    private fun assertDecimalParity(
        filter: PersonalBidNoticeFilter,
        expected: Set<Triple<Long, String?, String?>>,
    ) {
        val email =
            candidates
                .find(MatchedBidEmailCandidateQuery(ids, filter, now))
                .flatMap { card -> card.classifications.map { Triple(card.bidNoticeId, it.bidClsfcNo, it.baseAmount.plain()) } }
        val query =
            PublicBidNoticeListRowPageQuery(
                BidNoticePageQuery(
                    null,
                    filter.bidTypes,
                    emptySet(),
                    emptySet(),
                    filter.regionCodes,
                    filter.industryCodes,
                    filter.contractMethods,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    100,
                    BidNoticeListSort.BID_CLOSE_ASC,
                    now.atOffset(ZoneOffset.UTC),
                ),
                BidNoticeListView.ALL,
                filter.dateType,
                filter.dateFrom,
                filter.dateTo,
                filter.amountType,
                filter.amountMin,
                filter.amountMax,
                filter.regionOnly,
                filter.jointContract,
            )
        val page = publicRows.findPage(query)
        val public = page.items.map { Triple(it.notice.id, it.bidClsfcNo, it.baseAmount.plain()) }
        assertSoftly { softly ->
            softly.assertThat(email).describedAs("email ID/classification/amount").containsExactlyInAnyOrderElementsOf(expected)
            softly.assertThat(public).describedAs("public ID/classification/amount").containsExactlyInAnyOrderElementsOf(expected)
            // API의 마감일 정렬과 이메일 카드 정렬 사이에는 순서 동일 계약이 없다.
            softly.assertThat(email).doesNotHaveDuplicates().hasSize(expected.size)
            softly.assertThat(public).doesNotHaveDuplicates().hasSize(expected.size)
            softly.assertThat(page.totalElements).isEqualTo(expected.size.toLong())
        }
    }

    private fun BigDecimal?.plain(): String? = this?.stripTrailingZeros()?.toPlainString()

    private fun notice(
        type: BidType = BidType.CONSTRUCTION,
        estimate: Long? = null,
    ): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,estimated_price,bid_end_date,notice_published_at) VALUES (?,'0','같은 제목',?,'NORMAL',?,?,'2020-01-01T00:00:00Z') RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString().take(20),
                type.name,
                estimate,
                now.plusSeconds(864000).atOffset(ZoneOffset.UTC),
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at,first_available_at) VALUES (?,?,?)",
            id,
            now.minusSeconds(60).atOffset(ZoneOffset.UTC),
            now.minusSeconds(60).atOffset(ZoneOffset.UTC),
        )
        jdbc.update("INSERT INTO bid_notice_base_amount_collection_states(bid_notice_id,publication_status) VALUES (?,'UNCHECKED')", id)
        jdbc.update(
            "INSERT INTO bid_notice_a_values(bid_notice_id,acquisition_status,is_applicable,calculation_status) VALUES (?,'APPLICABILITY_UNKNOWN',NULL,'NOT_REQUESTED')",
            id,
        )
        ids.add(id)
        return id
    }

    private fun run(operation: String): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at) VALUES (?,'MANUAL_REPAIR',now(),now(),'RUNNING',now()) RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString(),
            )!!
        jdbc.update("INSERT INTO nara_collection_run_operations(collection_run_id,operation,status) VALUES (?,?,'PENDING')", id, operation)
        return id
    }

    private fun job(
        run: Long,
        operation: String,
        key: String,
        type: BidType? = null,
    ): Long =
        jdbc.queryForObject(
            "INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,collection_run_id,collection_operation,business_type,status,item_count,succeeded_item_count,failed_item_count,excluded_item_count) VALUES (?,?,?,?,?,'PROCESSED',1,1,0,0) RETURNING id",
            Long::class.java,
            operation,
            key,
            run,
            operation,
            type?.name,
        )!!

    private fun base(
        id: Long,
        type: BidType,
        amounts: List<Number>,
    ) {
        jdbc.update("UPDATE bid_notice_base_amount_collection_states SET publication_status='PUBLISHED' WHERE bid_notice_id=?", id)
        val run = run("BASE_AMOUNT")
        val key = UUID.randomUUID().toString()
        val job = job(run, "BASE_AMOUNT", key, type)
        val payload =
            jdbc.queryForObject(
                "INSERT INTO bid_notice_base_amount_source_payloads(processing_job_id,collection_run_id,collection_operation,source_operation,business_type,request_scope,request_key,request_params,target_bid_notice_id,requested_bid_ntce_no,requested_bid_ntce_ord,item_count,payload_json,fetched_at) SELECT ?,?,'BASE_AMOUNT','BASE_AMOUNT',?,'BID_NOTICE',?,'{}',id,bid_ntce_no,bid_ntce_ord,?,'{}',now() FROM bid_notices WHERE id=? RETURNING id",
                Long::class.java,
                job,
                run,
                type.name,
                key,
                amounts.size,
                id,
            )!!
        amounts.forEachIndexed { index, amount ->
            jdbc.update(
                "INSERT INTO bid_notice_base_amounts(bid_notice_id,scope,bid_classification_no,base_amount,source_input_at,source_payload_id) VALUES (?,?,?,?,now(),?)",
                id,
                if (type ==
                    BidType.CONSTRUCTION
                ) {
                    "NOTICE"
                } else {
                    "CLASSIFICATION"
                },
                if (type ==
                    BidType.CONSTRUCTION
                ) {
                    null
                } else {
                    (index + 1).toString()
                },
                amount,
                payload,
            )
        }
    }

    private fun region(code: String): Long =
        jdbc.queryForObject(
            "INSERT INTO regions(code,name,depth,full_name) VALUES (?,'격리 지역',1,?) RETURNING id",
            Long::class.java,
            code,
            code,
        )!!

    private fun regionPublication(
        id: Long,
        region: Long?,
    ) {
        val run = run("PARTICIPATION_REGION")
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_publications(bid_notice_id,outcome,collection_run_id,published_at) VALUES (?,?,?,now())",
            id,
            if (region == null) "NO_ROWS" else "HAS_ROWS",
            run,
        )
        if (region == null) return
        val key = UUID.randomUUID().toString()
        val payload =
            jdbc.queryForObject(
                "INSERT INTO bid_notice_participation_region_source_payloads(processing_job_id,source,operation,request_key,request_params,payload_json,fetched_at,item_count,collection_run_id,collection_operation,request_scope) VALUES (?,'NARA','test',?,'{\"pageNo\":1}','{}',now(),1,?,'PARTICIPATION_REGION','WINDOW') RETURNING id",
                Long::class.java,
                job(run, "PARTICIPATION_REGION", key),
                key,
                run,
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_current_items(bid_notice_id,region_id,source_payload_id,raw_region_name,normalized_region_name,mapping_status,display_order) VALUES (?,?,?,'격리 지역','격리 지역','MATCHED_EXACT',1)",
            id,
            region,
            payload,
        )
    }

    private fun industryPublication(
        id: Long,
        code: String?,
    ) {
        val run = run("LICENSE_LIMIT")
        if (code == null) {
            jdbc.update(
                "INSERT INTO bid_notice_license_limit_publications(bid_notice_id,outcome,collection_run_id,published_at) VALUES (?,'NO_ROWS',?,now())",
                id,
                run,
            )
            return
        }
        val key = UUID.randomUUID().toString()
        val payload =
            jdbc.queryForObject(
                "INSERT INTO bid_notice_license_limit_source_payloads(processing_job_id,source,operation,request_key,request_params,payload_json,fetched_at,item_count,raw_bid_ntce_no,raw_bid_ntce_ord,request_scope,collection_run_id,collection_operation) SELECT ?,'NARA','test',?,'{}','{}',now(),1,bid_ntce_no,bid_ntce_ord,'BID_NOTICE',?,'LICENSE_LIMIT' FROM bid_notices WHERE id=? RETURNING id",
                Long::class.java,
                job(run, "LICENSE_LIMIT", key),
                key,
                run,
                id,
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_license_limit_publications(bid_notice_id,outcome,collection_run_id,source_payload_id,published_at) VALUES (?,'HAS_ROWS',?,?,now())",
            id,
            run,
            payload,
        )
        jdbc.update(
            "INSERT INTO bid_notice_license_limit_current_industries(bid_notice_id,industry_key,industry_code,industry_name,mapped_to_master,reference_status,from_notice_api,from_industry_master,display_order) VALUES (?,?,?,'격리 업종',false,'UNMAPPED',true,false,1)",
            id,
            "CODE:$code",
            code,
        )
    }
}
