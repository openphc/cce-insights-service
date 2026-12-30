package org.openphc.cce.insights.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The global Facility and County filters as one facility scope. */
class FacilityScopeTest {

    @Test
    void noFilterIsEveryFacility() {
        assertThat(FacilityScope.of(null, null)).isNull();
        assertThat(FacilityScope.of(" ", "")).isNull();
        assertThat(FacilityScope.includes(null, "FAC-1", null)).isTrue();
    }

    @Test
    void aFacilityIsThatFacilityOnlyAndWinsOverTheCounty() {
        String scope = FacilityScope.of("FAC-1", "Garissa County");

        assertThat(scope).isEqualTo("FAC-1");
        assertThat(FacilityScope.county(scope)).isNull();
        assertThat(FacilityScope.includes(scope, "FAC-1", "Embu County")).isTrue();
        assertThat(FacilityScope.includes(scope, "FAC-2", "Garissa County")).isFalse();
    }

    @Test
    void aCountyIsEveryFacilityOfThatCountyIgnoringCaseAndSpaces() {
        String scope = FacilityScope.of(null, " Garissa County ");

        assertThat(FacilityScope.county(scope)).isEqualTo("Garissa County");
        assertThat(FacilityScope.includes(scope, "FAC-1", "garissa county ")).isTrue();
        assertThat(FacilityScope.includes(scope, "FAC-2", "Embu County")).isFalse();
        assertThat(FacilityScope.includes(scope, "FAC-3", null)).isFalse();
    }

    @Test
    void noCountyIsEveryFacilityWithoutACounty() {
        String scope = FacilityScope.of(null, FacilityScope.NO_COUNTY);

        assertThat(FacilityScope.includes(scope, "FAC-1", null)).isTrue();
        assertThat(FacilityScope.includes(scope, "FAC-2", "  ")).isTrue();
        assertThat(FacilityScope.includes(scope, "FAC-3", "Garissa County")).isFalse();
    }
}
