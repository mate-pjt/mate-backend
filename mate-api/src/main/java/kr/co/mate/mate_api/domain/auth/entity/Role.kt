package kr.co.mate.mate_api.domain.auth.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction

@Entity
@Table(name = "roles")
@SQLRestriction("deleted_at IS NULL")
class Role(
    @Column(nullable = false, unique = true, length = 50)
    val name: String,
    @Column(length = 255)
    val description: String? = null,
) : BaseEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
