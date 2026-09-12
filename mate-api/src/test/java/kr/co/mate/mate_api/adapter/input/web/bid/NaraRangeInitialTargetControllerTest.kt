package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetPhase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationCommand
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(
    NaraRangeInitialTargetController::class,
    properties = ["mate.internal-api.ingestion-token=coverage-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraRangeInitialTargetControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var useCase: NaraRangeInitialTargetUseCase
    private val key = "11000000-0000-4000-8000-000000000001"
    private val body = """{"requestId":"1","targetId":"2","runId":4,"claimKey":"$key","generation":"1"}"""
    private val path = "/internal/v1/nara/range-collection/attempts/3/initial-targets/"

    @Test fun `each phase forwards its owner and preserves zero selected blocked snapshot`() {
        for (phase in NaraRangeInitialTargetPhase.entries) {
            val operation =
                if (phase == NaraRangeInitialTargetPhase.BID_RESULT_SUMMARY) {
                    NaraCollectionRunOperation.BID_RESULT
                } else {
                    NaraCollectionRunOperation.BASE_AMOUNT
                }
            val command =
                NaraRangeInitialTargetCommand(
                    NaraRangeOperationCommand(
                        1,
                        2,
                        NaraRangeWriteOwnership(3, 4, UUID.fromString(key), 1),
                        operation,
                    ),
                    phase,
                )
            val at = OffsetDateTime.parse("2026-09-01T00:00:00Z")
            doReturn(NaraRangeInitialTargetResult(4, operation, phase, at, 0, 1, emptyList(), true)).`when`(useCase).create(command)
            mvc
                .perform(
                    post(path + phase.name)
                        .header("Authorization", "Bearer coverage-test-only")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isOk)
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.operation").value(operation.name))
                .andExpect(jsonPath("$.data.phase").value(phase.name))
                .andExpect(jsonPath("$.data.selectedTargetCount").value(0))
                .andExpect(jsonPath("$.data.blockedNoticeCount").value(1))
                .andExpect(jsonPath("$.data.targets").isEmpty)
                .andExpect(jsonPath("$.data.duplicate").value(true))
            verify(useCase).create(command)
        }
    }

    @Test fun `unknown phase numeric identity and missing authentication never create a snapshot`() {
        mvc
            .perform(post(path + "BASE_AMOUNT").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized)
        mvc
            .perform(
                post(path + "UNKNOWN")
                    .header("Authorization", "Bearer coverage-test-only")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body),
            ).andExpect(status().isBadRequest)
        mvc
            .perform(
                post(path + "BASE_AMOUNT")
                    .header("Authorization", "Bearer coverage-test-only")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body.replace("\"requestId\":\"1\"", "\"requestId\":1")),
            ).andExpect(status().isBadRequest)
        verifyNoInteractions(useCase)
    }
}
