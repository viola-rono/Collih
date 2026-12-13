package com.telefam.company.backend.db

import com.telefam.company.backend.config.BackendConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

object DatabaseFactory {
    @Volatile
    private var isPostgresEngine: Boolean = false

    fun init(config: BackendConfig): HikariDataSource {
        isPostgresEngine = config.databaseUrl.startsWith("jdbc:postgresql:")
        val hikariConfig = HikariConfig().apply {
            jdbcUrl = config.databaseUrl
            username = config.databaseUser
            password = config.databasePassword
            driverClassName = if (isPostgresEngine) {
                "org.postgresql.Driver"
            } else {
                "org.h2.Driver"
            }
            maximumPoolSize = if (config.isProduction) 16 else 6
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
            validate()
        }

        val dataSource = HikariDataSource(hikariConfig)
        Database.connect(dataSource)
        transaction {
            SchemaUtils.createMissingTablesAndColumns(
                UsersTable,
                UserFollowsTable,
                OtpChallengesTable,
                RefreshTokenFamiliesTable,
                SecurityAuditLogsTable
            )
            if (isPostgresEngine) {
                applyPostgresRlsAndConstraints()
            }
        }
        return dataSource
    }

    fun <T> viewerTransaction(viewerUserId: UUID, block: () -> T): T = transaction {
        if (isPostgresEngine) {
            TransactionManager.current().exec(
                "SELECT set_config('app.current_user_id', '$viewerUserId', true)"
            )
        }
        block()
    }

    private fun applyPostgresRlsAndConstraints() {
        val execSql = { sql: String ->
            TransactionManager.current().exec(sql)
        }
        execSql(
            """
            DO $$
            BEGIN
                IF NOT EXISTS (
                    SELECT 1 FROM pg_constraint WHERE conname = 'chk_telefam_no_self_follow'
                ) THEN
                    ALTER TABLE telefam_user_follows
                    ADD CONSTRAINT chk_telefam_no_self_follow CHECK (follower_id <> followee_id);
                END IF;
            END $$;
            """.trimIndent()
        )
        execSql(
            """
            CREATE OR REPLACE VIEW telefam_public_users AS
            SELECT id, display_name, handle, bio, country_iso, avatar_url, updated_at
            FROM telefam_users
            WHERE status = 'ACTIVE';
            """.trimIndent()
        )
        execSql("ALTER TABLE telefam_users ENABLE ROW LEVEL SECURITY;")
        execSql("DROP POLICY IF EXISTS telefam_users_active_or_self_select ON telefam_users;")
        execSql(
            """
            CREATE POLICY telefam_users_active_or_self_select ON telefam_users
            FOR SELECT
            USING (
                status = 'ACTIVE'
                OR id = NULLIF(current_setting('app.current_user_id', true), '')::uuid
            );
            """.trimIndent()
        )
        execSql("DROP POLICY IF EXISTS telefam_users_self_modify ON telefam_users;")
        execSql(
            """
            CREATE POLICY telefam_users_self_modify ON telefam_users
            FOR UPDATE
            USING (id = NULLIF(current_setting('app.current_user_id', true), '')::uuid)
            WITH CHECK (id = NULLIF(current_setting('app.current_user_id', true), '')::uuid);
            """.trimIndent()
        )
        execSql("ALTER TABLE telefam_user_follows ENABLE ROW LEVEL SECURITY;")
        execSql("DROP POLICY IF EXISTS telefam_follows_viewer_select ON telefam_user_follows;")
        execSql(
            """
            CREATE POLICY telefam_follows_viewer_select ON telefam_user_follows
            FOR SELECT
            USING (
                follower_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid
                OR followee_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid
            );
            """.trimIndent()
        )
        execSql("DROP POLICY IF EXISTS telefam_follows_self_insert ON telefam_user_follows;")
        execSql(
            """
            CREATE POLICY telefam_follows_self_insert ON telefam_user_follows
            FOR INSERT
            WITH CHECK (
                follower_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid
                AND follower_id <> followee_id
            );
            """.trimIndent()
        )
        execSql("DROP POLICY IF EXISTS telefam_follows_self_delete ON telefam_user_follows;")
        execSql(
            """
            CREATE POLICY telefam_follows_self_delete ON telefam_user_follows
            FOR DELETE
            USING (
                follower_id = NULLIF(current_setting('app.current_user_id', true), '')::uuid
            );
            """.trimIndent()
        )
    }
}
