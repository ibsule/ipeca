package org.ibs.policytransactions.security;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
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
 * Protects the local policy API with bearer tokens. Only policy-specific
 * realm roles become permissions in this service.
 */
@Configuration(proxyBeanMethods = false)
@Profile({"local", "demo"})
class PolicyApiSecurity {

    private static final String ISSUE = "policy.issue";
    private static final String READ = "policy.read";
    private static final String ENDORSE = "policy.endorse";
    private static final String CANCEL = "policy.cancel";
    private static final Set<String> API_ROLES = Set.of(ISSUE, READ, ENDORSE, CANCEL);

    @Bean
    SecurityFilterChain policySecurity(HttpSecurity http) throws Exception {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(PolicyApiSecurity::policyAuthorities);

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**")
                            .hasAuthority(READ)
                        .requestMatchers(HttpMethod.PUT, "/demo/business-date").hasAuthority(ISSUE)
                        .requestMatchers(HttpMethod.POST, "/policies").hasAuthority(ISSUE)
                        .requestMatchers(HttpMethod.POST, "/policies/*/endorsements").hasAuthority(ENDORSE)
                        .requestMatchers(HttpMethod.POST, "/policies/*/cancellations").hasAuthority(CANCEL)
                        .requestMatchers(HttpMethod.GET, "/operations/*", "/policies/*", "/policies", "/demo/business-date").hasAuthority(READ)
                        .requestMatchers(HttpMethod.GET,
                                "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/swagger-ui.html", "/swagger-ui/**",
                                "/docs", "/docs/**").permitAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .build();
    }

    private static Collection<GrantedAuthority> policyAuthorities(Jwt jwt) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw new OAuth2AuthenticationException("invalid_token");
        }
        if (!(jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm)
                || !(realm.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }

        return roles.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(API_ROLES::contains)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();
    }
}
