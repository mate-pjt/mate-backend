package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentRejectCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReprocessStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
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
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeAValueComponentReviewIntegrationTest {
    @Autowired
    private lateinit var reviewService: BidNoticeAValueComponentReviewService

    @Autowired
    private lateinit var reprocessService: BidNoticeAValueComponentReprocessService

    @Autowired
    private lateinit var reviewPort: BidNoticeAValueComponentReviewPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    @DisplayName("공식 seed의 새 버전 승인은 이전 기간 종료와 재처리 요청 생성을 원자적으로 확정한다")
    fun approve_newSeedVersion_closesPreviousAndCompletesEmptyReprocess() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_value_component_definitions (
                component_code,
                source_amount_field,
                component_name,
                review_status,
                inclusion_mode,
                official_source,
                approved_by,
                approved_at
            )
            VALUES (?, ?, ?, 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', ?, 'SYSTEM_SEED', ?)
            """.trimIndent(),
            "CUSTOM_SEED_COST",
            "oldCustomSeedCost",
            "공식 seed 비용",
            "조달청 공식 명세",
            EFFECTIVE_FROM.minusYears(1),
        )
        val definitionId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_a_value_component_definitions (
                    source_amount_field,
                    review_status,
                    first_seen_at
                )
                VALUES (?, 'NEEDS_REVIEW', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "newCustomSeedCost",
                EFFECTIVE_FROM.minusDays(1),
            )!!

        val approved =
            reviewService.approve(
                BidNoticeAValueComponentApproveCommand(
                    definitionId = definitionId,
                    componentCode = "CUSTOM_SEED_COST",
                    componentName = "공식 seed 비용",
                    inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
                    sourceFlagField = null,
                    effectiveFrom = EFFECTIVE_FROM,
                    effectiveTo = null,
                    officialSource = "조달청 공식 명세",
                    officialVersion = "2099-01",
                    approvedBy = "mate-admin",
                ),
            )

        assertThat(approved.reviewStatus).isEqualTo(BidNoticeAValueComponentReviewStatus.APPROVED)
        assertThat(approved.reprocessRequestId).isNotNull()
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT effective_to
                FROM bid_notice_a_value_component_definitions
                WHERE component_code = 'CUSTOM_SEED_COST'
                  AND approved_by = 'SYSTEM_SEED'
                """.trimIndent(),
                OffsetDateTime::class.java,
            ),
        ).isEqualTo(EFFECTIVE_FROM)

        assertThat(reprocessService.processNext()).isTrue()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM bid_notice_a_value_component_reprocess_requests WHERE id = ?",
                String::class.java,
                approved.reprocessRequestId,
            ),
        ).isEqualTo(BidNoticeAValueComponentReprocessStatus.COMPLETED.name)
    }

    @Test
    @DisplayName("사람이 승인한 이전 정의에 재처리 요청이 없으면 새 버전 승인을 C006으로 중단한다")
    fun approve_previousHumanDefinitionWithoutReprocessRequest_failsConsistencyCheck() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_value_component_definitions (
                component_code,
                source_amount_field,
                component_name,
                review_status,
                inclusion_mode,
                effective_from,
                official_source,
                approved_by,
                approved_at
            )
            VALUES (?, ?, ?, 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', ?, ?, ?, ?)
            """.trimIndent(),
            "CUSTOM_REVIEW_COST",
            "oldCustomReviewCost",
            "기존 검토 비용",
            EFFECTIVE_FROM.minusYears(1),
            "조달청 공식 명세",
            "mate-admin",
            EFFECTIVE_FROM.minusYears(1),
        )
        val candidateId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_a_value_component_definitions (
                    source_amount_field,
                    review_status,
                    first_seen_at
                )
                VALUES (?, 'NEEDS_REVIEW', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "newCustomReviewCost",
                EFFECTIVE_FROM.minusDays(1),
            )!!

        assertThatThrownBy {
            reviewService.approve(
                BidNoticeAValueComponentApproveCommand(
                    definitionId = candidateId,
                    componentCode = "CUSTOM_REVIEW_COST",
                    componentName = "신규 검토 비용",
                    inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
                    sourceFlagField = null,
                    effectiveFrom = EFFECTIVE_FROM,
                    effectiveTo = null,
                    officialSource = "조달청 공식 명세",
                    officialVersion = "2099-01",
                    approvedBy = "mate-admin",
                ),
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    @DisplayName("같은 승인은 멱등 반환하고 내용이 다른 재승인은 기존 정의를 유지한 채 충돌로 거부한다")
    fun approve_replayedCommand_isIdempotentButDifferentCommandConflicts() {
        val definitionId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_a_value_component_definitions (
                    source_amount_field,
                    review_status,
                    first_seen_at
                )
                VALUES (?, 'NEEDS_REVIEW', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "replayedApprovalCost",
                EFFECTIVE_FROM.minusDays(1),
            )!!
        val command =
            BidNoticeAValueComponentApproveCommand(
                definitionId = definitionId,
                componentCode = "REPLAYED_APPROVAL_COST",
                componentName = "재승인 검증 비용",
                inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
                sourceFlagField = null,
                effectiveFrom = EFFECTIVE_FROM,
                effectiveTo = EFFECTIVE_FROM.plusMonths(6),
                officialSource = "조달청 공식 명세",
                officialVersion = "2099-01",
                approvedBy = "mate-admin",
            )

        val first = reviewService.approve(command)
        val duplicate = reviewService.approve(command)

        assertThat(first.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.reprocessRequestId).isEqualTo(first.reprocessRequestId)
        assertThat(duplicate.effectiveTo).isEqualTo(EFFECTIVE_FROM.plusMonths(6))
        assertThatThrownBy {
            reviewService.approve(command.copy(componentName = "다른 비용명"))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        }
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT component_name FROM bid_notice_a_value_component_definitions WHERE id = ?",
                String::class.java,
                definitionId,
            ),
        ).isEqualTo("재승인 검증 비용")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_a_value_component_reprocess_requests WHERE component_definition_id = ?",
                Int::class.java,
                definitionId,
            ),
        ).isOne()
    }

    @Test
    @DisplayName("검토 대기 후보는 조회 결과로 매핑되고 거절을 반복하면 멱등 결과를 반환한다")
    fun reviewTarget_rejectTwice_returnsCandidateThenIdempotentRejection() {
        val definitionId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_a_value_component_definitions (
                    source_amount_field,
                    review_status,
                    first_seen_at
                )
                VALUES (?, 'NEEDS_REVIEW', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "rejectedFutureCost",
                EFFECTIVE_FROM.minusDays(1),
            )!!

        val candidate = reviewService.getReviewTargets(500).single { it.definitionId == definitionId }
        val first = reviewService.reject(BidNoticeAValueComponentRejectCommand(definitionId))
        val duplicate = reviewService.reject(BidNoticeAValueComponentRejectCommand(definitionId))

        assertThat(candidate.reviewStatus).isEqualTo(BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW)
        assertThat(first.reviewStatus).isEqualTo(BidNoticeAValueComponentReviewStatus.REJECTED)
        assertThat(first.duplicate).isFalse()
        assertThat(duplicate.reviewStatus).isEqualTo(BidNoticeAValueComponentReviewStatus.REJECTED)
        assertThat(duplicate.duplicate).isTrue()
    }

    @Test
    @DisplayName("재처리 일시 실패가 한도를 소진하면 실패로 닫히고 retry 뒤 영구 실패를 다시 기록한다")
    fun reprocessFailure_exhaustsRetriesThenRetriesAndRecordsPermanentFailure() {
        val requestId = insertApprovedDefinitionAndPendingRequest()
        val firstClaim = requireNotNull(reviewPort.claimNextBatch(EFFECTIVE_FROM))

        reviewPort.recordTransientFailure(
            requestId = requestId,
            previousFailureCount = 4,
            failedAt = EFFECTIVE_FROM.plusMinutes(1),
            errorCode = "DATABASE_ERROR",
            errorMessage = "일시 오류",
        )

        assertThat(findRequestStatus(requestId)).isEqualTo(BidNoticeAValueComponentReprocessStatus.FAILED.name)
        assertThat(findRequestErrorCode(requestId)).isEqualTo("RETRY_EXHAUSTED")
        val retried = reviewPort.retry(requestId, EFFECTIVE_FROM.plusMinutes(2))
        assertThat(retried.status).isEqualTo(BidNoticeAValueComponentReprocessStatus.PENDING)
        assertThat(retried.duplicate).isFalse()

        val secondClaim = requireNotNull(reviewPort.claimNextBatch(EFFECTIVE_FROM.plusMinutes(3)))
        assertThat(secondClaim.requestId).isEqualTo(firstClaim.requestId)
        reviewPort.recordPermanentFailure(
            requestId = requestId,
            failedAt = EFFECTIVE_FROM.plusMinutes(4),
            errorCode = "INVALID_PAYLOAD",
            errorMessage = "영구 오류",
        )

        assertThat(findRequestStatus(requestId)).isEqualTo(BidNoticeAValueComponentReprocessStatus.FAILED.name)
        assertThat(findRequestErrorCode(requestId)).isEqualTo("INVALID_PAYLOAD")
    }

    private fun insertApprovedDefinitionAndPendingRequest(): Long {
        val definitionId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_a_value_component_definitions (
                    component_code,
                    source_amount_field,
                    component_name,
                    review_status,
                    inclusion_mode,
                    effective_from,
                    official_source,
                    approved_by,
                    approved_at
                )
                VALUES (?, ?, ?, 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "RETRY_TEST_COST",
                "retryTestCost",
                "재처리 실패 테스트 비용",
                EFFECTIVE_FROM.minusDays(1),
                "조달청 공식 명세",
                "test",
                EFFECTIVE_FROM.minusDays(1),
            )!!
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_a_value_component_reprocess_requests (
                component_definition_id,
                reprocess_from_at,
                status
            )
            VALUES (?, ?, 'PENDING')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            definitionId,
            EFFECTIVE_FROM.minusDays(1),
        )!!
    }

    private fun findRequestStatus(requestId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM bid_notice_a_value_component_reprocess_requests WHERE id = ?",
            String::class.java,
            requestId,
        )

    private fun findRequestErrorCode(requestId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT error_code FROM bid_notice_a_value_component_reprocess_requests WHERE id = ?",
            String::class.java,
            requestId,
        )

    private companion object {
        private val EFFECTIVE_FROM = OffsetDateTime.parse("2099-01-01T00:00:00+09:00")
    }
}
