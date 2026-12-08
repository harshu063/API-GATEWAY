package com.example.api_gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@RestController
@ConditionalOnProperty(name = "browser.session.enabled", havingValue = "true")
public class BrowserSessionController {
    @GetMapping("/bff/session")
    Mono<SessionView> session(ServerWebExchange exchange) {
        exchange.getResponse().getHeaders().setCacheControl(CacheControl.noStore());
        Mono<CsrfToken> csrf = exchange.getAttribute(CsrfToken.class.getName());
        if (csrf == null) {
            return Mono.error(new IllegalStateException("CSRF protection is unavailable"));
        }
        return csrf.map(token -> new SessionView(true, token.getToken()));
    }

    record SessionView(boolean authenticated, String csrfToken) {
    }
}
