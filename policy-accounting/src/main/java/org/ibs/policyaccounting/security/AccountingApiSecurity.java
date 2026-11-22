package org.ibs.policyaccounting.security;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Protects the Accounting API with bearer tokens. The API accepts the
 * Accounting audience and maps only its finance roles to permissions.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri")
class AccountingApiSecurity {

    private static final String READ = "accounting.read";
    private static final String OWN_READ = "accounting.own.read";
    private static final String CORRECT = "accounting.correct";
    private static final Set<String> ROLES = Set.of(READ, OWN_READ, CORRECT);

    @Bean
    SecurityFilterChain accountingSecurity(HttpSecurity http) throws Exception {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(AccountingApiSecurity::authorities);

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**")
                            .hasAuthority(READ)
                        .requestMatchers(HttpMethod.GET, "/policies/*/statement", "/journals/*").hasAnyAuthority(READ, OWN_READ)
                        .requestMatchers(HttpMethod.POST, "/policies/*/corrections").hasAuthority(CORRECT)
                        .requestMatchers(HttpMethod.GET,
                                "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/swagger-ui.html", "/swagger-ui/**",
                                "/docs", "/docs/**").permitAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .build();
    }

    private static Collection<GrantedAuthority> authorities(Jwt jwt) {
        List<String> audience = jwt.getAudience();
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()
                || audience == null || !audience.contains("policy-accounting")) {
            throw new OAuth2AuthenticationException("invalid_token");
        }
        if (!(jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm)
                || !(realm.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }

        return roles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(ROLES::contains)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
    }
}
