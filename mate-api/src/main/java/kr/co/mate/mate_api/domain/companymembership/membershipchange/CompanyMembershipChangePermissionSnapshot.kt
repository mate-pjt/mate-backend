package kr.co.mate.mate_api.domain.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet

/** 과거 leaf 코드를 현재 catalog로 재해석하지 않고 보존한다. 삭제된 leaf도 이력 조회에서는 유지한다. */
class CompanyMembershipChangePermissionSnapshot private constructor(
    private val values: Set<String>,
) {
    /** @return 발행 당시 코드 복사본. 현재 지원하지 않는 과거 코드도 포함할 수 있다. */
    fun toCodes(): Set<String> = values.toSet()

    /**
     * 새 제안 저장 또는 현재 적용 가능성 검사에서만 현재 권한 규칙을 적용한다.
     * @return 현재 catalog와 기본 조회 권한을 만족하는 집합
     * @throws kr.co.mate.mate_api.global.exception.MateException 과거 코드가 현재 알 수 없거나 기본 권한이 부족한 경우
     */
    fun toCurrentPermissions(): CompanyPermissionSet = CompanyPermissionSet.fromCodes(values)

    /**
     * @param other 전후 권한 snapshot을 비교할 값
     * @return 발행 당시 코드 집합이 같으면 true. 현재 catalog는 비교하지 않는다
     */
    override fun equals(other: Any?): Boolean = other is CompanyMembershipChangePermissionSnapshot && values == other.values

    /** @return 코드 집합의 동등성에 대응하는 hash */
    override fun hashCode(): Int = values.hashCode()

    companion object {
        /**
         * @param permissions 신규 제안 시 현재 규칙으로 검증한 권한
         * @return 발행 당시 코드의 불변 복사본
         */
        fun capture(permissions: CompanyPermissionSet): CompanyMembershipChangePermissionSnapshot =
            CompanyMembershipChangePermissionSnapshot(permissions.toSet().map { it.name }.toSet())

        /**
         * @param codes DB에 보존된 전체 코드. 과거 catalog의 코드도 허용한다
         * @return 현재 권한 승인을 다시 수행하지 않는 snapshot
         */
        fun restore(codes: Collection<String>): CompanyMembershipChangePermissionSnapshot =
            CompanyMembershipChangePermissionSnapshot(codes.toSet())
    }
}
