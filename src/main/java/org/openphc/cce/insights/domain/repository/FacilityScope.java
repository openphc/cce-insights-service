package org.openphc.cce.insights.domain.repository;

/**
 * The facilities a request is limited to, from the global Facility and County filters, carried
 * as one string in the {@code facilityId} argument the services and repositories already take:
 * <ul>
 *   <li>null: every facility;</li>
 *   <li>a facility ID: that facility (the Facility filter wins over County, as the UI only offers
 *       the facilities of the chosen county);</li>
 *   <li>{@code county:<name>}: every facility whose {@code district_name} in the {@code facility}
 *       reference table is that county;</li>
 *   <li>{@code county:__none__} (the request's {@code county=__none__}, {@link #NO_COUNTY}): every
 *       facility with no county: a blank {@code district_name}, or not in the facility table.</li>
 * </ul>
 * One string keeps every existing signature and cache key, which already include
 * {@code facilityId}, and gives each scope its own key.
 */
public final class FacilityScope {

    static final String COUNTY_PREFIX = "county:";
    /** The {@code county} value that asks for the facilities with no county. */
    public static final String NO_COUNTY = "__none__";

    private FacilityScope() {}

    /** The scope for the request's {@code facilityId} and {@code county} parameters; blank ones are ignored. */
    public static String of(String facilityId, String county) {
        if (facilityId != null && !facilityId.isBlank()) return facilityId;
        if (county != null && !county.isBlank()) return COUNTY_PREFIX + county.trim();
        return null;
    }

    /** The county a scope names, or null when it is a facility ID or every facility. */
    public static String county(String scope) {
        return scope != null && scope.startsWith(COUNTY_PREFIX)
                ? scope.substring(COUNTY_PREFIX.length()) : null;
    }

    /**
     * Whether a facility with this ID and county is in the scope: for lists the service builds
     * in memory, such as the facility ranking, the hotspots and events by facility.
     */
    public static boolean includes(String scope, String facilityId, String facilityCounty) {
        if (scope == null || scope.isEmpty()) return true;
        String county = county(scope);
        if (county == null) return scope.equals(facilityId);
        boolean hasCounty = facilityCounty != null && !facilityCounty.isBlank();
        if (NO_COUNTY.equals(county)) return !hasCounty;
        return hasCounty && county.equalsIgnoreCase(facilityCounty.trim());
    }
}
