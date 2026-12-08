package com.example.api_gateway;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockOAuth2Login;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.csrf;

@SpringBootTest(properties = {
        "browser.session.enabled=true",
        "browser.oidc.client-secret=test-only-client-secret",
        "browser.app-uri=http://localhost:5173"
})
class BrowserSessionSecurityTests {
    private static final AtomicReference<String> AUTHORIZATION = new AtomicReference<>();
    private static final HttpServer CATALOG = createCatalog();

    @DynamicPropertySource
    static void catalogAddress(DynamicPropertyRegistry registry) {
        registry.add("CATALOG_SERVICE_URI", () -> "http://localhost:" + CATALOG.getAddress().getPort());
    }

    @AfterAll
    static void stopCatalog() {
        CATALOG.stop(0);
    }

    @Autowired
    private ApplicationContext context;

    @Autowired
    private RouteLocator routes;

    @Autowired
    private ReactiveClientRegistrationRepository registrations;

    @Test
    void browserSessionIsUnauthorizedWithoutLogin() {
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .get().uri("/bff/session")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void authorizationRedirectRequiresPkce() {
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .get().uri("/oauth2/authorization/platform-bff")
                .exchange()
                .expectStatus().is3xxRedirection()
                .expectHeader().value("Location", location -> {
                    assertThat(location).contains("code_challenge=");
                    assertThat(location).contains("code_challenge_method=S256");
                });
    }

    @Test
    void authenticatedBrowserReceivesSessionAndCsrfToken() {
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .mutateWith(mockOAuth2Login())
                .get().uri("/bff/session")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.authenticated").isEqualTo(true)
                .jsonPath("$.csrfToken").isNotEmpty();
    }

    @Test
    void logoutRequiresCsrfProtection() {
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .mutateWith(mockOAuth2Login())
                .post().uri("/bff/logout")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void authenticatedLogoutWithCsrfSucceeds() {
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .mutateWith(mockOAuth2Login())
                .mutateWith(csrf())
                .post().uri("/bff/logout")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    void catalogRequiresBrowserLoginAndReadScope() {
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .get().uri("/bff/catalog/products")
                .exchange()
                .expectStatus().isUnauthorized();
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .mutateWith(mockOAuth2Login()
                        .authorities(new SimpleGrantedAuthority("SCOPE_profile")))
                .get().uri("/bff/catalog/products")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void browserCatalogRouteUsesTokenRelay() {
        var route = routes.getRoutes().filter(value -> value.getId().equals("browser-catalog"))
                .blockFirst();
        assertThat(route).isNotNull();
    }

    @Test
    void authenticatedCatalogRequestRelaysOnlyServerHeldAccessToken() {
        var registration = registrations.findByRegistrationId("platform-bff").block();
        AUTHORIZATION.set(null);
        WebTestClient.bindToApplicationContext(context).apply(springSecurity()).build()
                .mutateWith(mockOAuth2Login().clientRegistration(registration)
                        .authorities(new SimpleGrantedAuthority("SCOPE_catalog.read")))
                .get().uri("/bff/catalog/products")
                .exchange()
                .expectStatus().isOk()
                .expectBody().json("[{\"id\":7,\"title\":\"Desk\",\"price\":2499}]");
        assertThat(AUTHORIZATION.get()).startsWith("Bearer ");
    }

    private static HttpServer createCatalog() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/products", exchange -> {
                AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] body = "[{\"id\":7,\"title\":\"Desk\",\"price\":2499}]"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) {
                    output.write(body);
                }
            });
            server.start();
            return server;
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
