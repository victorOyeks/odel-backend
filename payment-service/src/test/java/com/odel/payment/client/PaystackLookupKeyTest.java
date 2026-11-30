package com.odel.payment.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.payment.config.PaymentProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The lookup key is used only for the bank list and account-name lookups; payments keep the main key. */
class PaystackLookupKeyTest {
    private HttpServer server;
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private volatile String resolveAnswer;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            seen.add(path + " " + ex.getRequestHeaders().getFirst("Authorization"));
            String body = switch (path) {
                case "/bank" -> "{\"status\":true,\"message\":\"ok\",\"data\":[{\"code\":\"044\",\"name\":\"Access Bank\",\"active\":true}]}";
                case "/bank/resolve" -> resolveAnswer;
                default -> "{\"status\":true,\"message\":\"ok\",\"data\":{\"status\":\"success\",\"amount\":1500000,\"currency\":\"NGN\"}}";
            };
            int code = body.contains("\"status\":false") ? 400 : 200;
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(code, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private PaystackGateway gateway(String lookupKey) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        return new PaystackGateway(new PaymentProperties("paystack", "sk_test_main", null, url, 15000, 3000, "x.invalid", false, null, null, lookupKey),
                new ObjectMapper());
    }

    @Test
    void lookupsUseTheLookupKeyAndPaymentsKeepTheMainKey() {
        resolveAnswer = "{\"status\":true,\"message\":\"ok\",\"data\":{\"account_name\":\"ADA OKONKWO\"}}";
        PaystackGateway g = gateway("sk_live_lookup");
        assertThat(g.banks()).hasSize(1);
        assertThat(g.resolveAccount("044", "0123456789")).isEqualTo("ADA OKONKWO");
        g.verify("WU-PF-1");
        assertThat(seen).contains("/bank Bearer sk_live_lookup", "/bank/resolve Bearer sk_live_lookup");
        assertThat(seen).anyMatch(s -> s.startsWith("/transaction/verify") && s.endsWith("Bearer sk_test_main"));
    }

    @Test
    void withoutALookupKeyEverythingUsesTheMainKey() {
        resolveAnswer = "{\"status\":true,\"message\":\"ok\",\"data\":{\"account_name\":\"ADA OKONKWO\"}}";
        gateway(null).resolveAccount("044", "0123456789");
        assertThat(seen).containsExactly("/bank/resolve Bearer sk_test_main");
    }

    @Test
    void theDailyLimitIsItsOwnErrorNotAccountNotFound() {
        resolveAnswer = "{\"status\":false,\"message\":\"Test mode daily limit of 3 live bank resolves exceeded. Use test bank codes 001 or upgrade to live mode.\"}";
        assertThatThrownBy(() -> gateway(null).resolveAccount("044", "0123456789")).isInstanceOf(LookupLimitException.class);
        resolveAnswer = "{\"status\":false,\"message\":\"Could not resolve account name. Check parameters or try again.\"}";
        assertThat(gateway(null).resolveAccount("044", "0123456789")).isNull();
    }
}
