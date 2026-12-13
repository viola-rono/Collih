package com.telefam.company.backend.security

import com.telefam.company.backend.db.SecurityAuditLogsTable
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.Instant
import java.util.UUID

object AuditLogger {
    fun log(
        eventType: String,
        severity: String,
        outcome: String,
        detail: String,
        userId: UUID? = null,
        deviceIdHash: String? = null,
        ipHash: String? = null
    ) {
        runCatching {
            transaction {
                SecurityAuditLogsTable.insert {
                    it[id] = UUID.randomUUID()
                    it[SecurityAuditLogsTable.eventType] = eventType.take(64)
                    it[SecurityAuditLogsTable.severity] = severity.take(16)
                    it[SecurityAuditLogsTable.userId] = userId
                    it[SecurityAuditLogsTable.deviceIdHash] = deviceIdHash?.take(64)
                    it[SecurityAuditLogsTable.ipHash] = ipHash?.take(64)
                    it[SecurityAuditLogsTable.outcome] = outcome.take(32)
                    it[SecurityAuditLogsTable.detail] = detail.take(256)
                    it[createdAt] = Instant.now()
                }
            }
        }
    }
}
