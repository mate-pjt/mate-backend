package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 무효 상태 저장을 rollback하지 않도록 예상 업무 충돌을 값으로 transaction 밖에 전달한다. */
sealed interface CompanyMembershipChangeMutationOutcome<out T> {
    /** 원자 저장이 끝난 성공 결과다. */
    data class Success<T>(
        val value: T,
    ) : CompanyMembershipChangeMutationOutcome<T>

    /** commit 후 외부 오류로 바꿀 예상 충돌이며 DB 실패는 이 값으로 삼키지 않는다. */
    data class Conflict(
        val error: ErrorCode,
    ) : CompanyMembershipChangeMutationOutcome<Nothing>
}

/** transaction service가 반환하여 commit한 다음에만 업무 충돌을 예외로 변환한다. */
internal fun <T> CompanyMembershipChangeMutationOutcome<T>.committedResult(): T =
    when (this) {
        is CompanyMembershipChangeMutationOutcome.Success -> value
        is CompanyMembershipChangeMutationOutcome.Conflict -> throw MateException(error)
    }
