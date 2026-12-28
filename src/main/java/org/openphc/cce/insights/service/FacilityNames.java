package org.openphc.cce.insights.service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    /**
     * The names that more than one facility carries, so a list can show such a facility's ID beside
     * its name. Names compare trimmed and case-insensitively, the form {@link #isShared} checks. A
     * facility whose "name" is its own ID (no name known) or is blank doesn't count.
     */
    public static Set<String> sharedNames(Map<String, String> namesById) {
        Map<String, Set<String>> idsByName = new HashMap<>();
        namesById.forEach((id, name) -> {
            if (id == null || name == null || name.isBlank() || name.equals(id)) return;
            idsByName.computeIfAbsent(normalize(name), k -> new HashSet<>()).add(id);
        });
        Set<String> shared = new HashSet<>();
        idsByName.forEach((name, ids) -> { if (ids.size() > 1) shared.add(name); });
        return shared;
    }

    /** Whether {@code name} is one of {@code sharedNames}, as {@link #sharedNames} gave them. */
    public static boolean isShared(Set<String> sharedNames, String name) {
        return name != null && sharedNames.contains(normalize(name));
    }

    private static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
