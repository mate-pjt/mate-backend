package kr.co.mate.mate_api.domain.companymembership.vo

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 한 구성원에게 저장할 중복 없는 권한을 검증하고 불변 집합으로 보존한다. */
class CompanyPermissionSet private constructor(
    private val values: Set<CompanyPermission>,
) {
    /** 현재 집합이 필요한 권한을 모두 포함하는지 확인한다. */
    fun containsAll(required: Collection<CompanyPermission>): Boolean = values.containsAll(required)

    /** 이 권한 집합 전체가 actor가 보유한 권한 안에 있는지 확인한다. */
    fun isSubsetOf(actorPermissions: CompanyPermissionSet): Boolean = actorPermissions.values.containsAll(values)

    /** 단일 회사 권한 보유 여부를 확인한다. */
    operator fun contains(permission: CompanyPermission): Boolean = permission in values

    /** DB 저장이나 응답 변환에서 사용할 수 있도록 변경 불가능한 권한 집합을 반환한다. */
    fun toSet(): Set<CompanyPermission> = values.toSet()

    override fun equals(other: Any?): Boolean = other is CompanyPermissionSet && values == other.values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = "CompanyPermissionSet(size=${values.size})"

    companion object {
        /** enum 권한 목록을 중복과 최소 권한 정책까지 검증해 생성한다. */
        fun of(permissions: Iterable<CompanyPermission>): CompanyPermissionSet {
            val requested = permissions.toList()
            if (requested.size != requested.distinct().size) {
                throw invalidPermissionSet("중복된 회사 권한은 저장할 수 없습니다.")
            }
            return validated(requested.toSet())
        }

        /** 외부나 DB에서 받은 code 목록을 알려진 leaf 권한으로만 변환해 생성한다. */
        fun fromCodes(codes: Iterable<String>): CompanyPermissionSet {
            val requestedCodes = codes.toList()
            if (requestedCodes.size != requestedCodes.distinct().size) {
                throw invalidPermissionSet("중복된 회사 권한은 저장할 수 없습니다.")
            }
            val permissions =
                requestedCodes.map { code ->
                    CompanyPermission.entries.firstOrNull { permission -> permission.name == code }
                        ?: throw invalidPermissionSet("알 수 없는 회사 권한이 포함되어 있습니다.")
                }
            return validated(permissions.toSet())
        }

        private fun validated(values: Set<CompanyPermission>): CompanyPermissionSet {
            if (!values.containsAll(CompanyPermissionPresetRegistry.viewerPermissions)) {
                throw invalidPermissionSet("회사 권한에는 기본 조회 권한이 모두 포함되어야 합니다.")
            }
            return CompanyPermissionSet(values.toSet())
        }

        private fun invalidPermissionSet(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}
