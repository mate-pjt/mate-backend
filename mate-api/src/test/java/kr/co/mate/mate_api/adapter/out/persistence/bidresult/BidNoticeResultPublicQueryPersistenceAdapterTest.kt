package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionScope
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultPublicQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeResultPublicQueryPort

    @Autowired
    private lateinit var catalogPort: BidNoticeClassificationCatalogQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `result 관계 key 중복은 조용히 덮어쓰지 않고 C006이다`() {
        val exception =
            assertThrows<MateException> {
                uniqueResultRelationMap(listOf(1L to "first", 1L to "second"), "test relation")
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `결과가 없으면 공고 개찰시각과 notice recheck를 반환한다`() {
        val noticeId = insertNotice("EMPTY")
        insertRecheck(noticeId, null, "OPENING_RESULT", "ACTIVE")

        val section = requireNotNull(port.findSection(sectionCondition(noticeId)))

        assertThat(section.results).isEmpty()
        assertThat(section.noticePlannedOpenAt).isEqualTo(NOW)
        assertThat(section.noticeRecheck?.nextCheckAt).isEqualTo(NOW.plusMinutes(10))
        assertThat(port.findSection(sectionCondition(Long.MAX_VALUE))).isNull()
    }

    @ParameterizedTest(name = "공사 원천 결과 key={0}")
    @ValueSource(strings = ["0", "1"])
    fun `공사 결과 key 0과 1은 section과 participant page에서 정상 반환한다`(identity: String) {
        val noticeId = insertNotice("CONSTRUCTION-$identity", BidType.CONSTRUCTION)
        val resultId = insertResult(noticeId, identity, "001", "OPENED")
        val evidence = insertParticipantEvidence(noticeId, resultId, BidType.CONSTRUCTION)
        insertParticipant(resultId, evidence, "1", 1, "공사 참여업체")

        val section = requireNotNull(port.findSection(sectionCondition(noticeId, BidType.CONSTRUCTION)))
        val participants =
            requireNotNull(
                port.findParticipants(
                    participantCondition(noticeId, resultId, offset = 0, size = 10),
                ),
            )

        assertThat(section.results.single().bidClassificationNo).isEqualTo(identity)
        assertThat(section.results.single().bidResultId).isEqualTo(resultId)
        assertThat(participants.bidClassificationNo).isEqualTo(identity)
        assertThat(participants.participants.single().companyName).isEqualTo("공사 참여업체")
    }

    @ParameterizedTest(name = "잘못된 공사 원천 결과 key={0}")
    @ValueSource(strings = [" 1", "1 ", "123456"])
    fun `저장된 공사 결과 key가 trim된 1에서 5자 문자열이 아니면 C006이다`(identity: String) {
        val noticeId = insertNotice("INVALID-CONSTRUCTION", BidType.CONSTRUCTION)
        insertResult(noticeId, identity, "001", "OPENED")

        val exception = assertThrows<MateException> { port.findSection(sectionCondition(noticeId, BidType.CONSTRUCTION)) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(exception.errorCode.code).isEqualTo("C006")
    }

    @ParameterizedTest(name = "DB가 거부하는 공사 원천 결과 key={0}")
    @ValueSource(strings = ["", " "])
    fun `공사 결과 blank key는 DB 무결성 제약으로 거부한다`(identity: String) {
        val noticeId = insertNotice("BLANK-CONSTRUCTION", BidType.CONSTRUCTION)

        assertThrows<DataIntegrityViolationException> {
            insertResult(noticeId, identity, "001", "OPENED")
        }
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    fun `물품 용역 결과 0은 section과 participant page에서 정상 반환한다`(bidType: BidType) {
        val noticeId = insertNotice("${bidType.name}-ZERO", bidType)
        val resultId = insertResult(noticeId, "0", "001", "OPENED")
        val evidence = insertParticipantEvidence(noticeId, resultId, bidType)
        insertParticipant(resultId, evidence, "1", 1, "분류 0 참여업체")

        val condition = BidNoticeResultSectionCondition(noticeId, bidType, listOf("0"), BidNoticeResultSectionScope.ALL_CLASSIFICATIONS)
        val section = requireNotNull(port.findSection(condition))
        val participants = requireNotNull(port.findParticipants(participantCondition(noticeId, resultId, 0, 10)))

        assertThat(section.results.single().bidClassificationNo).isEqualTo("0")
        assertThat(section.results.single().bidResultId).isEqualTo(resultId)
        assertThat(participants.bidClassificationNo).isEqualTo("0")
        assertThat(participants.participants.single().companyName).isEqualTo("분류 0 참여업체")
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    fun `물품 용역 결과의 선행 0 identity는 C006이다`(bidType: BidType) {
        val noticeId = insertNotice("${bidType.name}-INVALID", bidType)
        val resultId = insertResult(noticeId, "01", "001", "OPENED")

        val sectionException = assertThrows<MateException> { port.findSection(sectionCondition(noticeId, bidType)) }
        val participantException =
            assertThrows<MateException> {
                port.findParticipants(participantCondition(noticeId, resultId, 0, 10))
            }

        assertThat(sectionException.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(sectionException.errorCode.code).isEqualTo("C006")
        assertThat(participantException.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(participantException.errorCode.code).isEqualTo("C006")
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    fun `participant는 active 물품 용역 공고의 canonical result identity를 사용한다`(bidType: BidType) {
        val noticeId = insertNotice("${bidType.name}-PARTICIPANT", bidType)
        val resultId = insertResult(noticeId, "2", "001", "OPENED")
        val evidence = insertParticipantEvidence(noticeId, resultId, bidType)
        insertParticipant(resultId, evidence, "1", 1, "${bidType.name} 참여업체")

        val participants =
            requireNotNull(
                port.findParticipants(participantCondition(noticeId, resultId, 0, 10)),
            )

        assertThat(participants.bidClassificationNo).isEqualTo("2")
        assertThat(participants.participants.single().companyName).isEqualTo("${bidType.name} 참여업체")
    }

    @Test
    fun `분류별 전체 재입찰 결과와 직전 재입찰 및 낙찰자를 조립한다`() {
        val noticeId = insertNotice("LATEST")
        val previous = insertResult(noticeId, "1", "001", "REBID", rebid = true)
        val latest = insertResult(noticeId, "1", "002", "AWARDED", winner = true)
        insertResult(noticeId, "2", "001", "UNSUCCESSFUL", failingReason = "무응찰")
        insertRecheck(noticeId, latest, "FINAL_AWARD", "COMPLETED")

        val section = requireNotNull(port.findSection(sectionCondition(noticeId)))

        assertThat(section.noticeRecheck).isNull()
        assertThat(section.results.map { it.bidClassificationNo }).containsExactly("1", "1", "2")
        val awarded = section.results.first()
        assertThat(awarded.bidResultId).isEqualTo(latest)
        assertThat(awarded.resultStatus).isEqualTo(BidNoticeResultStatus.AWARDED)
        assertThat(awarded.winner?.companyName).isEqualTo("낙찰업체")
        assertThat(awarded.rebid?.previousBidResultId).isEqualTo(previous)
        assertThat(awarded.recheck?.status?.name).isEqualTo("COMPLETED")
        assertThat(section.results.last().failingReason).isEqualTo("무응찰")
    }

    @Test
    fun `전체 section은 분류와 전체 회차를 숫자 의미로 안정 정렬한다`() {
        val noticeId = insertNotice("NUMERIC-LATEST")
        insertResult(noticeId, "10", "001", "OPENED")
        val latest10 = insertResult(noticeId, "10", "003", "OPENED")
        insertResult(noticeId, "2", "001", "OPENED")
        val latest2 = insertResult(noticeId, "2", "002", "OPENED")

        val results = requireNotNull(port.findSection(sectionCondition(noticeId))).results

        assertThat(results.map { it.bidClassificationNo }).containsExactly("2", "2", "10", "10")
        assertThat(results.map { it.rebidNo }).containsExactly("002", "001", "003", "001")
        assertThat(results.map { it.bidResultId }.first()).isEqualTo(latest2)
        assertThat(results.map { it.bidResultId }[2]).isEqualTo(latest10)
    }

    @Test
    fun `선택 분류의 최신과 과거 participant는 exact active identity로 조회한다`() {
        val noticeId = insertNotice("SELECTED-LATEST")
        insertResult(noticeId, "1", "001", "OPENED")
        val previous = insertResult(noticeId, "2", "001", "REBID", rebid = true)
        val latest = insertResult(noticeId, "2", "002", "OPENED")
        val latestEvidence = insertParticipantEvidence(noticeId, latest)
        val previousEvidence = insertParticipantEvidence(noticeId, previous)
        insertParticipant(latest, latestEvidence, "1", 1, "최신 참여업체")
        insertParticipant(previous, previousEvidence, "1", 1, "과거 참여업체")

        val selected =
            requireNotNull(
                port.findSection(
                    BidNoticeResultSectionCondition(
                        noticeId,
                        BidType.GOODS,
                        listOf("1", "2"),
                        BidNoticeResultSectionScope.SELECTED_CLASSIFICATION,
                        "2",
                    ),
                ),
            )
        val latestPage =
            requireNotNull(port.findParticipants(participantCondition(noticeId, latest, 0, 10)))
        val previousPage =
            requireNotNull(port.findParticipants(participantCondition(noticeId, previous, 0, 10)))

        assertThat(selected.results.map { it.bidResultId }).containsExactly(latest, previous)
        assertThat(selected.results).allSatisfy { assertThat(it.bidClassificationNo).isEqualTo("2") }
        assertThat(selected.allActiveResultIdentities.map { it.bidClassificationNo }).containsExactly("1", "2", "2")
        assertThat(selected.classificationFacts.map { it.bidClassificationNo }).containsExactly("2")
        assertThat(selected.hasAnyNoticeResults).isTrue()
        assertThat(latestPage.bidResultId).isEqualTo(latest)
        assertThat(latestPage.bidClassificationNo).isEqualTo("2")
        assertThat(latestPage.rebidNo).isEqualTo("002")
        assertThat(latestPage.participants.single().companyName).isEqualTo("최신 참여업체")
        assertThat(previousPage.bidResultId).isEqualTo(previous)
        assertThat(previousPage.bidClassificationNo).isEqualTo("2")
        assertThat(previousPage.rebidNo).isEqualTo("001")
        assertThat(previousPage.participants.single().companyName).isEqualTo("과거 참여업체")
    }

    @Test
    fun `exact result가 다른 공고 missing deleted이거나 공고가 deleted면 participant ownership이 없다`() {
        val noticeId = insertNotice("OWNER")
        val otherNoticeId = insertNotice("OTHER-OWNER")
        val otherResultId = insertResult(otherNoticeId, "1", "001", "OPENED")
        val deletedResultId = insertResult(noticeId, "1", "001", "OPENED")
        jdbcTemplate.update("UPDATE bid_notice_results SET deleted_at=? WHERE id=?", NOW, deletedResultId)
        val deletedNoticeId = insertNotice("DELETED-OWNER")
        val deletedNoticeResultId = insertResult(deletedNoticeId, "1", "001", "OPENED")
        jdbcTemplate.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", NOW, deletedNoticeId)

        listOf(
            participantCondition(noticeId, otherResultId, 0, 10),
            participantCondition(noticeId, Long.MAX_VALUE, 0, 10),
            participantCondition(noticeId, deletedResultId, 0, 10),
            participantCondition(deletedNoticeId, deletedNoticeResultId, 0, 10),
        ).forEach { condition -> assertThat(port.findParticipants(condition)).isNull() }
    }

    @Test
    fun `participant가 없는 exact active result도 빈 page로 반환한다`() {
        val noticeId = insertNotice("EMPTY-PARTICIPANT")
        val resultId = insertResult(noticeId, "1", "001", "OPENED")

        val page = requireNotNull(port.findParticipants(participantCondition(noticeId, resultId, 0, 10)))

        assertThat(page.bidNoticeId).isEqualTo(noticeId)
        assertThat(page.bidResultId).isEqualTo(resultId)
        assertThat(page.bidClassificationNo).isEqualTo("1")
        assertThat(page.rebidNo).isEqualTo("001")
        assertThat(page.totalElements).isZero()
        assertThat(page.participants).isEmpty()
    }

    @Test
    fun `selected scope도 full canonical 밖 active result를 C006으로 거부한다`() {
        val noticeId = insertNotice("OUT-OF-CATALOG")
        insertResult(noticeId, "2", "001", "OPENED")
        val condition =
            BidNoticeResultSectionCondition(
                noticeId,
                BidType.GOODS,
                listOf("1"),
                BidNoticeResultSectionScope.SELECTED_CLASSIFICATION,
                "1",
            )

        val exception = assertThrows<MateException> { port.findSection(condition) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `공사 raw class key와 전체 회차를 length lex와 round 내림차순으로 정렬한다`() {
        val noticeId = insertNotice("CONSTRUCTION-HISTORY", BidType.CONSTRUCTION)
        insertResult(noticeId, "ABCDE", "001", "OPENED")
        insertResult(noticeId, "1", "001", "OPENED")
        insertResult(noticeId, "0", "001", "OPENED")
        insertResult(noticeId, "1", "010", "OPENED")

        val section = requireNotNull(port.findSection(sectionCondition(noticeId, BidType.CONSTRUCTION)))

        assertThat(section.results.map { it.bidClassificationNo }).containsExactly("0", "1", "1", "ABCDE")
        assertThat(section.results.map { it.rebidNo }).containsExactly("001", "010", "001", "001")
        assertThat(section.classificationFacts).isEmpty()
    }

    @Test
    fun `분류 catalog observedAt은 최신 회차가 아니라 활성 결과의 최초 관찰시각을 보존한다`() {
        val noticeId = insertNotice("CATALOG-FIRST", BidType.GOODS)
        val first = insertResult(noticeId, "2", "001", "REBID", rebid = true)
        val latest = insertResult(noticeId, "2", "002", "OPENED")
        jdbcTemplate.update("UPDATE bid_notice_results SET created_at=? WHERE id=?", NOW.minusDays(2), first)
        jdbcTemplate.update("UPDATE bid_notice_results SET created_at=? WHERE id=?", NOW.minusDays(1), latest)

        val catalog = requireNotNull(catalogPort.findByBidNoticeId(noticeId))

        assertThat(catalog.items.single().bidClsfcNo).isEqualTo("2")
        assertThat(catalog.items.single().observedAt).isEqualTo(NOW.minusDays(2))
    }

    @Test
    fun `현재 재입찰 상세가 아직 없으면 과거 재입찰로 대체하지 않는다`() {
        val noticeId = insertNotice("REBID-PENDING")
        insertResult(noticeId, "1", "001", "REBID", rebid = true)
        val current = insertResult(noticeId, "1", "002", "REBID")

        val result = requireNotNull(port.findSection(sectionCondition(noticeId))).results.single { it.bidResultId == current }

        assertThat(result.bidResultId).isEqualTo(current)
        assertThat(result.resultStatus).isEqualTo(BidNoticeResultStatus.REBID)
        assertThat(result.rebid).isNull()
    }

    @Test
    fun `현재 재입찰 상세가 완성되면 현재 실행의 전이 정보를 반환한다`() {
        val noticeId = insertNotice("REBID-COMPLETE")
        val current = insertResult(noticeId, "1", "001", "REBID", rebid = true)

        val result = requireNotNull(port.findSection(sectionCondition(noticeId))).results.single { it.bidResultId == current }

        assertThat(result.rebid?.previousBidResultId).isEqualTo(current)
        assertThat(result.rebid?.bidDeadlineAt).isEqualTo(NOW.plusDays(1))
        assertThat(result.rebid?.openAt).isEqualTo(NOW.plusDays(1).plusHours(1))
    }

    @Test
    fun `직전 재입찰 상세가 아직 없으면 최신 결과에서 재입찰 문맥을 생략한다`() {
        val noticeId = insertNotice("PREV-REBID-PENDING")
        insertResult(noticeId, "1", "001", "REBID")
        val current = insertResult(noticeId, "1", "002", "OPENED")

        val result = requireNotNull(port.findSection(sectionCondition(noticeId))).results.single { it.bidResultId == current }

        assertThat(result.bidResultId).isEqualTo(current)
        assertThat(result.resultStatus).isEqualTo(BidNoticeResultStatus.OPENED)
        assertThat(result.rebid).isNull()
    }

    @Test
    fun `참여업체는 숫자 순위 우선과 source order로 page 조회한다`() {
        val noticeId = insertNotice("PARTICIPANT")
        val resultId = insertResult(noticeId, "1", "001", "OPENED")
        insertResult(noticeId, "1", "002", "OPENED")
        val evidence = insertParticipantEvidence(noticeId, resultId)
        insertParticipant(resultId, evidence, "10", 1, "열 번째")
        insertParticipant(resultId, evidence, "2", 2, "두 번째")
        insertParticipant(resultId, evidence, "공동", 3, "순위 없음")

        val firstPage = requireNotNull(port.findParticipants(participantCondition(noticeId, resultId, 0, 2)))
        val secondPage = requireNotNull(port.findParticipants(participantCondition(noticeId, resultId, 2, 2)))

        assertThat(firstPage.totalElements).isEqualTo(3)
        assertThat(firstPage.participants.map { it.companyName }).containsExactly("두 번째", "열 번째")
        assertThat(secondPage.participants.map { it.companyName }).containsExactly("순위 없음")
        assertThat(port.findParticipants(participantCondition(noticeId, resultId + 999, 0, 10))).isNull()
    }

    @Test
    fun `같은 회차에서 화면에 표시하는 첫 번째 활성 1순위 업체의 사업자번호만 낙찰자와 비교한다`() {
        val notice = insertNotice("AWARD-MATCH")
        val first = insertResult(notice, "1", "001", "AWARDED", winner = true)
        val second = insertResult(notice, "1", "002", "AWARDED", winner = true)
        jdbcTemplate.update("UPDATE bid_notice_results SET winner_business_no = '1234567891' WHERE id = ?", second)
        val firstEvidence = insertParticipantEvidence(notice, first)
        val secondEvidence = insertParticipantEvidence(notice, second)
        insertParticipant(first, firstEvidence, "1", 1, "다른 표기", "123-45-67890")
        insertParticipant(second, secondEvidence, "1", 1, "삭제한 업체", "1234567891")
        jdbcTemplate.update("UPDATE bid_notice_result_participants SET deleted_at = ? WHERE bid_result_id = ?", NOW, second)
        insertParticipant(second, secondEvidence, "1", 2, "낙찰업체", "1234567890")
        insertParticipant(second, secondEvidence, "1", 3, "같은 순위", "1234567891")

        val results = requireNotNull(port.findSection(sectionCondition(notice))).results.associateBy { it.bidResultId }

        assertThat(results.getValue(first).openingFirstPlace?.isWinner).isTrue()
        assertThat(results.getValue(second).openingFirstPlace?.companyName).isEqualTo("낙찰업체")
        assertThat(results.getValue(second).openingFirstPlace?.isWinner).isFalse()
    }

    @Test
    fun `낙찰자가 여러 곳이면 모두 반환하고 개찰 1순위 업체를 맨 앞에 둔다`() {
        val notice = insertNotice("MULTI-WINNER")
        val result = insertResult(notice, "1", "000", "AWARDED", winner = true)
        listOf("둘째 업체" to "2222222222", "개찰 1순위" to "3333333333").forEachIndexed { index, (name, businessNo) ->
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_result_other_winners
                    (bid_result_id, winner_order, winner_name, winner_business_no, created_at)
                VALUES (?, ?, ?, ?, ?)
                """.trimIndent(),
                result,
                index + 1,
                name,
                businessNo,
                NOW,
            )
        }

        val withoutParticipants = requireNotNull(port.findSection(sectionCondition(notice))).results.single()
        assertThat(withoutParticipants.winner?.companyName).isEqualTo("낙찰업체")
        assertThat(withoutParticipants.winner?.otherWinners?.map { it.companyName }).containsExactly("둘째 업체", "개찰 1순위")

        insertParticipant(result, insertParticipantEvidence(notice, result), "1", 1, "개찰 1순위", "333-33-33333")
        val withFirstPlace = requireNotNull(port.findSection(sectionCondition(notice))).results.single()
        assertThat(withFirstPlace.openingFirstPlace?.isWinner).isTrue()
        assertThat(withFirstPlace.winner?.companyName).isEqualTo("개찰 1순위")
        assertThat(withFirstPlace.winner?.otherWinners?.map { it.companyName }).containsExactly("낙찰업체", "둘째 업체")
    }

    @Test
    fun `낙찰 전 또는 번호가 누락되거나 형식이 맞지 않으면 1순위 낙찰 여부를 보류한다`() {
        val notice = insertNotice("AWARD-UNKNOWN")
        val pending = insertResult(notice, "1", "001", "AWARD_PENDING")
        val missing = insertResult(notice, "1", "002", "AWARDED", winner = true)
        val malformed = insertResult(notice, "1", "003", "AWARDED", winner = true)
        val invalidWinner = insertResult(notice, "1", "004", "AWARDED", winner = true)
        insertParticipant(pending, insertParticipantEvidence(notice, pending), "1", 1, "첫 업체", "1234567890")
        insertParticipant(missing, insertParticipantEvidence(notice, missing), "1", 1, "두 번째 업체")
        insertParticipant(malformed, insertParticipantEvidence(notice, malformed), "1", 1, "세 번째 업체", "12345-67890")
        insertParticipant(invalidWinner, insertParticipantEvidence(notice, invalidWinner), "1", 1, "네 번째 업체", "1234567890")
        jdbcTemplate.update("UPDATE bid_notice_results SET winner_business_no = '12345*****' WHERE id = ?", invalidWinner)

        val results = requireNotNull(port.findSection(sectionCondition(notice))).results

        assertThat(results).hasSize(4)
        results.forEach { assertThat(requireNotNull(it.openingFirstPlace).isWinner).isNull() }
    }

    @Test
    fun `낙찰자 식별값이 부분 저장되거나 상태와 맞지 않으면 C006이다`() {
        val partialNotice = insertNotice("PARTIAL")
        insertResult(partialNotice, "1", "001", "AWARDED", winnerNameOnly = true)
        val wrongStatusNotice = insertNotice("WRONG")
        insertResult(wrongStatusNotice, "1", "001", "OPENED", winner = true)

        listOf(partialNotice, wrongStatusNotice).forEach { noticeId ->
            val exception = assertThrows<MateException> { port.findSection(sectionCondition(noticeId)) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    private fun sectionCondition(
        bidNoticeId: Long,
        bidType: BidType = BidType.GOODS,
    ) = if (bidType == BidType.CONSTRUCTION) {
        BidNoticeResultSectionCondition(bidNoticeId, bidType, emptyList(), BidNoticeResultSectionScope.NOTICE)
    } else {
        BidNoticeResultSectionCondition(
            bidNoticeId,
            bidType,
            listOf("1", "2", "10"),
            BidNoticeResultSectionScope.ALL_CLASSIFICATIONS,
        )
    }

    private fun participantCondition(
        bidNoticeId: Long,
        bidResultId: Long,
        offset: Int,
        size: Int,
    ) = BidNoticeResultParticipantPageCondition(bidNoticeId, bidResultId, offset, size)

    private fun insertNotice(
        key: String,
        bidType: BidType = BidType.GOODS,
    ): Long =
        id(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, open_date)
            VALUES (?, '000', ?, ?, 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            key,
            key,
            bidType.name,
            NOW,
        )

    private fun insertResult(
        noticeId: Long,
        classification: String,
        rebidNo: String,
        status: String,
        winner: Boolean = false,
        winnerNameOnly: Boolean = false,
        rebid: Boolean = false,
        failingReason: String? = null,
    ): Long =
        id(
            """
            INSERT INTO bid_notice_results
                (bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_open_at, actual_open_at,
                 winner_name, winner_business_no, successful_bid_amount, failing_reason,
                 rebid_reason, rebid_deadline_at, rebid_open_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            noticeId,
            classification,
            rebidNo,
            status,
            NOW,
            NOW.plusMinutes(1),
            if (winner || winnerNameOnly) "낙찰업체" else null,
            if (winner) "1234567890" else null,
            if (winner) 1000 else null,
            failingReason,
            if (rebid) "재입찰" else null,
            if (rebid) NOW.plusDays(1) else null,
            if (rebid) NOW.plusDays(1).plusHours(1) else null,
        )

    private fun insertRecheck(
        noticeId: Long,
        resultId: Long?,
        phase: String,
        status: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_recheck_states
                (bid_notice_id, bid_result_id, phase, recheck_status, base_open_at,
                 next_check_at, completed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            resultId,
            phase,
            status,
            NOW,
            if (status == "ACTIVE") NOW.plusMinutes(10) else null,
            if (status == "COMPLETED") NOW.plusMinutes(20) else null,
        )
    }

    private fun insertParticipantEvidence(
        noticeId: Long,
        resultId: Long,
        bidType: BidType = BidType.GOODS,
    ): Evidence {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                "PUBLIC-$noticeId-$resultId",
                NOW,
                NOW,
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                     business_type, direct_request_key, expected_payload_count, outcome, resolved_at)
                VALUES (?, 'DETAIL', ?, ?, ?, ?, ?, 1, 'SOURCE_RECEIVED', ?) RETURNING id
                """.trimIndent(),
                runId,
                PARTICIPANT_OPERATION,
                noticeId,
                resultId,
                bidType.name,
                "PUBLIC-TARGET-$noticeId-$resultId",
                NOW,
            )
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "PUBLIC-JOB-$noticeId-$resultId",
                runId,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                     page_no, collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', ?, '{}'::jsonb, '{}'::jsonb,
                        ?, ?, 'BID_RESULT', 1, ?, 1, 3) RETURNING id
                """.trimIndent(),
                jobId,
                "PUBLIC-PAYLOAD-$noticeId-$resultId",
                PARTICIPANT_OPERATION,
                bidType.name,
                NOW,
                runId,
                targetId,
            )
        return Evidence(targetId, payloadId)
    }

    private fun insertParticipant(
        resultId: Long,
        evidence: Evidence,
        rank: String,
        order: Int,
        name: String,
        businessNo: String? = null,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_participants
                (bid_result_id, opening_rank, participant_name, participant_business_no, source_row_order,
                 last_source_payload_id, last_target_id, source_operation)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            resultId,
            rank,
            name,
            businessNo,
            order,
            evidence.payloadId,
            evidence.targetId,
            PARTICIPANT_OPERATION,
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Evidence(
        val targetId: Long,
        val payloadId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        const val PARTICIPANT_OPERATION = "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT"
    }
}
