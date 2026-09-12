package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPage
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageGroupSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeClaimBindingResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressLeaseResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressValidity
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.common.CommonResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.JsonTest
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

@JsonTest
class NaraRangeAttemptResponseTest {
    @Autowired private lateinit var json: JsonMapper
    private val now = Instant.parse("9998-12-30T00:00:00.999999Z")
    private val start = Instant.parse("9998-12-29T15:00:00Z")
    private val groups =
        NaraSourceOperation.entries.sortedBy { it.name }.flatMap { source ->
            listOf(NaraBidNoticeQueryType.CHANGED_AT, NaraBidNoticeQueryType.REGISTERED_AT).map { NaraCollectionCoverageGroup(source, it) }
        }
    private val plan = NaraCollectionCoveragePlan(1, start, start.plusSeconds(1800), 1000, groups.toSet())

    private fun result(maximumPages: Boolean = true) =
        NaraRangeAttemptProgressResult(
            Long.MAX_VALUE,
            Long.MAX_VALUE,
            Long.MAX_VALUE,
            Int.MAX_VALUE,
            "x".repeat(250),
            NaraRangeAttemptStatus.CLAIMED,
            NaraRangeTargetStatus.RUNNING,
            true,
            plan,
            now,
            now.plusSeconds(3600),
            Long.MAX_VALUE,
            NaraRangeClaimBindingResult(UUID.randomUUID(), Long.MAX_VALUE, now, now.plusSeconds(120), now.plusSeconds(1800)),
            NaraRangeProgressLeaseResult(now.plusSeconds(180), Long.MAX_VALUE, UUID.randomUUID(), now.plusSeconds(60), null),
            NaraRangeProgressValidity.VALID,
            now,
            NaraRangeAcceptedPageSnapshot(
                Long.MAX_VALUE,
                plan,
                NaraCollectionRunOperationStatus.PARTIALLY_FAILED,
                groups.map { group ->
                    NaraRangeAcceptedPageGroupSnapshot(
                        group,
                        (if (maximumPages) 1..10000 else IntRange.EMPTY).map {
                            NaraRangeAcceptedPage(it, Long.MAX_VALUE, 1000, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
                        },
                    )
                },
            ),
        )

    @Test fun `final CommonResponse sixty thousand pages stays below eight MiB with exact identity strings`() {
        val bytes = json.writeValueAsBytes(CommonResponse.success(result().toResponse()))
        assertThat(bytes.size).isLessThanOrEqualTo(8 * 1024 * 1024)
        val tree = json.readTree(bytes)["data"]
        for (name in listOf("requestId", "targetId", "attemptId")) {
            assertThat(tree[name].isString).isTrue()
            assertThat(tree[name].asText()).isEqualTo(Long.MAX_VALUE.toString())
        }
        assertThat(tree["runId"].isNumber).isTrue()
        assertThat(tree["claim"]["generation"].asText()).isEqualTo(Long.MAX_VALUE.toString())
        assertThat(tree["claim"].has("leaseExpiresAt")).isTrue()
        assertThat(tree["claim"].has("initialLeaseExpiresAt")).isFalse()
        assertThat(tree["lease"]["lastRenewalSequence"].asText()).isEqualTo(Long.MAX_VALUE.toString())
        assertThat(tree["lease"].has("nextRenewalSequence")).isTrue()
        assertThat(tree["lease"]["nextRenewalSequence"].isNull).isTrue()
        assertThat(tree["acceptedPageSnapshot"]["groups"].sumOf { it["pages"].size() }).isEqualTo(60000)
        assertThat(String(bytes)).doesNotContain("requestKey", "payloadJson", "rowIdentities", "resetWatermarks", "collectionRunKey")
        println("bound-progress final CommonResponse maximum bytes=${bytes.size}, pages=60000")
    }

    @Test fun `prepared null keys and zero renewal sequence are explicit`() {
        val original = result(maximumPages = false)
        val prepared =
            original.copy(
                attemptStatus = NaraRangeAttemptStatus.PREPARED,
                targetStatus = NaraRangeTargetStatus.QUEUED,
                runId = null,
                claim = null,
                lease = null,
                acceptedPageSnapshot = null,
                currentValidity = NaraRangeProgressValidity.NOT_CLAIMED,
            )
        val tree = json.readTree(json.writeValueAsBytes(CommonResponse.success(prepared.toResponse())))["data"]
        for (key in listOf("runId", "claim", "lease", "acceptedPageSnapshot")) {
            assertThat(tree.has(key)).isTrue()
            assertThat(tree[key].isNull).isTrue()
        }
        val initial =
            original.copy(
                lease = NaraRangeProgressLeaseResult(now.plusSeconds(120), 0, null, null, 1),
                acceptedPageSnapshot =
                    original.acceptedPageSnapshot!!.copy(
                        groups = groups.map { NaraRangeAcceptedPageGroupSnapshot(it, emptyList()) },
                    ),
            )
        val lease = json.readTree(json.writeValueAsBytes(CommonResponse.success(initial.toResponse())))["data"]["lease"]
        assertThat(lease["lastRenewalSequence"].asText()).isEqualTo("0")
        assertThat(lease["nextRenewalSequence"].asText()).isEqualTo("1")
        for (key in listOf("lastRenewalKey", "lastRenewedAt")) {
            assertThat(lease.has(key)).isTrue()
            assertThat(lease[key].isNull).isTrue()
        }
    }

    @Test fun `final response UTC timestamps preserve zero millisecond microsecond and nanosecond precision`() {
        val original = result(maximumPages = false)
        for (wire in listOf(
            "2026-09-10T00:00:00Z",
            "2026-09-10T00:00:00.123Z",
            "2026-09-10T00:00:00.123456Z",
            "2026-09-10T00:00:00.123456789Z",
            "2026-09-10T00:00:00.000000001Z",
            "2026-09-10T00:00:00.000001001Z",
        )) {
            val at = Instant.parse(wire)
            val response = original.copy(asOf = at).toResponse()
            val tree = json.readTree(json.writeValueAsBytes(CommonResponse.success(response)))["data"]
            assertThat(tree["asOf"].asText()).isEqualTo(wire)
            assertThat(Instant.parse(tree["asOf"].asText())).isEqualTo(at)
            assertThat(tree["coveragePlan"]["windowStart"].asText()).endsWith("Z")
            assertThat(tree["claim"]["leaseExpiresAt"].asText()).endsWith("Z")
        }
    }

    @Test fun `write small valid bound wire fixtures from actual configured JsonMapper`() {
        val at = Instant.parse("2026-09-10T00:00:00.000001001Z")
        val storedAt = Instant.parse("2026-09-10T00:00:00.000001Z")
        // 소비자 논리 owner는 DAG mate_range_attempt_13 / task collect_window / map -1이며 try_number는 포함하지 않는다.
        val key = UUID.fromString("469c8759-dbbd-5c3c-8043-42c6030486f6")
        // 같은 owner의 attempt 13 / generation 1 / sequence 1 갱신 key다. HTTP는 형식만 검사한다.
        val renewalKey = UUID.fromString("281d69fd-3ea9-5561-882d-44da46fc9f79")
        val source = NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
        val plan =
            NaraCollectionCoveragePlan(
                1,
                Instant.parse("2026-09-09T15:00:00Z"),
                Instant.parse("2026-09-09T15:30:00Z"),
                100,
                setOf(source),
            )
        val claim = NaraRangeClaimBindingResult(key, 1, storedAt, storedAt.plusSeconds(120), storedAt.plusSeconds(1800))
        val bound =
            NaraRangeAttemptResult(
                9,
                11,
                13,
                1,
                "mate_range_attempt_13",
                plan,
                NaraRangeAttemptStatus.CLAIMED,
                17,
                storedAt.minusSeconds(60),
                storedAt.plusSeconds(604800),
                claim,
                NaraRangeClaimValidity.VALID,
                at,
                claim.leaseExpiresAt,
            )
        val progress =
            NaraRangeAttemptProgressResult(
                9,
                11,
                13,
                1,
                bound.dagRunId,
                NaraRangeAttemptStatus.CLAIMED,
                NaraRangeTargetStatus.RUNNING,
                true,
                plan,
                bound.preparedAt,
                bound.queueDeadlineAt,
                17,
                claim,
                NaraRangeProgressLeaseResult(claim.leaseExpiresAt, 0, null, null, 1),
                NaraRangeProgressValidity.VALID,
                at,
                NaraRangeAcceptedPageSnapshot(
                    17,
                    plan,
                    NaraCollectionRunOperationStatus.PENDING,
                    listOf(
                        NaraRangeAcceptedPageGroupSnapshot(
                            source,
                            listOf(NaraRangeAcceptedPage(1, 0, 0, NaraSourcePayloadJobStatus.RECEIVED)),
                        ),
                    ),
                ),
            )
        val prepared =
            progress.copy(
                attemptStatus = NaraRangeAttemptStatus.PREPARED,
                targetStatus = NaraRangeTargetStatus.QUEUED,
                runId = null,
                claim = null,
                lease = null,
                acceptedPageSnapshot = null,
                currentValidity = NaraRangeProgressValidity.NOT_CLAIMED,
            )
        val renewal =
            NaraRangeLeaseRenewalResult(
                13,
                1,
                1,
                renewalKey,
                storedAt.plusSeconds(60),
                storedAt.plusSeconds(180),
                false,
                storedAt.plusSeconds(180),
                NaraRangeLeaseCurrentValidity.VALID,
                at.plusSeconds(60),
            )
        val fixtures =
            mapOf(
                "claim.json" to bound.toResponse(),
                "prepared-progress.json" to prepared.toResponse(),
                "claimed-progress.json" to progress.toResponse(),
                "renewal.json" to renewal.toResponse(),
            )
        val directory = Path.of("build", "tmp", "mat225-bound-wire")
        Files.createDirectories(directory)
        fixtures.forEach { (name, response) ->
            val bytes = json.writeValueAsBytes(CommonResponse.success(response))
            Files.write(directory.resolve(name), bytes)
            val tree = json.readTree(Files.readAllBytes(directory.resolve(name)))
            assertThat(tree["isSuccess"].asBoolean()).isTrue()
            assertThat(tree["data"]["attemptId"].asText()).isEqualTo("13")
            if (name == "claim.json" || name == "claimed-progress.json") {
                assertThat(tree["data"]["claim"]["claimKey"].asText()).isEqualTo("469c8759-dbbd-5c3c-8043-42c6030486f6")
            }
            if (name == "renewal.json") {
                assertThat(tree["data"]["renewalKey"].asText()).isEqualTo("281d69fd-3ea9-5561-882d-44da46fc9f79")
            }
            assertThat(bytes.size).isLessThan(5000)
        }
        println("small dummy bound wire fixtures=${directory.toAbsolutePath()}, count=4")
    }
}
