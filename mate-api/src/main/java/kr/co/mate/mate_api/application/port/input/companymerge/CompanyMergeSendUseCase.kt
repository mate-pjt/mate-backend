package kr.co.mate.mate_api.application.port.input.companymerge
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import java.util.UUID

/** 현재 발신 회사의 권한 보유자가 지정 회차를 철회하거나 명시적으로 재발송한다. */
interface CompanyMergeSendUseCase {
    /**
     * 실제 결정 전 신청 또는 응답 전 제안을 철회한다. 이전 제안은 복원하지 않는다.
     * @param command 실행자·회사·사건·회차와 화면 revision
     * @return 변경 후 actor가 조회할 수 있는 사건
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·회차·revision·상태 충돌이면 실패한다.
     */
    fun withdraw(command: CompanyMergeSendCommand): CompanyMergeCaseResult

    /**
     * 철회된 마지막 회차를 원래 기한 안에 다시 보낸다. 같은 commandId와 내용의 재시도는 추가 회차·알림 없이 기존 성공이다.
     * @param command 직전 회차와 revision, 요청 식별키 및 새 메시지
     * @return 현재 actor에게 허용된 사건 상태
     * @throws kr.co.mate.mate_api.global.exception.MateException 키 재사용 내용 불일치 또는 권한·회차·기한 충돌이면 실패한다.
     */
    fun resend(command: CompanyMergeSendCommand): CompanyMergeCaseResult
}

/** commandId는 명시 재발송에만 필수이며 최초 발송 replay와 구분한다. */
data class CompanyMergeSendCommand(
    val actorAccountId: Long,
    val companyId: Long,
    val caseId: Long,
    val roundId: Long,
    val expectedRevision: Long,
    val kind: CompanyMergeSendKind,
    val commandId: UUID? = null,
    val message: String? = null,
)
