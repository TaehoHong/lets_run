package com.example.running.security

import com.example.running.mcp.config.McpEndpoints
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

@Configuration
@EnableWebSecurity
class SecurityConfig(
    private val jwtAuthenticationEntryPoint: JwtAuthenticationEntryPoint,
    private val accessDeniedException: CustomAccessDeniedHandler,
    private val authenticationFilter: AuthenticationFilter
) {

    @Throws(Exception::class)
    @Bean
    fun filterChain(http: HttpSecurity): SecurityFilterChain {
        return http
            .cors { corsConfigurer -> corsConfigurer.configurationSource(corsConfigurationSource()) }
            .csrf { it.disable() }
            .addFilterBefore(authenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
            .sessionManagement { sessionManagement ->
                sessionManagement.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
            }
            .authorizeHttpRequests { authorizeHttpRequests ->
                authorizeHttpRequests.requestMatchers("/swagger-ui/**", "/api-docs/**", "/swagger-ui.html", "/error").permitAll()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/healthy-check", "/active-type").permitAll()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET,
                    "/api/v1/billing/me", "/api/v1/billing/entitlements").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/billing/verify").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST,
                    "/api/v1/billing/notifications/apple", "/api/v1/billing/notifications/google").permitAll()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/garmin/callback").permitAll()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/garmin/webhook").permitAll()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/garmin/connection").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/garmin/authorization").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/garmin/connection").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, McpEndpoints.APP_AUTHORIZATION_REQUESTS, "/api/v1/mcp/connections").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, McpEndpoints.APP_AUTHORIZATION_REQUESTS, McpEndpoints.APP_PREVIEW_CODE).authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/mcp/connections/*").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/users").permitAll()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/users/me").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PATCH, "/api/v1/users/me").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/users/me").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/users/configuration").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PATCH, "/api/v1/users/configuration").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET,"/api/v1/users/*").permitAll()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/users/verification/email").permitAll()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/users/accounts").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/users/accounts/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PATCH, "/api/v1/users/agreement").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/users/points").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/user-activity").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/oauth/*").permitAll()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/auth/*").permitAll()

                authorizeHttpRequests.requestMatchers("/api/v1/avatars/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PUT, "/api/v1/avatars/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/avatars/*/items").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/avatars/*/replace-expired").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/avatars/*/items/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/avatars/*/items").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/items").authenticated()
                authorizeHttpRequests.requestMatchers(
                    HttpMethod.GET, "/api/v1/item-catalog/items", "/api/v1/item-catalog/progress"
                ).authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/user-items").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/user-items").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/running").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/running/import-batch").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/running/completed-records").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PUT, "/api/v1/running/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PATCH, "/api/v1/running/*/shoe").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/running/*/end").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/running").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/running/statistics").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/running/*/items").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/running/*/items").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/running/*/ownership").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/running/*").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/users/points/histories").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/shoes").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/shoes").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PATCH, "/api/v1/shoes/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/shoes/*/main").authenticated()

                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/terms").authenticated()

                // App
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/app/version-check").permitAll()

                // Inquiry
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/inquiries").authenticated()

                authorizeHttpRequests.requestMatchers("/api/v1/notifications", "/api/v1/notifications/**").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/admin/notices", "/api/v1/admin/notices/*/publish").hasRole("ADMIN")

                // Weekly goal
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/weekly-goal").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PUT, "/api/v1/weekly-goal").authenticated()

                // Achievement
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/achievements/me", "/api/v1/titles/me").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/achievements/check").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PUT, "/api/v1/titles/main").authenticated()

                // League
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/league/current").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/league/profile").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/league/join").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/league/result").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/league/result/confirm").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/league/results/*").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.POST, "/api/v1/league/results/*/confirm").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/api/v1/league/history").authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PATCH, "/api/v1/league-participants/*/distance").authenticated()

                authorizeHttpRequests.requestMatchers(
                    HttpMethod.GET, "/api/v1/friends/me", "/api/v1/friends/following", "/api/v1/friends/followers",
                    "/api/v1/friends/ranking", "/api/v1/friends/invitations/pending"
                ).authenticated()
                authorizeHttpRequests.requestMatchers(
                    HttpMethod.POST, "/api/v1/friends/lookup", "/api/v1/friends/invitations",
                    "/api/v1/friends/invitations/open", "/api/v1/friends/invitations/accept",
                    "/api/v1/friends/invitations/dismiss"
                ).authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.PUT, "/api/v1/friends/following", "/api/v1/friends/sharing")
                    .authenticated()
                authorizeHttpRequests.requestMatchers(HttpMethod.DELETE, "/api/v1/friends/following/*").authenticated()

                // Install and invitation pages
                authorizeHttpRequests.requestMatchers(HttpMethod.GET, "/i", "/i/*").permitAll()

                authorizeHttpRequests.anyRequest().denyAll()
            }
            .exceptionHandling{ handling ->
                handling.authenticationEntryPoint(jwtAuthenticationEntryPoint)
                handling.accessDeniedHandler(accessDeniedException)
            }.logout {
                logout -> logout.disable()
            }
            .build()
    }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        return CorsConfiguration()
            .also {
                it.allowedMethods = listOf<String>("*")
                it.allowedHeaders = listOf<String>("*")
                it.allowedOrigins = listOf<String>("*")
                it.allowCredentials = true
            }.let {
                val corsConfigurationSource = UrlBasedCorsConfigurationSource()
                corsConfigurationSource.registerCorsConfiguration("/**", it)
                return corsConfigurationSource
            }
    }
}
