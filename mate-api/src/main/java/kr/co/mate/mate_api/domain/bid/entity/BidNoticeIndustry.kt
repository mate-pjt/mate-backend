package kr.co.mate.mate_api.domain.bid.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import kr.co.mate.mate_api.domain.company.entity.Industry
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction

@Entity
@Table(name = "bid_notice_industries")
@SQLRestriction("deleted_at IS NULL")
class BidNoticeIndustry(
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bid_notice_id", nullable = false)
    val bidNotice: BidNotice,
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "industry_id", nullable = false)
    val industry: Industry,
    isMain: Boolean = false, // 주공종 여부
) : BaseEntity() {
    @Column(name = "is_main", nullable = false)
    var isMain: Boolean = isMain
        protected set

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
