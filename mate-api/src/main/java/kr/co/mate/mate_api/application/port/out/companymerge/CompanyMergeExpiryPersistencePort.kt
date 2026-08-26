package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime

fun interface CompanyMergeExpiryPersistencePort {
    fun expireNext(now: OffsetDateTime): Boolean
}
