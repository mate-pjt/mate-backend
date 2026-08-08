package kr.co.mate.mate_api.application.port.out.companymembership.exception

class ActiveCompanyMembershipConflictException(
    val accountId: Long,
    cause: Throwable,
) : RuntimeException("계정에 이미 활성 회사 소속이 있습니다. accountId=$accountId", cause)
