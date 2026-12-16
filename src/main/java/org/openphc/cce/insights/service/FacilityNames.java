package org.openphc.cce.insights.service;

import java.util.HashMap;
import java.util.Map;
import org.openphc.cce.insights.domain.repository.MatcherEventLogRepository;

/**
 * Facility names in the order the facility ranking uses them: the facility table first, then the
 * name carried on the facility's events. A facility with neither is absent; callers show its ID.
 */
public final class FacilityNames {

    private FacilityNames() {
    }

    public static Map<String, String> byId(MatcherEventLogRepository repository) {
        Map<String, String> names = new HashMap<>();
        for (Object[] row : repository.findFacilityNames()) {
            names.put((String) row[0], (String) row[1]);
        }
        for (Object[] row : repository.findRegisteredFacilities()) {
            String registeredName = (String) row[1];
            if (registeredName != null && !registeredName.isBlank()) {
                names.put((String) row[0], registeredName);
            }
        }
        return names;
    }
}
