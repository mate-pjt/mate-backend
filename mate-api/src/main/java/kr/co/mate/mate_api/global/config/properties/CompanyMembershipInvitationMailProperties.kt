package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "mate.company-membership.invitation-mail")
data class CompanyMembershipInvitationMailProperties(
    val from: String,
)
