package kr.co.mate.mate_api.application.port.out.company

/** 회사 단위 mutation을 직렬화하기 위해 active company row를 잠그는 좁은 저장 경계다. */
fun interface CompanyMutationLockPort {
    fun lockCompany(companyId: Long): Boolean
}
