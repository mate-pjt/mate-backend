package kr.co.mate.mate_api.adapter.out.ocr.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import java.util.UUID

/** 원본 문서를 Mate AI에 보내고 통신 실패를 application 실패 의미로 바꾼다. */
@Component
class FastApiCompanyDocumentOcrClient(
    @param:Qualifier("companyDocumentOcrRestClient")
    private val restClient: RestClient,
    private val properties: CompanyDocumentOcrProperties,
    private val responseInterpreter: MateAiCompanyDocumentOcrResponseInterpreter,
) : CompanyDocumentOcrExecutionPort {
    override fun execute(command: CompanyDocumentOcrExecutionCommand): CompanyDocumentOcrExecutionOutcome {
        // 원본을 읽을 주소와 파일 정보를 Mate AI에 보내고 응답을 받는다.
        val response = send(command)

        // 받은 응답이 요청한 파일과 맞고 필수값이 바뀌지 않았는지 확인한 뒤 처리 서비스가 사용할 결과로 바꾼다.
        return responseInterpreter.interpret(response, command)
    }

    /** Mate AI를 호출하고 연결·HTTP·본문 변환 실패를 정해진 실패 의미로 바꾼다. */
    private fun send(command: CompanyDocumentOcrExecutionCommand): MateAiCompanyDocumentOcrResponseInterpreter.Response =
        try {
            restClient
                .post()
                .uri("/internal/v1/ocr-jobs/{ocrJobId}/executions", command.ocrJobId)
                .header(INTERNAL_TOKEN_HEADER, properties.internalToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(OcrRequest.from(command))
                .retrieve()
                .body(MateAiCompanyDocumentOcrResponseInterpreter.Response::class.java)
                ?: throw invalidResponse()
        } catch (_: ResourceAccessException) {
            throw CompanyDocumentOcrExecutionException(
                CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE,
                retryable = true,
            )
        } catch (exception: RestClientResponseException) {
            throw httpFailure(exception)
        } catch (_: RuntimeException) {
            throw invalidResponse()
        }

    /** HTTP 상태가 다시 시도할 수 있는 장애인지 잘못된 응답인지 구분한다. */
    private fun httpFailure(exception: RestClientResponseException): CompanyDocumentOcrExecutionException {
        val retryable = exception.statusCode.value() in RETRYABLE_HTTP_STATUSES || exception.statusCode.is5xxServerError
        val category =
            if (retryable) {
                CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE
            } else {
                CompanyDocumentOcrFailureCategory.INVALID_RESPONSE
            }
        return CompanyDocumentOcrExecutionException(category, retryable)
    }

    private fun invalidResponse() =
        CompanyDocumentOcrExecutionException(
            CompanyDocumentOcrFailureCategory.INVALID_RESPONSE,
            retryable = false,
        )

    private class OcrRequest(
        val ocrJobId: UUID,
        val documentId: UUID,
        val versionId: UUID,
        val attempt: Int,
        val documentType: String,
        val downloadUrl: String,
        val sha256: String,
        val contentType: String,
    ) {
        override fun toString(): String = "OcrRequest(request=[REDACTED], source=[REDACTED])"

        companion object {
            /** 화면에서 쓰는 문서 종류를 Mate AI가 요구하는 사업자등록증명 종류로 보낸다. */
            fun from(command: CompanyDocumentOcrExecutionCommand): OcrRequest =
                OcrRequest(
                    command.ocrJobId,
                    command.documentId,
                    command.versionId,
                    command.attempt,
                    BUSINESS_REGISTRATION_CERTIFICATE,
                    command.downloadUrl,
                    command.sha256,
                    command.contentType,
                )
        }
    }

    private companion object {
        const val INTERNAL_TOKEN_HEADER = "X-Mate-Internal-Token"
        const val BUSINESS_REGISTRATION_CERTIFICATE = "BUSINESS_REGISTRATION_CERTIFICATE"
        val RETRYABLE_HTTP_STATUSES = setOf(408, 429)
    }
}
