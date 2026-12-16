package edu.nwpu.ride.operations;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@RestController
class CityPricingController {
    private final CityPricingRepository repository;
    private final RestClient identity;
    private final byte[] serviceCredential;

    CityPricingController(CityPricingRepository repository, @Value("${IDENTITY_SERVICE_URI:http://127.0.0.1:8081}") String identityUrl,
                          @Value("${operations.service-token:}") String serviceToken) {
        this.repository = repository;
        identity = RestClient.create(identityUrl);
        serviceCredential = ("Bearer " + serviceToken).getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/api/operations/cities")
    synchronized ResponseEntity<?> cities(@RequestHeader(value = "Authorization", required = false) String auth,
                                          @RequestParam(required = false) Boolean enabled,
                                          @RequestParam(defaultValue = "20") int limit,
                                          @RequestParam(defaultValue = "") String cursor) {
        var caller = caller(auth);
        if (caller.status() != 200) return error(caller.status(), caller.code());
        if (limit < 1 || limit > 100) return error(400, "INVALID_REQUEST");
        boolean admin = caller.canManage();
        var matching = repository.page(admin, enabled, cursor, limit);
        if (matching.size() <= limit) return ResponseEntity.ok(Map.of("items", matching));
        return ResponseEntity.ok(Map.of("items", matching.subList(0, limit),
                "nextCursor", matching.get(limit - 1).cityId()));
    }

    @PutMapping("/api/operations/admin/cities/{cityId}")
    synchronized ResponseEntity<?> saveCity(@RequestHeader(value = "Authorization", required = false) String auth,
                                             @PathVariable String cityId, @RequestBody CityInput input) {
        var denied = requireCityAdmin(auth);
        if (denied != null) return denied;
        if (cityId.isBlank() || input.name() == null || input.name().isBlank() || input.enabled() == null) {
            return error(400, "INVALID_REQUEST");
        }
        var city = new City(cityId, input.name().strip(), input.enabled());
        repository.save(city);
        return ResponseEntity.ok(city);
    }

    @PutMapping("/api/operations/admin/cities/{cityId}/pricing/{vehicleType}")
    synchronized ResponseEntity<?> savePricing(@RequestHeader(value = "Authorization", required = false) String auth,
                                                @PathVariable String cityId, @PathVariable String vehicleType,
                                                @RequestBody JsonNode body) {
        var denied = requireCityAdmin(auth);
        if (denied != null) return denied;
        if (repository.city(cityId) == null) return error(404, "CITY_NOT_FOUND");
        var input = PricingInput.parse(body);
        if (input == null || !input.valid()) return error(400, "INVALID_REQUEST");
        if (!validType(vehicleType)) return error(400, "INVALID_REQUEST");
        var rule = repository.savePricing(cityId, vehicleType, input);
        return ResponseEntity.ok(rule);
    }

    @GetMapping("/api/operations/admin/cities/{cityId}/pricing")
    synchronized ResponseEntity<?> listPricing(@RequestHeader(value = "Authorization", required = false) String auth,
                                                @PathVariable String cityId) {
        var denied = requireCityAdmin(auth);
        if (denied != null) return denied;
        if (repository.city(cityId) == null) return error(404, "CITY_NOT_FOUND");
        return ResponseEntity.ok(Map.of("rules", repository.rules(cityId)));
    }

    @GetMapping("/internal/operations/cities/{cityId}/pricing/{vehicleType}")
    synchronized ResponseEntity<?> getPricing(@RequestHeader(value = "Authorization", required = false) String auth,
                                               @PathVariable String cityId, @PathVariable String vehicleType) {
        if (auth == null) return error(401, "UNAUTHENTICATED");
        if (serviceCredential.length == 7 || !MessageDigest.isEqual(serviceCredential, auth.getBytes(StandardCharsets.UTF_8))) {
            return error(403, "FORBIDDEN");
        }
        if (!validType(vehicleType)) return error(400, "INVALID_REQUEST");
        var city = repository.city(cityId);
        if (city == null) return error(404, "CITY_NOT_FOUND");
        if (!city.enabled()) return error(409, "CITY_DISABLED");
        var rule = repository.rule(cityId, vehicleType);
        return rule == null ? error(404, "PRICING_NOT_FOUND") : ResponseEntity.ok(rule);
    }

    ResponseEntity<?> requireAdmin(String auth) {
        var caller = caller(auth);
        if (caller.status() != 200) return error(caller.status(), caller.code());
        return "ADMIN".equals(caller.role()) ? null : error(403, "FORBIDDEN");
    }

    private ResponseEntity<?> requireCityAdmin(String auth) {
        var caller = caller(auth);
        if (caller.status() != 200) return error(caller.status(), caller.code());
        return caller.canManage() ? null : error(403, "FORBIDDEN");
    }

    Caller caller(String auth) {
        if (auth == null || !auth.startsWith("Bearer ")) return new Caller(401, "UNAUTHENTICATED", "");
        try {
            var profile = identity.get().uri("/api/identity/me").header("Authorization", auth).retrieve().body(Map.class);
            if (profile == null) return new Caller(503, "IDENTITY_UNAVAILABLE", "");
            return new Caller(200, "", String.valueOf(profile.get("activeRole")),
                    profile.get("permissions") instanceof List<?> permissions && permissions.contains("admin:operations"));
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode() == HttpStatus.UNAUTHORIZED) return new Caller(401, "UNAUTHENTICATED", "");
            return new Caller(503, "IDENTITY_UNAVAILABLE", "");
        } catch (RestClientException failure) {
            return new Caller(503, "IDENTITY_UNAVAILABLE", "");
        }
    }

    static ResponseEntity<?> error(int status, String code) {
        return ResponseEntity.status(status).body(Map.of("code", code));
    }

    record Caller(int status, String code, String role, boolean operations) {
        Caller(int status, String code, String role) { this(status, code, role, false); }
        boolean canManage() { return "ADMIN".equals(role) && operations; }
    }

    private static boolean validType(String type) {
        return "ECONOMY".equals(type) || "COMFORT".equals(type);
    }
    record CityInput(String name, Boolean enabled) {}
    record City(String cityId, String name, boolean enabled) {}
    record PricingInput(Long baseFareCents, Long perKmCents, Long perMinuteCents, Long minimumFareCents,
                        Integer poolDiscountBps) {
        static PricingInput parse(JsonNode body) {
            for (String key : List.of("baseFareCents", "perKmCents", "perMinuteCents", "minimumFareCents", "poolDiscountBps")) {
                var value = body.path(key);
                if (!value.isIntegralNumber() || !value.canConvertToLong()) return null;
            }
            if (!body.path("poolDiscountBps").canConvertToInt()) return null;
            return new PricingInput(body.get("baseFareCents").longValue(), body.get("perKmCents").longValue(),
                    body.get("perMinuteCents").longValue(), body.get("minimumFareCents").longValue(),
                    body.get("poolDiscountBps").intValue());
        }

        boolean valid() {
            return baseFareCents != null && baseFareCents >= 0 && perKmCents != null && perKmCents >= 0
                    && perMinuteCents != null && perMinuteCents >= 0 && minimumFareCents != null && minimumFareCents >= 0
                    && poolDiscountBps != null && poolDiscountBps >= 1 && poolDiscountBps <= 10_000;
        }
    }
    record PricingRule(String cityId, String vehicleType, long version, long baseFareCents, long perKmCents,
                       long perMinuteCents, long minimumFareCents, int poolDiscountBps) {}
}
