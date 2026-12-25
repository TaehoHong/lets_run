package com.example.running.config

import org.springframework.core.env.Environment

/** Validate resolved properties before any DataSource, Flyway or scheduled job is created. */
internal object DeploymentEnvironment {
    fun validate(env: Environment) {
        val profile = env.activeProfiles.singleOrNull()
        require(profile == "develop" || profile == "production") { "Select exactly one deployment profile" }
        val develop = profile == "develop"
        val database = if (develop) "running_dev" else "running"
        val host = env.getRequiredProperty("DB_HOST")
        require(host.matches(Regex("[A-Za-z0-9_.-]+")))
        require(env.getRequiredProperty("spring.datasource.url") == "jdbc:mariadb://$host:3306/$database") {
            "Unexpected deployment database"
        }
        val username = env.getRequiredProperty("spring.datasource.username")
        require(username.isNotBlank() && username == env.getRequiredProperty("DB_USER"))
        require((username == "running_develop") == develop && !username.equals("root", true))
        require(env.getRequiredProperty("spring.datasource.password").isNotBlank())
        require(env.getRequiredProperty("spring.flyway.enabled") == "false" &&
            env.getRequiredProperty("spring.jpa.hibernate.ddl-auto") == "none")
        require(listOf("spring.flyway.url", "spring.datasource.jndi-name", "spring.datasource.hikari.jdbc-url",
            "spring.datasource.hikari.username", "spring.datasource.hikari.data-source-class-name",
            "spring.jpa.properties.hibernate.hbm2ddl.auto").none(env::containsProperty))
        require(env.getRequiredProperty("token.secret").isNotBlank())
        if (develop) {
            require(env.getRequiredProperty("server.name") == "running-backend-develop")
            require(env.getRequiredProperty("RUNTAEHO_TEST_LOGIN_ACCOUNTS").isNotBlank())
            require(env.getRequiredProperty("garmin.enabled") == "false") { "Garmin is disabled in develop" }
            require(listOf("client-id", "client-secret", "encryption-key", "webhook-token", "redirect-uri")
                .all { env.getRequiredProperty("garmin.$it").isBlank() }) { "Unexpected Garmin credentials in develop" }
            require(env.getRequiredProperty("notifications.jobs-enabled") == "true")
            require(env.getRequiredProperty("cloud.aws.s3.bucket").isBlank())
            require(env.getRequiredProperty("credentials.file-path.google") == "file:/run/runtaeho-google/GoogleCredential.json")
            require(env.getRequiredProperty("credentials.file-path.apple") == "file:/run/runtaeho-apple/AppleCredential.json")
            require(env.getRequiredProperty("runtaeho.mcp.enabled") == "false" &&
                env.getRequiredProperty("runtaeho.mcp.oauth.enabled") == "false")
        } else {
            require(env.getRequiredProperty("server.name") != "running-backend-develop")
            require(!env.containsProperty("RUNTAEHO_TEST_LOGIN_ACCOUNTS"))
        }
        if (env.getProperty("garmin.enabled", Boolean::class.java, false)) {
            val callback = "https://dev-api-run-taeho.com:12643/api/v1/garmin/callback"
            require(env.getRequiredProperty("garmin.redirect-uri") == callback) { "Unexpected Garmin callback" }
            require(env.getRequiredProperty("garmin.webhook-token").isNotBlank())
        }
    }
}
