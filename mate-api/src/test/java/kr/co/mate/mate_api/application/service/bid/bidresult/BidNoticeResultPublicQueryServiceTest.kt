package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultPublicQuery
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionScope
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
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
    fun `section condition은 full canonical catalog를 immutable snapshot으로 보존한다`() {
        val source = mutableListOf("1", "2")
        val condition =
            BidNoticeResultSectionCondition(
                1L,
                BidType.GOODS,
                source,
                BidNoticeResultSectionScope.ALL_CLASSIFICATIONS,
            )

        source += "3"

        assertThat(condition.canonicalBidClassificationNos).containsExactly("1", "2")
        assertThat(condition.hashCode()).isEqualTo(
            BidNoticeResultSectionCondition(
                1L,
                BidType.GOODS,
                listOf("1", "2"),
                BidNoticeResultSectionScope.ALL_CLASSIFICATIONS,
            ).hashCode(),
        )
        assertThrows<UnsupportedOperationException> {
            (condition.canonicalBidClassificationNos as MutableList).add("4")
        }
    }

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
            BidNoticeClassificationSelectionResolver(
                BidNoticeClassificationCatalogQueryPort {
                    catalogQueried = true
                    null
                },
                publicationGuard(),
            )
        val port = FakePort(participants = participantPage(total = 101))
        val result =
            BidNoticeResultPublicQueryService(resolver, port, clock, publicationGuard())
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
    fun `미공개 공고의 section과 참여업체는 결과 persistence보다 먼저 C003이다`() {
        val sectionPort = FakePort(section = BidNoticeResultSectionReadModel(1, time(), null, emptyList(), successfulFacts()))
        val participantPort = FakePort(participants = participantPage(total = 1))
        val guard = publicationGuard(published = false)
        val resolver =
            BidNoticeClassificationSelectionResolver(
                BidNoticeClassificationCatalogQueryPort { bidNoticeId ->
                    BidNoticeClassificationCatalogReadModel(bidNoticeId, BidType.CONSTRUCTION, emptyList())
                },
                guard,
            )
        val sectionService = BidNoticeResultPublicQueryService(resolver, sectionPort, clock, guard)
        val participantService = BidNoticeResultPublicQueryService(resolver, participantPort, clock, guard)

        assertThat(
            assertThrows<MateException> {
                sectionService.get(BidNoticeResultPublicQuery(1))
            }.errorCode,
        ).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(
            assertThrows<MateException> {
                participantService.get(BidNoticeResultParticipantQuery(1, 10, 0, 20))
            }.errorCode,
        ).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(sectionPort.sectionCondition).isNull()
        assertThat(participantPort.condition).isNull()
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
        val participant =
            BidNoticeResultSectionReadModel.Participant("1", "선두", "대표", time(), BigDecimal("99.1"), BigDecimal("1000"), "정상", null)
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
    fun `낙찰자가 개찰 1순위와 다를 때 불일치 결과를 유지한다`() {
        val awarded =
            summary().copy(
                resultStatus = BidNoticeResultStatus.AWARDED,
                openingFirstPlace = BidNoticeResultSectionReadModel.Participant("1", "선두", null, null, null, null, null, false),
                winner = BidNoticeResultSectionReadModel.Winner("낙찰사", "1234567890", null, null, null, null, null, null),
            )
        val section = BidNoticeResultSectionReadModel(1, time(), null, listOf(awarded), successfulFacts())

        val result = service(section).get(BidNoticeResultPublicQuery(1)).results.single()

        assertThat(result.openingFirstPlace?.isWinner).isFalse()
    }

    @Test
    fun `함께 낙찰된 나머지 업체도 결과에 옮긴다`() {
        val other = BidNoticeResultSectionReadModel.Winner("함께 낙찰된 업체", "2345678901", null, null, null, null, null, null)
        val awarded =
            summary().copy(
                resultStatus = BidNoticeResultStatus.AWARDED,
                winner =
                    BidNoticeResultSectionReadModel
                        .Winner("낙찰사", "1234567890", null, null, null, null, null, null, listOf(other)),
            )
        val section = BidNoticeResultSectionReadModel(1, time(), null, listOf(awarded), successfulFacts())

        val result = service(section).get(BidNoticeResultPublicQuery(1)).results.single()

        assertThat(result.winner?.otherWinners?.map { it.companyName to it.businessNo })
            .containsExactly("함께 낙찰된 업체" to "2345678901")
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
    fun `참여업체 read model의 공고와 exact result ID 모순은 C006이다`() {
        listOf(
            BidNoticeResultParticipantPageReadModel(2, 10, "1", "001", emptyList(), 0),
            BidNoticeResultParticipantPageReadModel(1, 11, "1", "001", emptyList(), 0),
        ).forEach { page ->
            val exception =
                assertThrows<MateException> {
                    service(participants = page).get(BidNoticeResultParticipantQuery(1, 10, 0, 50))
                }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `과거 회차 참여업체 응답도 exact identity와 page 계약을 보존한다`() {
        val page = BidNoticeResultParticipantPageReadModel(1, 20, "2", "001", emptyList(), 51)

        val result = service(participants = page).get(BidNoticeResultParticipantQuery(1, 20, 1, 50))

        assertThat(result.bidNoticeId).isEqualTo(1)
        assertThat(result.bidResultId).isEqualTo(20)
        assertThat(result.bidClassificationNo).isEqualTo("2")
        assertThat(result.rebidNo).isEqualTo("001")
        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(50)
        assertThat(result.totalElements).isEqualTo(51)
        assertThat(result.totalPages).isEqualTo(2)
        assertThat(result.hasNext).isFalse()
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
                allActiveResultIdentities =
                    listOf(BidNoticeResultSectionReadModel.ResultIdentity(20L, "3", "000")),
                hasAnyNoticeResults = true,
                classificationFacts =
                    listOf(
                        BidNoticeResultSectionReadModel.ClassificationFacts(
                            "2",
                            false,
                            false,
                            false,
                            false,
                            BidNoticeSectionCollectionFacts(requestExists = false),
                        ),
                    ),
            )
        val port = FakePort(section)
        val catalog =
            BidNoticeClassificationCatalogReadModel(
                1L,
                BidType.GOODS,
                listOf(
                    BidNoticeClassificationCatalogReadModel.Item("2", time()),
                    BidNoticeClassificationCatalogReadModel.Item("3", time()),
                ),
            )
        val service =
            BidNoticeResultPublicQueryService(
                selectionResolver(catalog),
                port,
                clock,
                publicationGuard(),
            )

        val result = service.get(BidNoticeResultPublicQuery(1L, "2"))

        assertThat(port.sectionCondition).isEqualTo(
            BidNoticeResultSectionCondition(
                1L,
                BidType.GOODS,
                listOf("2", "3"),
                BidNoticeResultSectionScope.SELECTED_CLASSIFICATION,
                "2",
            ),
        )
        assertThat(result.results).isEmpty()
        assertThat(result.noticeLevelState).isNull()
    }

    @Test
    fun `전체 canonical 분류는 결과 유무에 관계없이 정확히 한 state를 반환한다`() {
        val resultOne = summary(10, "1")
        val section =
            BidNoticeResultSectionReadModel(
                1,
                time(),
                null,
                listOf(resultOne),
                successfulFacts(),
                allActiveResultIdentities = listOf(BidNoticeResultSectionReadModel.ResultIdentity(10, "1", "001")),
                classificationFacts =
                    listOf(
                        classFacts("1", hasResults = true, success = true, facts = successfulFacts()),
                        classFacts("2", success = true, facts = successfulFacts()),
                    ),
            )
        val catalog =
            BidNoticeClassificationCatalogReadModel(
                1,
                BidType.GOODS,
                listOf(
                    BidNoticeClassificationCatalogReadModel.Item("1", time()),
                    BidNoticeClassificationCatalogReadModel.Item("2", time()),
                ),
            )

        val result =
            BidNoticeResultPublicQueryService(selectionResolver(catalog), FakePort(section), clock, publicationGuard())
                .get(BidNoticeResultPublicQuery(1))

        assertThat(result.classificationStates.map { it.bidClassificationNo }).containsExactly("1", "2")
        assertThat(result.classificationStates.map { it.completeness })
            .containsExactly(BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE, BidNoticeResultSectionCompleteness.NOT_PUBLISHED)
    }

    @Test
    fun `selected 응답은 다른 정상 canonical 결과를 제외하지만 전체 identity는 검산한다`() {
        val selected = summary(10, "1")
        val section =
            BidNoticeResultSectionReadModel(
                1,
                time(),
                null,
                listOf(selected),
                successfulFacts(),
                allActiveResultIdentities =
                    listOf(
                        BidNoticeResultSectionReadModel.ResultIdentity(10, "1", "001"),
                        BidNoticeResultSectionReadModel.ResultIdentity(20, "2", "001"),
                    ),
                classificationFacts = listOf(classFacts("1", true, true, successfulFacts())),
                hasAnyNoticeResults = true,
            )
        val catalog =
            BidNoticeClassificationCatalogReadModel(
                1,
                BidType.GOODS,
                listOf(
                    BidNoticeClassificationCatalogReadModel.Item("1", time()),
                    BidNoticeClassificationCatalogReadModel.Item("2", time()),
                ),
            )

        val result =
            BidNoticeResultPublicQueryService(selectionResolver(catalog), FakePort(section), clock, publicationGuard())
                .get(BidNoticeResultPublicQuery(1, "1"))

        assertThat(result.results.map { it.bidClassificationNo }).containsExactly("1")
        assertThat(result.classificationStates.map { it.bidClassificationNo }).containsExactly("1")
    }

    @Test
    fun `selected라도 out-of-catalog active result와 duplicate identity는 C006이다`() {
        val catalog =
            BidNoticeClassificationCatalogReadModel(
                1,
                BidType.GOODS,
                listOf(BidNoticeClassificationCatalogReadModel.Item("1", time())),
            )
        val base = summary(10, "1")
        val outOfCatalog =
            BidNoticeResultSectionReadModel(
                1,
                time(),
                null,
                listOf(base),
                successfulFacts(),
                allActiveResultIdentities =
                    listOf(
                        BidNoticeResultSectionReadModel.ResultIdentity(10, "1", "001"),
                        BidNoticeResultSectionReadModel.ResultIdentity(20, "2", "001"),
                    ),
                classificationFacts = listOf(classFacts("1", true, true, successfulFacts())),
            )
        val duplicate =
            outOfCatalog.copy(
                allActiveResultIdentities =
                    listOf(
                        BidNoticeResultSectionReadModel.ResultIdentity(10, "1", "001"),
                        BidNoticeResultSectionReadModel.ResultIdentity(11, "1", "001"),
                    ),
            )

        listOf(outOfCatalog, duplicate).forEach { section ->
            val exception =
                assertThrows<MateException> {
                    BidNoticeResultPublicQueryService(selectionResolver(catalog), FakePort(section), clock, publicationGuard())
                        .get(BidNoticeResultPublicQuery(1, "1"))
                }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `section notice ID와 full result ID 기본 불변식 위반은 C006이다`() {
        val base = validHistorySection()
        val invalidSections =
            listOf(
                base.copy(bidNoticeId = 2L),
                base.copy(
                    allActiveResultIdentities =
                        listOf(
                            BidNoticeResultSectionReadModel.ResultIdentity(10L, "1", "002"),
                            BidNoticeResultSectionReadModel.ResultIdentity(10L, "1", "001"),
                        ),
                    results = listOf(summary(10L, "1"), summary(10L, "1")),
                ),
                base.copy(
                    allActiveResultIdentities = listOf(BidNoticeResultSectionReadModel.ResultIdentity(0L, "1", "001")),
                    results = listOf(summary(0L, "1")),
                ),
            )

        invalidSections.forEach { section -> assertSectionC006(section) }
    }

    @Test
    fun `scoped summary는 full identity의 exact ID 분류 회차와 일치해야 한다`() {
        val base = validHistorySection()
        val invalidSections =
            listOf(
                base.copy(results = listOf(summary(10L, "2"))),
                base.copy(results = listOf(summary(10L, "1").copy(rebidNo = "002"))),
                base.copy(results = emptyList()),
                base.copy(results = listOf(summary(10L, "1"), summary(11L, "1"))),
                base.copy(results = listOf(summary(10L, "1"), summary(10L, "1"))),
            )

        invalidSections.forEach { section -> assertSectionC006(section) }
    }

    @Test
    fun `classification state는 top-level 실패와 성공을 복사하지 않는다`() {
        val catalog =
            BidNoticeClassificationCatalogReadModel(
                1L,
                BidType.GOODS,
                listOf(BidNoticeClassificationCatalogReadModel.Item("1", time())),
            )
        val topLevelFailed = BidNoticeSectionCollectionFacts(true, sourceJobStatus = NaraSourcePayloadJobStatus.FAILED)
        val classFailed = BidNoticeSectionCollectionFacts(true, sourceJobStatus = NaraSourcePayloadJobStatus.FAILED)
        val sections =
            listOf(
                BidNoticeResultSectionReadModel(
                    1L,
                    time(),
                    null,
                    emptyList(),
                    topLevelFailed,
                    classificationFacts = listOf(classFacts("1", success = true, facts = successfulFacts())),
                ),
                BidNoticeResultSectionReadModel(
                    1L,
                    time(),
                    null,
                    emptyList(),
                    successfulFacts(),
                    classificationFacts = listOf(classFacts("1", failure = true, facts = classFailed)),
                ),
            )

        val states =
            sections.map { section ->
                BidNoticeResultPublicQueryService(selectionResolver(catalog), FakePort(section), clock, publicationGuard())
                    .get(BidNoticeResultPublicQuery(1L))
                    .classificationStates
                    .single()
            }

        assertThat(states[0].completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_PUBLISHED)
        assertThat(states[0].sectionCollectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(states[1].completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
        assertThat(states[1].sectionCollectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
    }

    private fun service(
        section: BidNoticeResultSectionReadModel? = null,
        participants: BidNoticeResultParticipantPageReadModel? = null,
        bidType: BidType = BidType.CONSTRUCTION,
        published: Boolean = true,
    ) = BidNoticeResultPublicQueryService(
        selectionResolver(bidType, published),
        FakePort(section, participants),
        clock,
        publicationGuard(published),
    )

    private fun selectionResolver(
        bidType: BidType = BidType.CONSTRUCTION,
        published: Boolean = true,
    ) = BidNoticeClassificationSelectionResolver(
        BidNoticeClassificationCatalogQueryPort { bidNoticeId ->
            BidNoticeClassificationCatalogReadModel(bidNoticeId, bidType, emptyList())
        },
        publicationGuard(published),
    )

    private fun selectionResolver(catalog: BidNoticeClassificationCatalogReadModel) =
        BidNoticeClassificationSelectionResolver(
            BidNoticeClassificationCatalogQueryPort { catalog },
            publicationGuard(),
        )

    private fun publicationGuard(published: Boolean = true) = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published })

    private fun successfulFacts() =
        BidNoticeSectionCollectionFacts(
            requestExists = true,
            sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            currentAttemptMatchesContent = true,
            lastSuccessfulAt = time(),
        )

    private fun classFacts(
        classificationNo: String,
        hasResults: Boolean = false,
        success: Boolean = false,
        facts: BidNoticeSectionCollectionFacts,
        failure: Boolean = false,
    ) = BidNoticeResultSectionReadModel.ClassificationFacts(
        classificationNo,
        success,
        success,
        failure,
        hasResults,
        facts,
    )

    private fun validHistorySection() =
        BidNoticeResultSectionReadModel(
            bidNoticeId = 1L,
            noticePlannedOpenAt = time(),
            noticeRecheck = null,
            results = listOf(summary(10L, "1")),
            collectionFacts = successfulFacts(),
            allActiveResultIdentities = listOf(BidNoticeResultSectionReadModel.ResultIdentity(10L, "1", "001")),
            hasAnyNoticeResults = true,
        )

    private fun assertSectionC006(section: BidNoticeResultSectionReadModel) {
        val exception =
            assertThrows<MateException> {
                service(section).get(BidNoticeResultPublicQuery(1L))
            }
        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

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
