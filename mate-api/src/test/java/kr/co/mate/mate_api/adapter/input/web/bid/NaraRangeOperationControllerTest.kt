package kr.co.mate.mate_api.adapter.input.web.bid
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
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
import java.util.UUID

@WebMvcTest(
    NaraRangeOperationController::class,
    properties = ["mate.internal-api.ingestion-token=coverage-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraRangeOperationControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var useCase: NaraRangeOperationUseCase
    private val key = "11000000-0000-4000-8000-000000000001"
    private val body = """{"requestId":"1","targetId":"2","runId":4,"claimKey":"$key","generation":"1"}"""
    private val path = "/internal/v1/nara/range-collection/attempts/3/operations/LICENSE_LIMIT/"
    private val command =
        NaraRangeOperationCommand(
            1,
            2,
            NaraRangeWriteOwnership(3, 4, UUID.fromString(key), 1),
            NaraCollectionRunOperation.LICENSE_LIMIT,
        )

    @Test fun `completion and failure preserve typed owner and operation results without claiming whole attempt success`() {
        doReturn(
            NaraCollectionRunOperationCompleteResult(
                4,
                NaraCollectionRunStatus.RUNNING,
                command.operation,
                NaraCollectionRunOperationStatus.COMPLETED,
                1,
                0,
                1,
                0,
                null,
                null,
                false,
            ),
        ).`when`(useCase).complete(command)
        mvc
            .perform(
                post(path + "completions")
                    .header("Authorization", "Bearer coverage-test-only")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body),
            ).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.runStatus").value("RUNNING"))
            .andExpect(jsonPath("$.data.operationStatus").value("COMPLETED"))
            .andExpect(jsonPath("$.data.noRowsCount").value(1))
        verify(useCase).complete(command)
        val failure = NaraRangeOperationFailureCommand(command, "SOURCE_TIMEOUT", "bounded source failure")
        doReturn(
            NaraCollectionRunOperationFailureResult(
                4,
                NaraCollectionRunStatus.RUNNING,
                command.operation,
                NaraCollectionRunOperationStatus.FAILED,
                emptyList(),
                emptyList(),
                true,
            ),
        ).`when`(useCase).fail(failure)
        mvc
            .perform(
                post(path + "failures")
                    .header("Authorization", "Bearer coverage-test-only")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        body.dropLast(1) +
                            ""","errorCode":"SOURCE_TIMEOUT","errorMessage":"bounded source failure"}""",
                    ),
            ).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.operationStatus").value("FAILED"))
            .andExpect(jsonPath("$.data.duplicate").value(true))
        verify(useCase).fail(failure)
    }

    @Test fun `unauthenticated and malformed operation reports never invoke application`() {
        mvc
            .perform(post(path + "completions").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized)
        for (invalidBody in listOf(
            body.replace("\"generation\":\"1\"", "\"generation\":\"0\""),
            body.replace("\"requestId\":\"1\"", "\"requestId\":1"),
        )) {
            mvc
                .perform(
                    post(path + "completions")
                        .header("Authorization", "Bearer coverage-test-only")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody),
                ).andExpect(status().isBadRequest)
        }
        verifyNoInteractions(useCase)
    }
}
