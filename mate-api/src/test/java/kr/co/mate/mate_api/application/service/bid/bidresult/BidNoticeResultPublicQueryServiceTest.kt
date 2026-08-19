package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeResultPublicQueryServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-08-12T00:00:00Z"), ZoneId.of("Asia/Seoul"))

    @Test
    fun `결과가 없으면 공고 단위 미공개 상태와 재조회 정보를 반환한다`() {
        val recheck =
            BidNoticeResultSectionReadModel.Recheck(
                BidNoticeResultRecheckPhase.OPENING_RESULT,
                BidNoticeResultRecheckStatus.ACTIVE,
                time(),
            )
        val service = service(section = BidNoticeResultSectionReadModel(1, time(), recheck, emptyList(), successfulFacts()))

        val result = service.get(BidNoticeResultPublicQuery(1))

        assertThat(result.noticeLevelState?.resultStatus).isEqualTo(BidNoticeResultStatus.NOT_PUBLISHED)
        assertThat(result.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_PUBLISHED)
        assertThat(
            result.noticeLevelState
                ?.plannedOpenAt
                ?.offset
                ?.totalSeconds,
        ).isEqualTo(9 * 3600)
        assertThat(result.results).isEmpty()
    }

    @Test
    fun `수집이 끝나지 않은 빈 section은 결과 미공개로 추측하지 않는다`() {
        val section =
            BidNoticeResultSectionReadModel(
                1,
                time(),
                null,
                emptyList(),
                BidNoticeSectionCollectionFacts(requestExists = true, sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSING),
            )

        val result = service(section = section).get(BidNoticeResultPublicQuery(1))

        assertThat(result.noticeLevelState).isNull()
        assertThat(result.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
    }

    @Test
    fun `결과가 있으면 공고 단위 상태를 섞지 않는다`() {
        val service = service(section = BidNoticeResultSectionReadModel(1, time(), null, listOf(summary()), successfulFacts()))

        val result = service.get(BidNoticeResultPublicQuery(1))

        assertThat(result.noticeLevelState).isNull()
        assertThat(result.results).hasSize(1)
    }

    @Test
    fun `결과와 공고 단위 재조회가 함께 있거나 분류번호가 중복이면 C006이다`() {
        val recheck =
            BidNoticeResultSectionReadModel.Recheck(
                BidNoticeResultRecheckPhase.OPENING_RESULT,
                BidNoticeResultRecheckStatus.ACTIVE,
                time(),
            )
        listOf(
            BidNoticeResultSectionReadModel(1, time(), recheck, listOf(summary()), successfulFacts()),
            BidNoticeResultSectionReadModel(1, time(), null, listOf(summary(10), summary(11)), successfulFacts()),
        ).forEach { section ->
            val exception = assertThrows<MateException> { service(section = section).get(BidNoticeResultPublicQuery(1)) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `참여업체 page는 selection resolver 없이 원래 condition과 page 경계를 보존한다`() {
        var catalogQueried = false
        val resolver =
            BidNoticeClassificationSelectionResolver {
                catalogQueried = true
                null
            }
        val port = FakePort(participants = participantPage(total = 101))
        val result =
            BidNoticeResultPublicQueryService(resolver, port, clock)
                .get(BidNoticeResultParticipantQuery(1, 10, 2, 50))

        assertThat(catalogQueried).isFalse()
        assertThat(port.condition).isEqualTo(BidNoticeResultParticipantPageCondition(1, 10, 100, 50))
        assertThat(result.totalPages).isEqualTo(3)
        assertThat(result.hasNext).isFalse()

        val empty = service(participants = participantPage(total = 0)).get(BidNoticeResultParticipantQuery(1, 10, 0, 50))
        assertThat(empty.totalPages).isZero()
        assertThat(empty.hasNext).isFalse()
    }

    @Test
    fun `참여업체 page와 size 및 offset overflow를 C001로 거부한다`() {
        val service = service(participants = participantPage(total = 0))
        listOf(
            BidNoticeResultParticipantQuery(1, 10, -1, 50),
            BidNoticeResultParticipantQuery(1, 10, 0, 0),
            BidNoticeResultParticipantQuery(1, 10, 0, 101),
            BidNoticeResultParticipantQuery(1, 10, Int.MAX_VALUE, 100),
        ).forEach { query ->
            val exception = assertThrows<MateException> { service.get(query) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    @Test
    fun `공고 또는 해당 공고의 결과가 없으면 C004이다`() {
        val service = service()

        assertThat(assertThrows<MateException> { service.get(BidNoticeResultPublicQuery(1)) }.errorCode)
            .isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(assertThrows<MateException> { service.get(BidNoticeResultParticipantQuery(1, 10, 0, 50)) }.errorCode)
            .isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    @Test
    fun `결과 section은 선두업체 낙찰 유찰 재입찰 재조회 필드를 application timezone으로 변환한다`() {
        val participant = BidNoticeResultSectionReadModel.Participant("1", "선두", "대표", time(), BigDecimal("99.1"), BigDecimal("1000"), "정상")
        val winner =
            BidNoticeResultSectionReadModel.Winner(
                "낙찰사",
                "1234567890",
                "대표",
                "주소",
                "02",
                BigDecimal("900"),
                BigDecimal("98.2"),
                LocalDate.parse("2026-08-12"),
            )
        val rebid = BidNoticeResultSectionReadModel.Rebid(9, "000", "재입찰", time(), time().plusHours(1))
        val recheck =
            BidNoticeResultSectionReadModel.Recheck(
                BidNoticeResultRecheckPhase.FINAL_AWARD,
                BidNoticeResultRecheckStatus.ACTIVE,
                time().plusHours(2),
            )
        val summary =
            BidNoticeResultSectionReadModel.ResultSummary(
                10,
                "1",
                "001",
                BidNoticeResultStatus.UNSUCCESSFUL,
                time(),
                time(),
                2,
                "개찰",
                participant,
                winner,
                "유찰",
                rebid,
                recheck,
            )

        val result =
            service(
                section = BidNoticeResultSectionReadModel(1, time(), null, listOf(summary), successfulFacts()),
            ).get(BidNoticeResultPublicQuery(1)).results.single()

        assertThat(result.openingFirstPlace?.companyName).isEqualTo("선두")
        assertThat(
            result.openingFirstPlace
                ?.bidAt
                ?.offset
                ?.totalSeconds,
        ).isEqualTo(9 * 3600)
        assertThat(result.winner?.businessNo).isEqualTo("1234567890")
        assertThat(result.failing?.reason).isEqualTo("유찰")
        assertThat(result.rebid?.previousBidResultId).isEqualTo(9)
        assertThat(
            result.rebid
                ?.openAt
                ?.offset
                ?.totalSeconds,
        ).isEqualTo(9 * 3600)
        assertThat(result.recheck?.phase).isEqualTo(BidNoticeResultRecheckPhase.FINAL_AWARD)
    }

    @Test
    fun `참여업체 응답은 필드를 매핑하고 다음 page 여부를 계산한다`() {
        val participant =
            BidNoticeResultParticipantPageReadModel.Participant(
                "2",
                "업체",
                "대표",
                time(),
                BigDecimal("98.1"),
                BigDecimal("1200"),
                "비고",
            )
        val page = BidNoticeResultParticipantPageReadModel(1, 10, "1", "001", listOf(participant), 101)

        val result = service(participants = page).get(BidNoticeResultParticipantQuery(1, 10, 0, 50))

        assertThat(result.participants.single().companyName).isEqualTo("업체")
        assertThat(
            result.participants
                .single()
                .bidAt
                ?.offset
                ?.totalSeconds,
        ).isEqualTo(9 * 3600)
        assertThat(result.totalPages).isEqualTo(3)
        assertThat(result.hasNext).isTrue()
    }

    @Test
    fun `잘못된 ID와 section 정렬 및 상태별 유찰 사유 불변식을 거부한다`() {
        val service = service(section = BidNoticeResultSectionReadModel(1, time(), null, listOf(summary()), successfulFacts()))
        listOf(
            { service.get(BidNoticeResultPublicQuery(0)) },
            { service.get(BidNoticeResultParticipantQuery(1, 0, 0, 10)) },
        ).forEach { call ->
            assertThat(assertThrows<MateException> { call() }.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }

        val unsorted = BidNoticeResultSectionReadModel(1, time(), null, listOf(summary(11, "2"), summary(10, "1")), successfulFacts())
        assertThat(
            assertThrows<MateException> {
                service(section = unsorted, bidType = BidType.GOODS).get(BidNoticeResultPublicQuery(1))
            }.errorCode,
        ).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)

        val invalidReason = summary().copy(failingReason = "있으면 안 됨")
        assertThat(
            assertThrows<MateException> {
                service(
                    section = BidNoticeResultSectionReadModel(1, time(), null, listOf(invalidReason), successfulFacts()),
                ).get(BidNoticeResultPublicQuery(1))
            }.errorCode,
        ).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `참여업체 전체 page 수가 Int 범위를 넘으면 C006이다`() {
        val huge = participantPage(Int.MAX_VALUE.toLong() + 2L)

        val exception = assertThrows<MateException> { service(participants = huge).get(BidNoticeResultParticipantQuery(1, 10, 0, 1)) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `알려진 선택 분류에 결과가 없어도 다른 분류 결과를 notice 미공개 상태로 축약하지 않는다`() {
        val section =
            BidNoticeResultSectionReadModel(
                bidNoticeId = 1L,
                noticePlannedOpenAt = time(),
                noticeRecheck = null,
                results = emptyList(),
                collectionFacts = successfulFacts(),
                hasAnyNoticeResults = true,
            )
        val port = FakePort(section)
        val catalog =
            BidNoticeClassificationCatalogReadModel(
                1L,
                BidType.GOODS,
                listOf(BidNoticeClassificationCatalogReadModel.Item("2", time())),
            )
        val service =
            BidNoticeResultPublicQueryService(
                BidNoticeClassificationSelectionResolver { catalog },
                port,
                clock,
            )

        val result = service.get(BidNoticeResultPublicQuery(1L, "2"))

        assertThat(port.sectionCondition).isEqualTo(BidNoticeResultSectionCondition(1L, BidType.GOODS, "2"))
        assertThat(result.results).isEmpty()
        assertThat(result.noticeLevelState).isNull()
    }

    private fun service(
        section: BidNoticeResultSectionReadModel? = null,
        participants: BidNoticeResultParticipantPageReadModel? = null,
        bidType: BidType = BidType.CONSTRUCTION,
    ) = BidNoticeResultPublicQueryService(selectionResolver(bidType), FakePort(section, participants), clock)

    private fun selectionResolver(bidType: BidType = BidType.CONSTRUCTION) =
        BidNoticeClassificationSelectionResolver { bidNoticeId ->
            BidNoticeClassificationCatalogReadModel(bidNoticeId, bidType, emptyList())
        }

    private fun successfulFacts() =
        BidNoticeSectionCollectionFacts(
            requestExists = true,
            sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            currentAttemptMatchesContent = true,
            lastSuccessfulAt = time(),
        )

    private fun summary(
        id: Long = 10,
        classification: String = "1",
    ) = BidNoticeResultSectionReadModel.ResultSummary(
        id,
        classification,
        "001",
        BidNoticeResultStatus.OPENED,
        time(),
        time(),
        0,
        null,
        null,
        null,
        null,
        null,
        null,
    )

    private fun participantPage(total: Long) = BidNoticeResultParticipantPageReadModel(1, 10, "1", "001", emptyList(), total)

    private fun time() = OffsetDateTime.parse("2026-08-12T00:00:00Z")

    private class FakePort(
        private val section: BidNoticeResultSectionReadModel? = null,
        private val participants: BidNoticeResultParticipantPageReadModel? = null,
    ) : BidNoticeResultPublicQueryPort {
        var condition: BidNoticeResultParticipantPageCondition? = null
        var sectionCondition: BidNoticeResultSectionCondition? = null

        override fun findSection(condition: BidNoticeResultSectionCondition): BidNoticeResultSectionReadModel? {
            sectionCondition = condition
            return section
        }

        override fun findParticipants(condition: BidNoticeResultParticipantPageCondition): BidNoticeResultParticipantPageReadModel? {
            this.condition = condition
            return participants
        }
    }
}
