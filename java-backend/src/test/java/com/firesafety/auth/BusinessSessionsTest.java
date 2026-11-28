package com.firesafety.auth;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BusinessSessionsTest {
    @Test
    void configuredReadTimeoutAllowsSlowIdentityResponse() throws Exception {
        HttpServer identityService = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] identity = """
                {"user_id":"test-user","business_user_id":7,"role":"admin"}
                """.getBytes(StandardCharsets.UTF_8);
        identityService.createContext("/auth/me", exchange -> {
            try {
                Thread.sleep(4500);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, identity.length);
                exchange.getResponseBody().write(identity);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        identityService.start();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "firesafety.auth-origin", "http://127.0.0.1:" + identityService.getAddress().getPort(),
                    "FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS", "10"
            )));
            context.registerBean(RestTemplateBuilder.class, () -> new RestTemplateBuilder());
            context.register(BusinessSessions.class);
            context.refresh();

            assertEquals(new BusinessActor(7L, "admin"),
                    context.getBean(BusinessSessions.class).resolve("myagent_session=test"));
        } finally {
            identityService.stop(0);
        }
    }
}
