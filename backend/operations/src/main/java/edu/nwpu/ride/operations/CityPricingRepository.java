package edu.nwpu.ride.operations;

import edu.nwpu.ride.operations.CityPricingController.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

interface CityPricingRepository {
    List<City> page(boolean admin, Boolean enabled, String cursor, int limit);
    void save(City city);
    City city(String id);
    PricingRule savePricing(String cityId, String vehicleType, PricingInput input);
    List<PricingRule> rules(String id);
    PricingRule rule(String id, String type);
}

@Repository
class InMemoryCityPricingRepository implements CityPricingRepository {
    private final Map<String, City> cities = new LinkedHashMap<>();
    private final Map<String, Map<String, PricingRule>> pricing = new LinkedHashMap<>();

    public synchronized List<City> page(boolean admin, Boolean enabled, String cursor, int limit) {
        return cities.values().stream()
                .filter(city -> admin || city.enabled())
                .filter(city -> enabled == null || enabled == city.enabled())
                .filter(city -> city.cityId().compareTo(cursor) > 0)
                .sorted(java.util.Comparator.comparing(City::cityId))
                .limit(limit + 1L).toList();
    }

    public synchronized void save(City city) { cities.put(city.cityId(), city); }
    public synchronized City city(String id) { return cities.get(id); }

    public synchronized PricingRule savePricing(String cityId, String vehicleType, PricingInput input) {
        var rules = pricing.computeIfAbsent(cityId, ignored -> new LinkedHashMap<>());
        var prior = rules.get(vehicleType);
        var rule = new PricingRule(cityId, vehicleType, prior == null ? 1 : prior.version() + 1,
                input.baseFareCents(), input.perKmCents(), input.perMinuteCents(), input.minimumFareCents(),
                input.poolDiscountBps());
        rules.put(vehicleType, rule);
        return rule;
    }

    public synchronized List<PricingRule> rules(String id) {
        return List.copyOf(pricing.getOrDefault(id, Map.of()).values());
    }

    public synchronized PricingRule rule(String id, String type) {
        return pricing.getOrDefault(id, Map.of()).get(type);
    }
}
