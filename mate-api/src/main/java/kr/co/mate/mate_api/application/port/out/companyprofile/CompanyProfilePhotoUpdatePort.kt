package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.OffsetDateTime

/** 회사 프로필 사진 key(`companies.logo_url`)만 바꾸는 persistence 경계다. */
fun interface CompanyProfilePhotoUpdatePort {
    /**
     * @param companyId 대상 회사
     * @param storageKey 영구 보관 위치에 복사한 사진 key
     * @param changedAt 회사 수정 시각으로 남길 시각
     * @return 삭제되지 않은 회사를 바꿨으면 true, 회사가 없으면 false
     */
    fun replace(
        companyId: Long,
        storageKey: String,
        changedAt: OffsetDateTime,
    ): Boolean
}
