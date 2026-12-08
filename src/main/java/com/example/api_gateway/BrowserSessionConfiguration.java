package com.example.api_gateway;

import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.server.DefaultServerOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.HttpStatusServerEntryPoint;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationSuccessHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

@Configuration
@ConditionalOnProperty(name = "browser.session.enabled", havingValue = "true")
public class BrowserSessionConfiguration {
    @Bean
    ReactiveClientRegistrationRepository browserClient(
            @Value("${browser.oidc.client-id}") String clientId,
            @Value("${browser.oidc.client-secret}") String clientSecret,
            @Value("${browser.oidc.issuer}") String issuer) {
        if (clientSecret.isBlank()) {
            throw new IllegalStateException("AUTH_OIDC_CLIENT_SECRET is required for browser sessions");
        }
        URI issuerUri = URI.create(issuer);
        if (issuerUri.getHost() == null || !("https".equals(issuerUri.getScheme())
                || "localhost".equals(issuerUri.getHost()))) {
            throw new IllegalArgumentException("Browser OIDC issuer must use HTTPS outside localhost");
        }
        String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        ClientRegistration registration = ClientRegistration.withRegistrationId("platform-bff")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("openid", "profile", "email", "catalog.read")
                .authorizationUri(base + "/oauth2/authorize")
                .tokenUri(base + "/oauth2/token")
                .jwkSetUri(base + "/oauth2/jwks")
                .userInfoUri(base + "/userinfo")
                .userNameAttributeName("sub")
                .issuerUri(base)
                .clientName("Platform operations console")
                .build();
        return new InMemoryReactiveClientRegistrationRepository(registration);
    }

    @Bean
    @Order(1)
    SecurityWebFilterChain browserSecurity(
            ServerHttpSecurity http,
            ReactiveClientRegistrationRepository browserClient,
            @Value("${browser.app-uri}") String appUri) {
        URI redirect = URI.create(appUri);
        if (redirect.getHost() == null || !("https".equals(redirect.getScheme())
                || "localhost".equals(redirect.getHost()))) {
            throw new IllegalArgumentException("Browser app URI must use HTTPS outside localhost");
        }
        var authorizationResolver = new DefaultServerOAuth2AuthorizationRequestResolver(browserClient);
        authorizationResolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        return http
                .securityMatcher(ServerWebExchangeMatchers.pathMatchers("/bff/**", "/oauth2/**", "/login/**"))
                .authorizeExchange(exchange -> exchange
                        .pathMatchers("/oauth2/**", "/login/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/bff/session").authenticated()
                        .pathMatchers(HttpMethod.GET, "/bff/catalog/products/**").hasAuthority("SCOPE_catalog.read")
                        .pathMatchers(HttpMethod.POST, "/bff/logout").authenticated()
                        .anyExchange().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new HttpStatusServerEntryPoint(HttpStatus.UNAUTHORIZED)))
                .oauth2Login(login -> login
                        .authorizationRequestResolver(authorizationResolver)
                        .authenticationSuccessHandler(new RedirectServerAuthenticationSuccessHandler(appUri)))
                .oauth2Client(Customizer.withDefaults())
                .logout(logout -> logout
                        .logoutUrl("/bff/logout")
                        .logoutHandler((exchange, authentication) -> exchange.getExchange().getSession()
                                .flatMap(session -> session.invalidate()))
                        .logoutSuccessHandler((exchange, authentication) -> {
                            exchange.getExchange().getResponse().setStatusCode(HttpStatus.NO_CONTENT);
                            return exchange.getExchange().getResponse().setComplete();
                        }))
                .build();
    }

    @Bean
    RouteLocator browserCatalogRoute(RouteLocatorBuilder builder,
            @Value("${CATALOG_SERVICE_URI:http://localhost:8082}") String catalogUri) {
        return builder.routes()
                .route("browser-catalog", route -> route
                        .path("/bff/catalog/products", "/bff/catalog/products/**")
                        .filters(filters -> filters.stripPrefix(2).tokenRelay())
                        .uri(catalogUri))
                .build();
    }
}
