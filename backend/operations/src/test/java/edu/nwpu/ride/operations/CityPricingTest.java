package edu.nwpu.ride.operations;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

class CityPricingTest {
    static final String ADMIN = "/api/operations/admin/cities/";
    static final String LIST = "/api/operations/cities";
    static final String INTERNAL = "/internal/operations/cities/";
    static final String OPEN = """
            {"name":"Xi'an","enabled":true}
            """;
    static final String PRICE = """
            {"baseFareCents":800,"perKmCents":200,"perMinuteCents":0,"minimumFareCents":900,"poolDiscountBps":7500}
            """;
    static final HttpClient client = HttpClient.newHttpClient();
    static final ObjectMapper json = new ObjectMapper();
    static HttpServer identity;
    static ServletWebServerApplicationContext app;

    @BeforeAll static void start() throws Exception {
        identity = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        identity.createContext("/api/identity/me", exchange -> {
            var token = exchange.getRequestHeaders().getFirst("Authorization");
            var data = json.writeValueAsBytes(java.util.Map.of(
                    "activeRole", token.equals("Bearer user") ? "PASSENGER" : "ADMIN",
                    "permissions", token.equals("Bearer admin") ? java.util.List.of("admin:operations") : java.util.List.of()));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, data.length);
            try (var out = exchange.getResponseBody()) { out.write(data); }
        });
        identity.start();
        app = (ServletWebServerApplicationContext) SpringApplication.run(OperationsApplication.class,
                "--server.port=0", "--server.address=127.0.0.1", "--spring.profiles.active=local",
                "--spring.cloud.nacos.discovery.enabled=false", "--spring.kafka.listener.auto-startup=false",
                "--operations.service-token=service", "--IDENTITY_SERVICE_URI=http://127.0.0.1:" + identity.getAddress().getPort());
    }

    @AfterAll static void stop() {
        if (identity != null) identity.stop(0);
        if (app != null) app.close();
    }

    JsonNode call(String path, String token, String body, int status) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.getWebServer().getPort() + path));
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body));
        var response = client.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(status, response.statusCode(), path + response.body());
        return json.readTree(response.body());
    }

    @Test void switchesAndVersions() throws Exception {
        String city = ADMIN + "X", price = city + "/pricing/", lookup = INTERNAL + "X/pricing/ECONOMY";
        call(city, "admin", OPEN, 200);
        assertEquals("PRICING_NOT_FOUND", call(lookup, "service", null, 404).path("code").asText());
        assertEquals(1, call(price+"ECONOMY", "admin", PRICE, 200).path("version").asInt());
        assertEquals(2, call(price+"ECONOMY", "admin", PRICE.replace("800","810"), 200).path("version").asInt());
        assertEquals(1, call(price+"COMFORT", "admin", PRICE, 200).path("version").asInt());
        assertEquals(2, call(city+"/pricing", "admin", null, 200).path("rules").size());
        call(city, "admin", OPEN.replace("true","false"), 200);
        assertEquals("CITY_DISABLED", call(lookup, "service", null, 409).path("code").asText());
        assertEquals(0, call(LIST+"?enabled=false", "user", null, 200).path("items").size());
        assertEquals(1, call(LIST+"?enabled=false", "admin", null, 200).path("items").size());
        call(city, "admin", OPEN, 200);
        assertEquals(810, call(lookup, "service", null, 200).path("baseFareCents").asInt());
    }

    @Test void rejectInvalidRulesWithoutChangingVersion() throws Exception {
        call(ADMIN+"Y", "admin", OPEN, 200);
        String path = ADMIN+"Y/pricing/ECONOMY";
        for (String body : new String[]{"{}", PRICE.replace("800","-1"), PRICE.replace("800","0.5"),
                PRICE.replace("7500","0"), PRICE.replace("7500","10001")}) {
            assertEquals("INVALID_REQUEST", call(path, "admin", body, 400).path("code").asText());
        }
        call(ADMIN+"Y/pricing/OTHER", "admin", PRICE, 400);
        assertEquals(1, call(path, "admin", PRICE.replace("7500","1"), 200).path("version").asInt());
        call(path, "admin", PRICE.replace("7500","10000"), 200);
    }

    @Test void permissionsAndPagination() throws Exception {
        call(LIST, null, null, 401);
        call(ADMIN+"Z", "user", OPEN, 403);
        call(ADMIN+"Z", "restricted", OPEN, 403);
        call(INTERNAL+"Z/pricing/COMFORT", "admin", null, 403);
        call(LIST+"?limit=101", "admin", null, 400);
        for (String id : new String[]{"A","B"}) call(ADMIN+id, "admin", OPEN, 200);
        assertEquals("A", call(LIST+"?limit=1", "user", null, 200).path("nextCursor").asText());
        assertEquals("B", call(LIST+"?cursor=A&limit=1", "user", null, 200).at("/items/0/cityId").asText());
    }
}
