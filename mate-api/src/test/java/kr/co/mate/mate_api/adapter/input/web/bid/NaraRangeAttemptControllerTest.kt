package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeClaimBindingResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeProgressValidity
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** 실제 인증 체인과 MVC 경계를 검증한다. 저장·잠금·갱신 정책은 mock use case로 증명하지 않는다. */
@WebMvcTest(
    NaraRangeAttemptController::class,
    properties = ["mate.internal-api.ingestion-token=mat225-attempt-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraRangeAttemptControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var claimUseCase: NaraRangeAttemptClaimUseCase

    @MockitoBean private lateinit var renewalUseCase: NaraRangeLeaseRenewalUseCase

    @MockitoBean private lateinit var progressUseCase: NaraRangeAttemptProgressUseCase

    @MockitoBean private lateinit var terminalUseCase: NaraRangeAttemptTerminalUseCase

    private val requestId = 9_007_199_254_740_993L
    private val targetId = 9_007_199_254_740_995L
    private val attemptId = Long.MAX_VALUE
    private val path = "/internal/v1/nara/range-collection/attempts/$attemptId"
    private val dagRunId = "mat225-dummy-run"
    private val claimKey = UUID.fromString("11000000-0000-4000-8000-000000000001")
    private val renewalKey = UUID.fromString("22000000-0000-4000-8000-000000000002")
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val plan =
        NaraCollectionCoveragePlan(
            1,
            now.minusSeconds(1800),
            now,
            100,
            setOf(NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)),
        )

    @Test
    fun claim_exactIdentityAndInitialLeaseArePreserved() {
        doReturn(claimResult()).`when`(claimUseCase).claim(claimCommand())
        mvc
            .perform(postJson("$path/claim", claimBody()))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.targetId").value(targetId.toString()))
            .andExpect(jsonPath("$.data.attemptId").value(attemptId.toString()))
            .andExpect(jsonPath("$.data.runId").isNumber)
            .andExpect(jsonPath("$.data.runId").value(42))
            .andExpect(jsonPath("$.data.claim.generation").value(Long.MAX_VALUE.toString()))
            .andExpect(jsonPath("$.data.claim.leaseExpiresAt").value(now.plusSeconds(60).toString()))
            .andExpect(jsonPath("$.data.currentLeaseExpiresAt").value(now.plusSeconds(120).toString()))
            .andExpect(jsonPath("$.data.asOf").value(now.toString()))
        verify(claimUseCase).claim(claimCommand())
        verifyNoMoreInteractions(claimUseCase)
        verifyNoInteractions(renewalUseCase, progressUseCase)
    }

    @Test
    fun renewal_replayKeepsOriginalGrantAndExpiredCurrentState() {
        doReturn(
            NaraRangeLeaseRenewalResult(
                attemptId,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                renewalKey,
                now.minusSeconds(120),
                now.minusSeconds(60),
                true,
                now.minusSeconds(60),
                NaraRangeLeaseCurrentValidity.LEASE_EXPIRED,
                now,
            ),
        ).`when`(renewalUseCase)
            .renew(renewalCommand())
        mvc
            .perform(postJson("$path/lease-renewals", renewalBody()))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.attemptId").value(attemptId.toString()))
            .andExpect(jsonPath("$.data.generation").value(Long.MAX_VALUE.toString()))
            .andExpect(jsonPath("$.data.renewalSequence").value(Long.MAX_VALUE.toString()))
            .andExpect(jsonPath("$.data.renewalKey").value(renewalKey.toString()))
            .andExpect(jsonPath("$.data.replay").value(true))
            .andExpect(jsonPath("$.data.grantedLeaseExpiresAt").value(now.minusSeconds(60).toString()))
            .andExpect(jsonPath("$.data.currentLeaseExpiresAt").value(now.minusSeconds(60).toString()))
            .andExpect(jsonPath("$.data.currentValidity").value("LEASE_EXPIRED"))
        verify(renewalUseCase).renew(renewalCommand())
        verifyNoMoreInteractions(renewalUseCase)
        verifyNoInteractions(claimUseCase, progressUseCase)
    }

    @Test
    fun progress_preparedRetainsExplicitNullsWithoutWriteDelegation() {
        doReturn(preparedResult()).`when`(progressUseCase).getProgress(progressQuery())
        val result =
            mvc
                .perform(authenticated(progressRequest()))
                .andExpect(status().isOk)
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.data.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.data.currentValidity").value("NOT_CLAIMED"))
                .andExpect(jsonPath("$.data.attemptStatus").value("PREPARED"))
                .andExpect(jsonPath("$.data.coveragePlan.windowEndExclusive").value(now.toString()))
        listOf("runId", "claim", "lease", "acceptedPageSnapshot").forEach {
            result.andExpect(jsonPath("$.data.$it").hasJsonPath()).andExpect(jsonPath("$.data.$it").value(nullValue()))
        }
        verify(progressUseCase).getProgress(progressQuery())
        verifyNoMoreInteractions(progressUseCase)
        verifyNoInteractions(claimUseCase, renewalUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "-1", "+1", "01", " 1", "1.0", "1e1", "9223372036854775808", ""])
    fun nonCanonicalLongStringsNeverReachUseCases(value: String) {
        listOf("requestId", "targetId").forEach { field ->
            reject(
                postJson(
                    "$path/claim",
                    claimBody().replace("\"$field\":\"${if (field == "requestId") requestId else targetId}\"", "\"$field\":\"$value\""),
                ),
                "NRC001",
            )
        }
        listOf("generation", "renewalSequence").forEach { field ->
            reject(
                postJson("$path/lease-renewals", renewalBody().replace("\"$field\":\"${Long.MAX_VALUE}\"", "\"$field\":\"$value\"")),
                "NRC001",
            )
        }
        reject(authenticated(get("$path/progress").param("requestId", value).param("targetId", targetId.toString())), "NRC001")
        verifyNoInteractions(claimUseCase, renewalUseCase, progressUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "01", "-1", "9223372036854775808"])
    fun invalidPathIdNeverReachesUseCases(value: String) {
        val invalidPath = "/internal/v1/nara/range-collection/attempts/$value"
        reject(postJson("$invalidPath/claim", claimBody()), "NRC001")
        reject(postJson("$invalidPath/lease-renewals", renewalBody()), "NRC001")
        reject(
            authenticated(get("$invalidPath/progress").param("requestId", requestId.toString()).param("targetId", targetId.toString())),
            "NRC001",
        )
        verifyNoInteractions(claimUseCase, renewalUseCase, progressUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["1", "true", "null", "{}", "[]"])
    fun nonStringJsonTokensUseExistingBindingError(value: String) {
        reject(postJson("$path/claim", claimBody().replace("\"requestId\":\"$requestId\"", "\"requestId\":$value")), "C001")
        reject(
            postJson(
                "$path/lease-renewals",
                renewalBody().replace("\"renewalSequence\":\"${Long.MAX_VALUE}\"", "\"renewalSequence\":$value"),
            ),
            "C001",
        )
        verifyNoInteractions(claimUseCase, renewalUseCase, progressUseCase)
    }

    @Test
    fun missingRequiredFieldsAndBrokenJsonUseExistingBindingError() {
        listOf("{}", "{").forEach { body ->
            reject(postJson("$path/claim", body), "C001")
            reject(postJson("$path/lease-renewals", body), "C001")
        }
        reject(authenticated(get("$path/progress").param("requestId", requestId.toString())), "NRC001")
        verifyNoInteractions(claimUseCase, renewalUseCase, progressUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["not-a-uuid", "1-1-1-1-1", ""])
    fun invalidUuidStringsNeverReachUseCases(value: String) {
        reject(postJson("$path/claim", claimBody().replace(claimKey.toString(), value)), "NRC001")
        reject(postJson("$path/lease-renewals", renewalBody().replace(renewalKey.toString(), value)), "NRC001")
        verifyNoInteractions(claimUseCase, renewalUseCase, progressUseCase)
    }

    @ParameterizedTest
    @EnumSource(
        value = NaraRangeCollectionErrorCode::class,
        names = [
            "DISABLED", "NOT_FOUND", "INVALID_HISTORY", "CLAIM_CONFLICT", "QUEUE_DEADLINE_EXCEEDED",
            "RENEWAL_CONFLICT", "LEASE_NOT_RENEWABLE",
        ],
    )
    fun applicationErrorsPreservePublicStatusAndSafeMessage(error: NaraRangeCollectionErrorCode) {
        doThrow(MateException(error)).`when`(claimUseCase).claim(claimCommand())
        mvc
            .perform(postJson("$path/claim", claimBody()))
            .andExpect(status().`is`(error.httpStatus.value()))
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value(error.code))
            .andExpect(jsonPath("$.message").value(error.message))
            .andExpect(jsonPath("$.data").doesNotExist())
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Bearer invalid-test-only"])
    fun missingOrInvalidCredentialsBlockAllEndpoints(authorization: String) {
        listOf(
            post("$path/claim").contentType(MediaType.APPLICATION_JSON).content(claimBody()),
            post("$path/lease-renewals").contentType(MediaType.APPLICATION_JSON).content(renewalBody()),
            progressRequest(),
        ).forEach {
            if (authorization.isNotEmpty()) it.header("Authorization", authorization)
            mvc.perform(it).andExpect(status().isUnauthorized)
        }
        verifyNoInteractions(claimUseCase, renewalUseCase, progressUseCase)
    }

    private fun reject(
        request: MockHttpServletRequestBuilder,
        code: String,
    ) {
        mvc
            .perform(
                request,
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value(code))
    }

    private fun authenticated(request: MockHttpServletRequestBuilder) = request.header("Authorization", "Bearer mat225-attempt-test-only")

    private fun postJson(
        path: String,
        body: String,
    ) = authenticated(post(path).contentType(MediaType.APPLICATION_JSON).content(body))

    private fun progressRequest() = get("$path/progress").param("requestId", requestId.toString()).param("targetId", targetId.toString())

    private fun claimBody() = """{"requestId":"$requestId","targetId":"$targetId","dagRunId":"$dagRunId","claimKey":"$claimKey"}"""

    private fun renewalBody() =
        claimBody().dropLast(1) + ""","generation":"${Long.MAX_VALUE}","renewalSequence":"${Long.MAX_VALUE}","renewalKey":"$renewalKey"}"""

    private fun claimCommand() = NaraRangeAttemptClaimCommand(requestId, targetId, attemptId, dagRunId, claimKey)

    private fun renewalCommand() =
        NaraRangeLeaseRenewalCommand(requestId, targetId, attemptId, dagRunId, claimKey, Long.MAX_VALUE, Long.MAX_VALUE, renewalKey)

    private fun progressQuery() = NaraRangeAttemptProgressQuery(requestId, targetId, attemptId)

    private fun claimResult() =
        NaraRangeAttemptResult(
            requestId,
            targetId,
            attemptId,
            1,
            dagRunId,
            plan,
            NaraRangeAttemptStatus.CLAIMED,
            42,
            now.minusSeconds(30),
            now.plusSeconds(300),
            NaraRangeClaimBindingResult(claimKey, Long.MAX_VALUE, now, now.plusSeconds(60), now.plusSeconds(600)),
            NaraRangeClaimValidity.VALID,
            now,
            now.plusSeconds(120),
        )

    private fun preparedResult() =
        NaraRangeAttemptProgressResult(
            requestId,
            targetId,
            attemptId,
            1,
            dagRunId,
            NaraRangeAttemptStatus.PREPARED,
            NaraRangeTargetStatus.QUEUED,
            true,
            plan,
            now,
            now.plusSeconds(300),
            null,
            null,
            null,
            NaraRangeProgressValidity.NOT_CLAIMED,
            now,
            null,
        )
}
