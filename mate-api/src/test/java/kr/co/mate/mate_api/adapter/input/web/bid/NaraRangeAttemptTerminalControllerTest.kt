package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** 실제 Security/MVC/공통 응답을 사용한다. SQL 원자성은 integration에서 검증한다. */
@WebMvcTest(
    NaraRangeAttemptController::class,
    properties = [
        "mate.internal-api.ingestion-token=mat225-terminal-test-only", "mate.internal-api.token-required=true",
    ],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraRangeAttemptTerminalControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var claim: NaraRangeAttemptClaimUseCase

    @MockitoBean private lateinit var renewal: NaraRangeLeaseRenewalUseCase

    @MockitoBean private lateinit var progress: NaraRangeAttemptProgressUseCase

    @MockitoBean private lateinit var terminal: NaraRangeAttemptTerminalUseCase
    private val requestId = 9_007_199_254_740_993L
    private val targetId = 9_007_199_254_740_995L
    private val owner =
        NaraRangeWriteOwnership(
            Long.MAX_VALUE,
            42,
            UUID.fromString("11000000-0000-4000-8000-000000000001"),
            Long.MAX_VALUE,
        )
    private val path = "/internal/v1/nara/range-collection/attempts/${owner.attemptId}/terminal"
    private val now = Instant.parse("2026-09-11T00:00:00.123456Z")
    private val group =
        NaraCollectionCoverageGroup(
            NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            NaraBidNoticeQueryType.REGISTERED_AT,
        )
    private val groupJson =
        """{"sourceOperation":"${group.sourceOperation}","queryType":"REGISTERED_AT",""" +
            """"failureKind":"SOURCE_RETRIES_EXHAUSTED"}"""

    @Test fun `success preserves large string ids numeric run precision explicit null and replay`() {
        val command = command()
        doReturn(result()).`when`(terminal).terminate(command)
        mvc
            .perform(request(body()))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.targetId").value(targetId.toString()))
            .andExpect(jsonPath("$.data.attemptId").value(Long.MAX_VALUE.toString()))
            .andExpect(jsonPath("$.data.generation").value(Long.MAX_VALUE.toString()))
            .andExpect(jsonPath("$.data.runId").isNumber)
            .andExpect(jsonPath("$.data.runId").value(42))
            .andExpect(jsonPath("$.data.terminalAt").value(now.toString()))
            .andExpect(jsonPath("$.data.replay").value(true))
            .andExpect(jsonPath("$.data.targetStatus").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.groups[0].sourceOperation").value(group.sourceOperation.name))
            .andExpect(jsonPath("$.data.groups[0].queryType").value("REGISTERED_AT"))
            .andExpect(jsonPath("$.data.groups[0].outcome").value("VERIFIED"))
            .andExpect(jsonPath("$.data.groups[0].maxConsecutiveFailureCount").value(0))
            .andExpect(jsonPath("$.data.groups[0].nextEligibleAt").hasJsonPath())
            .andExpect(jsonPath("$.data.groups[0].nextEligibleAt").value(nullValue()))
        verify(terminal).terminate(command)
        verifyNoInteractions(claim, renewal, progress)
    }

    @Test fun `source failure has flat bounded typed group report and backoff timestamp`() {
        val command =
            command().copy(
                outcome = NaraRangeTerminalOutcome.FAILED,
                failedGroups = listOf(NaraRangeFinalGroupFailure(group, NaraRangeFinalFailureKind.SOURCE_RETRIES_EXHAUSTED)),
            )
        val receipt =
            result().receipt.copy(
                outcome = NaraRangeTerminalOutcome.FAILED,
                failedGroups = command.failedGroups,
                targetStatus = NaraRangeTargetStatus.RETRY_WAIT,
                groups = listOf(NaraRangeTerminalGroupResult(group, NaraRangeTerminalGroupOutcome.SOURCE_FAILED, 1, now.plusSeconds(600))),
            )
        doReturn(NaraRangeAttemptTerminalResult(receipt, false)).`when`(terminal).terminate(command)
        mvc
            .perform(request(body("FAILED", groupJson)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.targetStatus").value("RETRY_WAIT"))
            .andExpect(jsonPath("$.data.groups[0].nextEligibleAt").value(now.plusSeconds(600).toString()))
        verify(terminal).terminate(command)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "-1", "01", "+1", " 1", "1.0", "9223372036854775808"])
    fun `noncanonical identity strings never reach usecase`(value: String) {
        for (field in listOf("requestId", "targetId", "generation")) {
            val original =
                when (field) {
                    "requestId" -> requestId
                    "targetId" -> targetId
                    else -> owner.generation
                }
            mvc
                .perform(request(body().replace("\"$field\":\"$original\"", "\"$field\":\"$value\"")))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("NRC001"))
        }
        mvc
            .perform(request(body(), path.replace(owner.attemptId.toString(), value)))
            .andExpect(status().isBadRequest)
        verifyNoInteractions(terminal)
    }

    @Test fun `duplicate overlimit success mixed failures and malformed UUID are rejected`() {
        val invalid =
            listOf(
                body("FAILED", "$groupJson,$groupJson"),
                body("FAILED", List(7) { groupJson }.joinToString(",")),
                body("SUCCEEDED", groupJson),
                body().replace(owner.claimKey.toString(), "1-1-1-1-1"),
                body().replace("\"runId\":42", "\"runId\":0"),
            )
        for (input in invalid) {
            mvc
                .perform(request(input))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("NRC001"))
        }
        verifyNoInteractions(terminal)
    }

    @Test fun `malformed JSON numeric string token and missing required field retain framework safe error`() {
        val invalid =
            listOf(
                "{",
                body().replace("\"requestId\":\"$requestId\"", "\"requestId\":$requestId"),
                body().replace("\"requestId\":\"$requestId\",", ""),
            )
        for (input in invalid) {
            mvc
                .perform(request(input))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
        }
        verifyNoInteractions(terminal)
    }

    @Test fun `public domain errors preserve their status without exposing exception detail`() {
        for ((code, http) in listOf(
            NaraRangeCollectionErrorCode.NOT_FOUND to 404,
            NaraRangeCollectionErrorCode.CLAIM_CONFLICT to 409,
            NaraRangeCollectionErrorCode.INVALID_HISTORY to 409,
            NaraRangeCollectionErrorCode.WRITE_FENCED to 409,
            NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION to 409,
        )) {
            doThrow(MateException(code)).`when`(terminal).terminate(command())
            mvc
                .perform(request(body()))
                .andExpect(status().`is`(http))
                .andExpect(jsonPath("$.code").value(code.code))
        }
    }

    @Test fun `missing authentication never reaches terminal`() {
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isUnauthorized)
        verifyNoInteractions(terminal)
    }

    private fun request(
        input: String,
        uri: String = path,
    ) = post(uri)
        .header("Authorization", "Bearer mat225-terminal-test-only")
        .contentType(MediaType.APPLICATION_JSON)
        .content(input)

    private fun body(
        outcome: String = "SUCCEEDED",
        groups: String = "",
    ) = """{"requestId":"$requestId","targetId":"$targetId","runId":42,"claimKey":"${owner.claimKey}",""" +
        """"generation":"${owner.generation}","outcome":"$outcome","failedGroups":[$groups]}"""

    private fun command() = NaraRangeAttemptTerminalCommand(requestId, targetId, owner, NaraRangeTerminalOutcome.SUCCEEDED, emptyList())

    private fun result() =
        NaraRangeAttemptTerminalResult(
            NaraRangeAttemptTerminal(
                requestId,
                targetId,
                owner,
                NaraRangeTerminalOutcome.SUCCEEDED,
                emptyList(),
                now,
                NaraRangeTargetStatus.SUCCEEDED,
                listOf(NaraRangeTerminalGroupResult(group, NaraRangeTerminalGroupOutcome.VERIFIED, 0, null)),
            ),
            true,
        )
}
