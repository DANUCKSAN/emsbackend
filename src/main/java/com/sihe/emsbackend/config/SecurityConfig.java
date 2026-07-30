package com.sihe.emsbackend.config;

import com.sihe.emsbackend.security.BearerTokenAuthenticationFilter;
import com.sihe.emsbackend.security.AuthRateLimitFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;

@Configuration
public class SecurityConfig {

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, exception) -> {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"authentication_required\"}");
        };
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler() {
        return (request, response, exception) -> {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"access_denied\"}");
        };
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService disabledDefaultUserDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("Default users are disabled");
        };
    }

    @Bean
    public AuthRateLimitFilter authRateLimitFilter(
            @Value("${app.auth.rate-limit.enabled:true}") boolean enabled,
            @Value("${app.auth.rate-limit.max-requests:60}") int maxRequests,
            @Value("${app.auth.rate-limit.window-seconds:900}") long windowSeconds
    ) {
        return new AuthRateLimitFilter(enabled, maxRequests, windowSeconds);
    }

    @Bean
    public SecurityFilterChain filterChain(
            HttpSecurity http,
            BearerTokenAuthenticationFilter bearerTokenAuthenticationFilter,
            AuthRateLimitFilter authRateLimitFilter,
            AuthenticationEntryPoint authenticationEntryPoint,
            AccessDeniedHandler accessDeniedHandler
    ) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(httpBasic -> httpBasic.disable())
                .formLogin(formLogin -> formLogin.disable())
                .logout(logout -> logout.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()

                        .requestMatchers(HttpMethod.POST,
                                "/api/login",
                                "/api/login/verify-mfa",
                                "/api/users/register",
                                "/api/hosts/register",
                                "/api/hosts/login",
                                "/api/hosts/login/verify-mfa",
                                "/api/admin/register",
                                "/api/admin/login",
                                "/api/admin/login/verify-mfa"
                        ).permitAll()

                        .requestMatchers(HttpMethod.GET, "/api/events/all").permitAll()
                        .requestMatchers(RegexRequestMatcher.regexMatcher(HttpMethod.GET, "^/api/events/[0-9]+$"))
                        .permitAll()
                        .requestMatchers(RegexRequestMatcher.regexMatcher(
                                HttpMethod.GET,
                                "^/api/events/[0-9]+/seat-layout$"
                        )).permitAll()
                        .requestMatchers(RegexRequestMatcher.regexMatcher(
                                HttpMethod.GET,
                                "^/api/bookings/layout/[0-9]+$"
                        )).permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/reviews/public",
                                "/api/reviews/event/*"
                        ).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/payments/webhook").permitAll()

                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/host-dashboard/**").hasRole("HOST")

                        .requestMatchers(HttpMethod.POST, "/api/events/create").hasRole("HOST")
                        .requestMatchers(HttpMethod.GET, "/api/events/host/*").hasRole("HOST")
                        .requestMatchers("/api/events/**").hasRole("HOST")

                        .requestMatchers("/api/bookings/**").hasRole("USER")
                        .requestMatchers("/api/payments/**").hasRole("USER")

                        .requestMatchers(HttpMethod.POST, "/api/reviews").hasRole("USER")
                        .requestMatchers(HttpMethod.PATCH, "/api/reviews/*/reply").hasRole("HOST")
                        .requestMatchers("/api/reviews/**").authenticated()

                        .requestMatchers("/api/users/**").hasRole("USER")
                        .requestMatchers("/api/hosts/**").hasRole("HOST")
                        .requestMatchers("/api/auth/**").authenticated()
                        .anyRequest().authenticated())
                .addFilterBefore(authRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(bearerTokenAuthenticationFilter, AuthRateLimitFilter.class)
                .build();
    }
}
