package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.EmailVerificationChallengeRecord
import kr.co.mate.mate_api.domain.common.vo.Email
import java.util.UUID

/** 이메일 인증 요청을 저장하고 상태 변경 중 동시 접근을 막기 위한 잠금 조회를 제공한다. */
interface EmailVerificationPort {
    /** 메일 발송을 기다리는 신규 이메일 인증 요청을 저장한다. */
    fun insert(command: EmailVerificationChallengeInsertCommand): EmailVerificationChallengeRecord

    /** 이메일 인증 요청을 ID로 조회한다. */
    fun findById(verificationId: UUID): EmailVerificationChallengeRecord?

    /** 인증번호 확인이나 발송 결과 저장이 끝날 때까지 인증 요청 행을 잠가 조회한다. */
    fun findByIdForUpdate(verificationId: UUID): EmailVerificationChallengeRecord?

    /** 같은 이메일에서 현재 확인 가능한 가장 최근 인증 요청을 잠가 조회한다. */
    fun findLatestSentByEmailForUpdate(email: Email): EmailVerificationChallengeRecord?

    /** 같은 이메일의 아직 끝나지 않은 요청을 생성 순서대로 모두 잠가 최신 요청 판정과 이전 요청 폐기를 직렬화한다. */
    fun findOpenByEmailForUpdate(email: Email): List<EmailVerificationChallengeRecord>

    /** 잠근 인증 요청의 발송·확인·만료·폐기 상태와 관련 시각을 갱신한다. */
    fun update(command: EmailVerificationChallengeUpdateCommand): Boolean
}
