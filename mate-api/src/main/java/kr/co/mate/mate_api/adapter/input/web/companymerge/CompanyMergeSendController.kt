package kr.co.mate.mate_api.adapter.input.web.companymerge

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.adapter.input.web.companymerge.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendUseCase
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** 화면에서 본 회차와 revision을 철회 입력으로 받는다. */
data class WithdrawCompanyMergeRoundRequest(
    @field:Positive @field:Schema(description = "현재 사건 revision. 오래된 값은 409.", minimum = "1") val expectedRevision: Long,
)

/** 재발송의 명시적 버튼 요청을 식별한다. 같은 키와 같은 내용은 추가 발송하지 않는다. */
data class ResendCompanyMergeRoundRequest(
    @field:Positive val expectedRevision: Long,
    @field:Schema(description = "한 번의 재발송 의도를 식별하는 UUID. 재시도에서는 동일 값을 사용한다.") val commandId: UUID,
    @field:Size(max = 1000) val message: String? = null,
)

/** 발신 측 회차 명령만 제공하며 수신자의 제안 거절과 구분한다. */
@Validated
@RestController
class CompanyMergeSendController(
    private val sends: CompanyMergeSendUseCase,
) {
    /**
     * 검토 신청 철회 JSON을 application 명령으로 전달한다.
     * @param principal 인증된 계정
     * @param companyId 발신 회사 식별값
     * @param caseId 기존 사건 식별값
     * @param roundId 화면에서 확인한 발송 회차
     * @param body revision
     * @return HTTP 200 no-store 사건 응답. 권한 없음 403, 사건 없음 404, revision/상태 충돌 409
     */
    @Operation(
        summary = "검토 신청 철회",
        description = "현재 발신 회사의 활성 담당자 권한을 검증합니다. 실제 검토 결정 전 신청 또는 응답·마감 전 제안만 철회합니다. 과거 제안을 자동 복원하지 않습니다. revision 또는 회차 상태 충돌은 409입니다.",
    )
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/request-rounds/{roundId}/withdrawals")
    fun withdrawRequest(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @PathVariable @Positive roundId: Long,
        @Valid @RequestBody body: WithdrawCompanyMergeRoundRequest,
    ) = ResponseEntity
        .ok()
        .cacheControl(
            CacheControl.noStore(),
        ).body(
            CommonResponse.success(
                sends
                    .withdraw(
                        CompanyMergeSendCommand(
                            principal.accountId,
                            companyId,
                            caseId,
                            roundId,
                            body.expectedRevision,
                            CompanyMergeSendKind.REQUEST,
                        ),
                    ).toResponse(),
            ),
        )

    /**
     * 검토 신청 재발송 JSON을 application 명령으로 전달한다.
     * @param principal 인증된 계정
     * @param companyId 발신 회사 식별값
     * @param caseId 기존 사건 식별값
     * @param roundId 화면에서 확인한 발송 회차
     * @param body revision과 명시 재발송 키·메시지
     * @return HTTP 200 no-store 사건 응답. 권한 없음 403, 사건 없음 404, revision/상태 충돌 409
     */
    @Operation(
        summary = "검토 신청 재발송",
        description =
            "철회된 마지막 회차만 원래 마감 미만에 재발송합니다. 기한을 늘리지 않습니다. " +
                "같은 commandId/내용의 재시도는 추가 회차·알림이 없습니다. " +
                "과거 제안을 자동 복원하지 않습니다. revision 또는 회차 상태 충돌은 409입니다.",
    )
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/request-rounds/{roundId}/resends")
    fun resendRequest(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @PathVariable @Positive roundId: Long,
        @Valid @RequestBody body: ResendCompanyMergeRoundRequest,
    ) = ResponseEntity
        .ok()
        .cacheControl(
            CacheControl.noStore(),
        ).body(
            CommonResponse.success(
                sends
                    .resend(
                        CompanyMergeSendCommand(
                            principal.accountId,
                            companyId,
                            caseId,
                            roundId,
                            body.expectedRevision,
                            CompanyMergeSendKind.REQUEST,
                            body.commandId,
                            body.message,
                        ),
                    ).toResponse(),
            ),
        )

    /**
     * 최초 제안 철회 JSON을 application 명령으로 전달한다.
     * @param principal 인증된 계정
     * @param companyId 발신 회사 식별값
     * @param caseId 기존 사건 식별값
     * @param roundId 화면에서 확인한 발송 회차
     * @param body revision
     * @return HTTP 200 no-store 사건 응답. 권한 없음 403, 사건 없음 404, revision/상태 충돌 409
     */
    @Operation(
        summary = "최초 제안 철회",
        description = "현재 발신 회사의 활성 담당자 권한을 검증합니다. 실제 검토 결정 전 신청 또는 응답·마감 전 제안만 철회합니다. 과거 제안을 자동 복원하지 않습니다. revision 또는 회차 상태 충돌은 409입니다.",
    )
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/proposal-rounds/{roundId}/withdrawals")
    fun withdrawProposal(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @PathVariable @Positive roundId: Long,
        @Valid @RequestBody body: WithdrawCompanyMergeRoundRequest,
    ) = ResponseEntity
        .ok()
        .cacheControl(
            CacheControl.noStore(),
        ).body(
            CommonResponse.success(
                sends
                    .withdraw(
                        CompanyMergeSendCommand(
                            principal.accountId,
                            companyId,
                            caseId,
                            roundId,
                            body.expectedRevision,
                            CompanyMergeSendKind.PROPOSAL,
                        ),
                    ).toResponse(),
            ),
        )

    /**
     * 최초 제안 재발송 JSON을 application 명령으로 전달한다.
     * @param principal 인증된 계정
     * @param companyId 발신 회사 식별값
     * @param caseId 기존 사건 식별값
     * @param roundId 화면에서 확인한 발송 회차
     * @param body revision과 명시 재발송 키·메시지
     * @return HTTP 200 no-store 사건 응답. 권한 없음 403, 사건 없음 404, revision/상태 충돌 409
     */
    @Operation(
        summary = "최초 제안 재발송",
        description =
            "철회된 마지막 회차만 원래 마감 미만에 재발송합니다. 기한을 늘리지 않습니다. " +
                "같은 commandId/내용의 재시도는 추가 회차·알림이 없습니다. " +
                "과거 제안을 자동 복원하지 않습니다. revision 또는 회차 상태 충돌은 409입니다.",
    )
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/proposal-rounds/{roundId}/resends")
    fun resendProposal(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @PathVariable @Positive roundId: Long,
        @Valid @RequestBody body: ResendCompanyMergeRoundRequest,
    ) = ResponseEntity
        .ok()
        .cacheControl(
            CacheControl.noStore(),
        ).body(
            CommonResponse.success(
                sends
                    .resend(
                        CompanyMergeSendCommand(
                            principal.accountId,
                            companyId,
                            caseId,
                            roundId,
                            body.expectedRevision,
                            CompanyMergeSendKind.PROPOSAL,
                            body.commandId,
                            body.message,
                        ),
                    ).toResponse(),
            ),
        )
}
