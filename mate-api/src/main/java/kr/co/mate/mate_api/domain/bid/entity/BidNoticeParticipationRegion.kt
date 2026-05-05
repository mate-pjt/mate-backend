package kr.co.mate.mate_api.domain.bid.entity

import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction

@Entity
@Table(name = "bid_notice_participation_regions")
@SQLRestriction("deleted_at IS NULL")
class BidNoticeParticipationRegion(
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bid_notice_id", nullable = false)
    val bidNotice: BidNotice,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "region_id", nullable = false)
    val region: Region,
) : BaseEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
