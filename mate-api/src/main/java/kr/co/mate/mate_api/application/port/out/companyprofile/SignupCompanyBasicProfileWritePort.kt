package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.OffsetDateTime
import java.util.UUID

/** 가입 connection에 나라장터에서 확인한 회사 기본정보를 현재 보강 step 결과로 저장하는 경계다. */
fun interface SignupCompanyBasicProfileWritePort {
    /** 같은 connection의 재시도 결과를 최신 확인값으로 교체한다. */
    fun save(command: SaveSignupCompanyBasicProfileCommand)
}

/** 나라장터 등록 여부와 실제 제공된 nullable 기본정보만 persistence로 전달한다. */
class SaveSignupCompanyBasicProfileCommand(
    val connectionId: UUID,
    val lookupStatus: SignupCompanyBasicProfileLookupStatus,
    val companyName: String?,
    val representativeName: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val observedAt: OffsetDateTime,
    val savedAt: OffsetDateTime,
) {
    init {
        if (lookupStatus == SignupCompanyBasicProfileLookupStatus.NOT_REGISTERED) {
            require(listOf(companyName, representativeName, baseAddress, detailAddress, telephoneNumber).all { it == null }) {
                "Unregistered NARA company profile must not contain values"
            }
        }
    }

    override fun toString(): String =
        "SaveSignupCompanyBasicProfileCommand(connectionId=$connectionId, lookupStatus=$lookupStatus, values=[REDACTED])"
}

/** 나라장터 기본정보 조회가 등록 회사를 찾았는지 정상적으로 찾지 못했는지 구분한다. */
enum class SignupCompanyBasicProfileLookupStatus {
    REGISTERED,
    NOT_REGISTERED,
}
