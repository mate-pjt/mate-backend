package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus.FETCH_FAILED
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus.HAS_ROWS
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus.NO_ROWS
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus.UNKNOWN
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class BidNoticeRestrictionObservationPolicyTest {
    private val policy = BidNoticeRestrictionObservationPolicy()

    @Test
    fun `비페이지 단건 최신 정상 빈 응답은 이전 정상 행을 교체한다`() {
        val result = policy.select(input(response(10, 10, HAS_ROWS), response(11, 11, NO_ROWS)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactly(11)
    }

    @Test
    fun `비페이지 단건 최신 행은 이전 정상 빈 응답을 교체한다`() {
        val result = policy.select(input(response(10, 10, NO_ROWS), response(11, 11, HAS_ROWS)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(HAS_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 11))
    }

    @Test
    fun `페이지 번호 없는 과거 WINDOW 정상 응답은 최신 한 벌만 선택한다`() {
        val result = policy.select(input(response(10, 10, HAS_ROWS, window()), response(11, 11, HAS_ROWS, window())))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(HAS_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactly(11)
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 11))
    }

    @Test
    fun `페이지 번호 없는 과거 WINDOW의 최신 정상 빈 응답은 이전 행을 교체한다`() {
        val result = policy.select(input(response(10, 10, HAS_ROWS, window()), response(11, 11, NO_ROWS, window())))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactly(11)
    }

    @Test
    fun `페이지 번호 없는 WINDOW 응답은 번호 있는 묶음의 과거 행과 합치지 않는다`() {
        val result =
            policy.select(
                input(
                    response(10, 10, HAS_ROWS, window(), 1),
                    response(11, 11, NO_ROWS, window(), 2),
                    response(12, 12, NO_ROWS, window()),
                ),
            )
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactly(12)
    }

    @Test
    fun `과거 무페이지 정상 행은 최신 번호 있는 정상 빈 묶음의 판단을 방해하지 않는다`() {
        val result =
            policy.select(
                input(
                    response(10, 10, HAS_ROWS, window()),
                    response(11, 11, NO_ROWS, window(), 1),
                    response(12, 12, NO_ROWS, window(), 2),
                ),
            )
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactlyInAnyOrder(11, 12)
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(12, 12))
    }

    @Test
    fun `늦게 처리한 구응답은 큰 실행 ID여도 최신 정상 게시를 바꾸지 않는다`() {
        val result = policy.select(input(response(999, 10, NO_ROWS)).copy(collectionRunId = 999, publishedKeys = mapOf(1L to key(11, 11))))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, NO_ROWS)
    }

    @Test
    fun `넓은 과거 조회 기간은 실제 늦게 수집한 작은 기간의 정상 응답을 이기지 않는다`() {
        val wide = window().copy(windowStart = at(0), windowEnd = at(23))
        val narrow = window().copy(windowStart = at(10), windowEnd = at(11))
        val result = policy.select(input(response(50, 10, NO_ROWS, wide, 1), response(10, 11, HAS_ROWS, narrow, 1)))
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(10, 11))
    }

    @Test
    fun `응답 실패 뒤 늦게 완료한 정상 응답은 게시하고 더 최근 실패 진단은 보존한다`() {
        val latestFailure = diagnosticKey(12, 12)
        val result = policy.select(input(response(11, 11, HAS_ROWS)).copy(diagnosticKeys = mapOf(1L to latestFailure)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(HAS_ROWS)
        assertThat(result.diagnosticsByNoticeId).isEmpty()
    }

    @Test
    fun `같은 실행에 정상 행과 더 늦은 단건 실패가 있으면 두 결과를 독립 선택한다`() {
        val result = policy.select(input(response(11, 11, HAS_ROWS), response(12, 12, FETCH_FAILED)))
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 11))
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
        assertThat(result.diagnosticsByNoticeId.getValue(1).key).isEqualTo(diagnosticKey(12, 12))
    }

    @Test
    fun `정상 게시 뒤 실패만 오면 새 게시 없이 실패 진단만 갱신한다`() {
        val result = policy.select(input(response(12, 12, FETCH_FAILED)).copy(publishedKeys = mapOf(1L to key(11, 11))))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
    }

    @Test
    fun `미완성 업종 계층 UNKNOWN은 정상 빈 응답 후보가 아니다`() {
        val result = policy.select(input(response(12, 12, UNKNOWN)).copy(publishedKeys = mapOf(1L to key(11, 11))))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(UNKNOWN)
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, UNKNOWN)
    }

    @Test
    fun `과거 게시의 관측 기준을 모르면 새 정상 빈 응답을 반영할 수 있다`() {
        val result = policy.select(input(response(10, 10, NO_ROWS)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
    }

    @Test
    fun `성공과 진단 key가 같으면 어느 경로도 재저장하지 않는다`() {
        val result =
            policy.select(
                input(response(10, 10, HAS_ROWS)).copy(
                    publishedKeys = mapOf(1L to key(10, 10)),
                    diagnosticKeys =
                        mapOf(
                            1L to diagnosticKey(10, 10),
                        ),
                ),
            )
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId).isEmpty()
    }

    @Test
    fun `같은 instant는 원문 ID로 동률을 결정하고 입력 순서에 영향받지 않는다`() {
        val first = response(10, 10, HAS_ROWS)
        val next = response(11, 10, NO_ROWS)
        val normal = policy.select(input(first, next))
        val reversed = policy.select(input(next, first))
        assertThat(normal).isEqualTo(reversed)
        assertThat(normal.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 10))
    }

    @Test
    fun `WINDOW에서 B의 늦은 행은 A의 실제 행 관측 시각을 바꾸지 않는다`() {
        val group = window()
        val first = response(10, 10, HAS_ROWS, group, 1).copy(outcomesByNoticeId = mapOf(1L to HAS_ROWS, 2L to NO_ROWS, 3L to NO_ROWS))
        val last = response(15, 15, NO_ROWS, group, 2).copy(outcomesByNoticeId = mapOf(1L to NO_ROWS, 2L to HAS_ROWS, 3L to NO_ROWS))
        val result = policy.select(input(first, last).copy(runNoticeIds = setOf(1, 2, 3)))
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(10, 10))
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactly(10)
        assertThat(result.successesByNoticeId.getValue(2).key).isEqualTo(key(15, 15))
        assertThat(result.successesByNoticeId.getValue(3).outcome).isEqualTo(NO_ROWS)
        assertThat(result.successesByNoticeId.getValue(3).key).isEqualTo(key(15, 15))
    }

    @Test
    fun `페이지 단건의 마지막 빈 페이지는 앞 페이지 행을 지우지 않는다`() {
        val group = single()
        val result = policy.select(input(response(10, 10, HAS_ROWS, group, 1), response(11, 11, NO_ROWS, group, 2)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(HAS_ROWS)
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(10, 10))
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(HAS_ROWS)
    }

    @Test
    fun `여러 정상 페이지의 행 근거를 모으고 같은 페이지 재수신은 최신 정상만 쓴다`() {
        val group = single()
        val result =
            policy.select(
                input(response(10, 10, HAS_ROWS, group, 1), response(11, 11, HAS_ROWS, group, 2), response(12, 12, HAS_ROWS, group, 1)),
            )
        assertThat(result.successesByNoticeId.getValue(1).sourcePayloadIds).containsExactlyInAnyOrder(11, 12)
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(12, 12))
    }

    @Test
    fun `같은 페이지 실패 재수신은 이전 정상 행을 지우지 않는다`() {
        val group = single()
        val result = policy.select(input(response(10, 10, HAS_ROWS, group, 1), response(11, 11, FETCH_FAILED, group, 1)))
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(10, 10))
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
    }

    @Test
    fun `같은 페이지 실패 또는 미완성 뒤 정상 빈 응답이 오면 회복한다`() {
        listOf(FETCH_FAILED, UNKNOWN).forEach { previous ->
            val result = policy.select(input(response(10, 10, previous, single(), 1), response(11, 11, NO_ROWS, single(), 1)))
            assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
            assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 11))
            assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(NO_ROWS)
        }
    }

    @Test
    fun `같은 페이지 최신 실패도 마지막 정상 빈 응답의 게시를 막지 않는다`() {
        val result = policy.select(input(response(11, 11, NO_ROWS, single(), 1), response(12, 12, FETCH_FAILED, single(), 1)))
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 11))
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, NO_ROWS)
    }

    @Test
    fun `page2 정상 빈 응답만 있으면 page1 미응답을 부재로 오판하지 않는다`() {
        val result = policy.select(input(response(12, 12, NO_ROWS, single(), 2)))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(UNKNOWN)
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, UNKNOWN)
    }

    @Test
    fun `1과 3페이지 정상 빈 응답 사이 미응답은 UNKNOWN으로 남긴다`() {
        val result = policy.select(input(response(11, 11, NO_ROWS, single(), 1), response(13, 13, NO_ROWS, single(), 3)))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(UNKNOWN)
    }

    @Test
    fun `매우 큰 페이지 번호의 gap도 거대한 번호 범위를 생성하지 않고 판단한다`() {
        val result = policy.select(input(response(11, 11, NO_ROWS, window(), 1), response(13, 13, NO_ROWS, window(), Int.MAX_VALUE)))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, UNKNOWN)
    }

    @Test
    fun `다른 페이지가 미응답이어도 확인된 행은 기존 부분 성공 우선순위를 유지한다`() {
        val result = policy.select(input(response(11, 11, HAS_ROWS, single(), 3)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(HAS_ROWS)
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, HAS_ROWS)
    }

    @Test
    fun `부분 실패 묶음은 확인된 행을 우선하되 행 없는 공고는 부재로 게시하지 않는다`() {
        val group = window()
        val first = response(10, 10, HAS_ROWS, group, 1).copy(outcomesByNoticeId = mapOf(1L to HAS_ROWS, 2L to NO_ROWS))
        val partial = response(11, 11, FETCH_FAILED, group, 2).copy(outcomesByNoticeId = mapOf(1L to FETCH_FAILED, 2L to FETCH_FAILED))
        val result = policy.select(input(first, partial).copy(runNoticeIds = setOf(1, 2)))
        assertThat(result.successesByNoticeId.keys).containsExactly(1)
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(HAS_ROWS)
        assertThat(result.diagnosticsByNoticeId.getValue(2).status).isEqualTo(FETCH_FAILED)
    }

    @Test
    fun `미완성 페이지와 정상 빈 페이지를 합쳐 부재를 추정하지 않는다`() {
        val group = single()
        val result = policy.select(input(response(10, 10, UNKNOWN, group, 1), response(11, 11, NO_ROWS, group, 2)))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(UNKNOWN)
    }

    @Test
    fun `queryType이 다른 page1은 합치지 않고 최신 정상 묶음을 선택한다`() {
        val registered = window().copy(queryType = "REGISTERED")
        val changed = window().copy(queryType = "CHANGED")
        val result = policy.select(input(response(10, 10, HAS_ROWS, registered, 1), response(11, 11, NO_ROWS, changed, 1)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
    }

    @Test
    fun `null query metadata는 명시된 query와 같은 묶음으로 추정하지 않는다`() {
        val legacy = window().copy(queryType = null)
        val registered = window().copy(queryType = "REGISTERED")
        val result = policy.select(input(response(10, 10, HAS_ROWS, legacy, 1), response(11, 11, NO_ROWS, registered, 1)))
        assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
        assertThat(legacy.queryType).isNull()
    }

    @Test
    fun `페이지 크기와 businessType이 다른 조회를 합치지 않는다`() {
        listOf(window().copy(pageSize = 200), window().copy(businessType = "GOODS")).forEach { other ->
            val result = policy.select(input(response(10, 10, HAS_ROWS, window(), 1), response(11, 11, NO_ROWS, other, 1)))
            assertThat(result.successesByNoticeId.getValue(1).outcome).isEqualTo(NO_ROWS)
        }
    }

    @Test
    fun `응답 없는 공고만 실행 시작 시각의 UNKNOWN 진단을 만든다`() {
        val result = policy.select(input(response(10, 10, HAS_ROWS)).copy(runNoticeIds = setOf(1, 2)))
        assertThat(result.successesByNoticeId.keys).containsExactly(1)
        val missing = result.diagnosticsByNoticeId.getValue(2)
        assertThat(missing.status).isEqualTo(UNKNOWN)
        assertThat(
            missing.key,
        ).isEqualTo(BidNoticeRestrictionDiagnosticKey(at(1), BidNoticeRestrictionObservationKind.RUN_STARTED, null, 1))
    }

    @Test
    fun `같은 시각에는 실제 응답 진단이 미응답 실행보다 우선한다`() {
        val actual = diagnosticKey(10, 10)
        val missing = BidNoticeRestrictionDiagnosticKey(at(10), BidNoticeRestrictionObservationKind.RUN_STARTED, null, 999)
        assertThat(actual).isGreaterThan(missing)
        val result = policy.select(input().copy(collectionRunId = 999, runStartedAt = at(10), diagnosticKeys = mapOf(1L to actual)))
        assertThat(result.diagnosticsByNoticeId).isEmpty()
    }

    @Test
    fun `실제 응답은 같은 시각의 미응답 진단을 갱신한다`() {
        val missing = BidNoticeRestrictionDiagnosticKey(at(10), BidNoticeRestrictionObservationKind.RUN_STARTED, null, 999)
        val result = policy.select(input(response(10, 10, HAS_ROWS)).copy(diagnosticKeys = mapOf(1L to missing)))
        assertThat(
            result.diagnosticsByNoticeId
                .getValue(1)
                .key.kind,
        ).isEqualTo(BidNoticeRestrictionObservationKind.FETCHED)
    }

    @Test
    fun `실패 진단이 stale로 저장 제외되어도 이번 실행 실패 판정은 사라지지 않는다`() {
        val result = policy.select(input(response(10, 10, FETCH_FAILED)).copy(diagnosticKeys = mapOf(1L to diagnosticKey(12, 12))))
        assertThat(result.diagnosticsByNoticeId).isEmpty()
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, FETCH_FAILED)
    }

    @Test
    fun `단건 응답의 공고 누락과 범위 밖 공고 및 중복 원문은 거절한다`() {
        val valid = response(10, 10, HAS_ROWS)
        listOf(
            input(valid.copy(outcomesByNoticeId = emptyMap())),
            input(valid.copy(outcomesByNoticeId = mapOf(2L to HAS_ROWS))),
            input(valid, valid),
        ).forEach { invalid ->
            assertThatThrownBy { policy.select(invalid) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `비정상 페이지 번호와 원문 없는 응답 진단 key는 거절한다`() {
        assertThatThrownBy { response(10, 10, HAS_ROWS, page = 0) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            BidNoticeRestrictionDiagnosticKey(at(10), BidNoticeRestrictionObservationKind.FETCHED, null, 1)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `미귀속 실패는 더 늦은 정상 빈 응답도 부재로 게시하지 않고 실제 실패 시각을 남긴다`() {
        val result = policy.select(input(response(11, 11, NO_ROWS)).copy(unassignedFailureKeys = listOf(key(10, 10))))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
        assertThat(result.diagnosticsByNoticeId.getValue(1).key).isEqualTo(diagnosticKey(10, 10))
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, FETCH_FAILED)
    }

    @Test
    fun `미귀속 실패가 있어도 확인된 정상 행은 게시하고 더 최근 실패 진단을 남긴다`() {
        val result = policy.select(input(response(11, 11, HAS_ROWS)).copy(unassignedFailureKeys = listOf(key(12, 12))))
        assertThat(result.successesByNoticeId.getValue(1).key).isEqualTo(key(11, 11))
        assertThat(result.diagnosticsByNoticeId.getValue(1).key).isEqualTo(diagnosticKey(12, 12))
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, HAS_ROWS)
    }

    @Test
    fun `미귀속 실패 후 더 최근 정상 행이 있으면 정상 진단을 선택한다`() {
        val result = policy.select(input(response(12, 12, HAS_ROWS)).copy(unassignedFailureKeys = listOf(key(10, 10), key(11, 11))))
        assertThat(result.diagnosticsByNoticeId.getValue(1).key).isEqualTo(diagnosticKey(12, 12))
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(HAS_ROWS)
    }

    @Test
    fun `정상 행이 없어도 더 최근 귀속 실패의 실제 시각을 미귀속 실패 시각으로 되돌리지 않는다`() {
        val result = policy.select(input(response(15, 15, FETCH_FAILED)).copy(unassignedFailureKeys = listOf(key(10, 10))))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(FETCH_FAILED)
        assertThat(result.diagnosticsByNoticeId.getValue(1).key).isEqualTo(diagnosticKey(15, 15))
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, FETCH_FAILED)
    }

    @Test
    fun `미귀속 실패는 응답 없는 모든 실행 공고에 적용한다`() {
        val result = policy.select(input().copy(runNoticeIds = setOf(1, 2), unassignedFailureKeys = listOf(key(10, 10), key(11, 11))))
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId.keys).containsExactly(1, 2)
        assertThat(result.diagnosticsByNoticeId.values.map { it.status }).containsOnly(FETCH_FAILED)
        assertThat(result.diagnosticsByNoticeId.values.map { it.key }).containsOnly(diagnosticKey(11, 11))
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, FETCH_FAILED).containsEntry(2L, FETCH_FAILED)
    }

    @Test
    fun `미귀속 실패의 오래된 진단은 저장하지 않아도 이번 실행 실패 판정은 유지한다`() {
        val result =
            policy.select(
                input(response(11, 11, NO_ROWS)).copy(
                    unassignedFailureKeys = listOf(key(10, 10)),
                    diagnosticKeys = mapOf(1L to diagnosticKey(12, 12)),
                ),
            )
        assertThat(result.successesByNoticeId).isEmpty()
        assertThat(result.diagnosticsByNoticeId).isEmpty()
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, FETCH_FAILED)
    }

    @Test
    fun `같은 원문의 정상 행과 미귀속 부분 실패는 중복 원문으로 거절하지 않고 정상 행을 우선한다`() {
        val partial = response(10, 10, HAS_ROWS, window(), 1).copy(outcomesByNoticeId = mapOf(1L to HAS_ROWS, 2L to NO_ROWS))
        val result = policy.select(input(partial).copy(runNoticeIds = setOf(1, 2), unassignedFailureKeys = listOf(key(10, 10))))
        assertThat(result.successesByNoticeId.keys).containsExactly(1)
        assertThat(result.diagnosticsByNoticeId.getValue(1).status).isEqualTo(HAS_ROWS)
        assertThat(result.diagnosticsByNoticeId.getValue(2).status).isEqualTo(FETCH_FAILED)
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, HAS_ROWS).containsEntry(2L, FETCH_FAILED)
    }

    @Test
    fun `미귀속 실패가 UNKNOWN보다 우선하되 실패 원문의 실제 key를 보존한다`() {
        val result = policy.select(input(response(12, 12, UNKNOWN)).copy(unassignedFailureKeys = listOf(key(10, 10))))
        assertThat(result.diagnosticsByNoticeId.getValue(1).key).isEqualTo(diagnosticKey(10, 10))
        assertThat(result.operationOutcomesByNoticeId).containsEntry(1L, FETCH_FAILED)
    }

    @Test
    fun `미귀속 실패 목록 중복과 동일 원문의 서로 다른 관측 시각은 거절한다`() {
        assertThatThrownBy { policy.select(input().copy(unassignedFailureKeys = listOf(key(10, 10), key(10, 10)))) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { policy.select(input(response(10, 10, HAS_ROWS)).copy(unassignedFailureKeys = listOf(key(10, 11)))) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun input(vararg responses: BidNoticeRestrictionResponseObservation) =
        BidNoticeRestrictionObservationInput(1, at(1), setOf(1), responses.toList())

    private fun response(
        id: Long,
        hour: Int,
        status: BidNoticeEnrichmentStatus,
        group: BidNoticeRestrictionQueryGroup = single(),
        page: Int? = null,
    ) = BidNoticeRestrictionResponseObservation(key(id, hour), group, page, mapOf(1L to status))

    private fun single() =
        BidNoticeRestrictionQueryGroup(BidNoticeRestrictionQueryScope.BID_NOTICE, "CONSTRUCTION", "REGISTERED", 1, null, null, 100)

    private fun window() =
        BidNoticeRestrictionQueryGroup(BidNoticeRestrictionQueryScope.WINDOW, "CONSTRUCTION", "REGISTERED", null, at(0), at(23), 100)

    private fun key(
        id: Long,
        hour: Int,
    ) = BidNoticeRestrictionObservationKey(at(hour), id)

    private fun diagnosticKey(
        id: Long,
        hour: Int,
    ) = BidNoticeRestrictionDiagnosticKey(at(hour), BidNoticeRestrictionObservationKind.FETCHED, id, 1)

    private fun at(hour: Int): Instant = Instant.parse("2026-09-11T00:00:00Z").plusSeconds(hour * 3600L)
}
