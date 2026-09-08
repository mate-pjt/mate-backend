package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.security.MessageDigest

/** 명령 identity는 제출 payload로 고정해 현재 대상이 바뀌어도 같은 key 재시도를 재생성하지 않는다. */
internal object CompanyMembershipChangeCommandIdentity {
    /**
     * 종류별 입력 누락·추가 필드·중복 leaf를 차단한 뒤 정렬된 코드로 같은 제출 내용을 식별한다.
     * @param command 제출된 원 명령. 대상의 현재 값과 합치기 전 입력이다
     * @return 목록 순서와 무관하고 항목 경계가 분명한 SHA-256 fingerprint
     * @throws MateException 종류별 payload 구조·ID·version이 유효하지 않은 경우
     */
    fun create(command: CreateCompanyMembershipChangeRequestCommand): String {
        if (command.actorAccountId <= 0 ||
            command.membershipId <= 0 ||
            command.expectedMembershipVersion <= 0 ||
            (command.positionId != null && command.positionId <= 0)
        ) {
            invalid()
        }
        val positionRequired =
            command.kind == CompanyMembershipChangeKind.POSITION || command.kind == CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
        val permissionsRequired =
            command.kind == CompanyMembershipChangeKind.PERMISSIONS || command.kind == CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
        if (positionRequired != (command.positionId != null) || permissionsRequired != (command.permissionCodes != null)) invalid()
        command.permissionCodes?.let { if (it.size != it.distinct().size || it.any(String::isBlank)) invalid() }
        // 현재 catalog 검증은 신규 제안 작성에만 적용한다. 과거 key 재시도는 당시 제출 코드를 그대로 식별한다.
        return digest(
            listOf(
                "CREATE",
                command.membershipId.toString(),
                command.expectedMembershipVersion.toString(),
                command.kind.name,
                command.positionId?.toString() ?: "-",
                command.permissionCodes?.sorted()?.joinToString("") { "${it.length}:$it" } ?: "-",
            ).joinToString("|"),
        )
    }

    /**
     * @param operation 수락·거절·취소의 명시 실행 종류
     * @param requestId 원 요청 ID
     * @param expectedVersion 사용자가 확인한 요청 version
     * @return 같은 key의 다른 결정 사용을 구별할 fingerprint
     * @throws MateException 요청 ID 또는 version이 양수가 아닌 경우
     */
    fun terminal(
        operation: CompanyMembershipChangeOperation,
        requestId: Long,
        expectedVersion: Long,
    ): String {
        if (requestId <= 0 || expectedVersion <= 0) invalid()
        return digest("${operation.name}|$requestId|$expectedVersion")
    }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") {
            "%02x".format(it)
        }

    private fun invalid(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
}
