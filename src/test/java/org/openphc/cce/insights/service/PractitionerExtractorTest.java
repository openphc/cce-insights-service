package org.openphc.cce.insights.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PractitionerExtractorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static PractitionerExtractor.PractitionerRef extract(String body) {
        return PractitionerExtractor.extract(JSON.readTree(body));
    }

    @Test
    void conditionAsserter_thenRecorder() {
        assertThat(extract("""
                {"resourceType":"Condition","asserter":{"reference":"Practitioner/A","display":"Dr A"},
                 "recorder":{"reference":"Practitioner/R"}}"""))
                .isEqualTo(new PractitionerExtractor.PractitionerRef("Practitioner/A", "Dr A"));
        assertThat(extract("""
                {"resourceType":"AllergyIntolerance","recorder":{"reference":"Practitioner/R"}}"""))
                .isEqualTo(new PractitionerExtractor.PractitionerRef("Practitioner/R", null));
    }

    @Test
    void compositionAuthorArray_andMedicationDispensePerformerActor() {
        assertThat(extract("""
                {"resourceType":"Composition","author":[{"reference":"Organization/O"},{"reference":"Practitioner/C"}]}""")
                .reference()).isEqualTo("Practitioner/C");
        assertThat(extract("""
                {"resourceType":"MedicationDispense","performer":[{"actor":{"reference":"Practitioner/D"}}]}""")
                .reference()).isEqualTo("Practitioner/D");
    }

    @Test
    void aNonPractitionerReference_orABlankDisplay_isNotAName() {
        assertThat(extract("""
                {"resourceType":"Condition","asserter":{"reference":"Patient/X"}}""")).isNull();
        PractitionerExtractor.PractitionerRef blank = extract("""
                {"resourceType":"Condition","asserter":{"reference":"Practitioner/B","display":"  "}}""");
        assertThat(blank.display()).isNull();
        assertThat(blank.label()).isEqualTo("B");
    }

    @Test
    void collectDisplays_findsPractitionerDisplaysAnywhereInTheBody() {
        JsonNode body = JSON.readTree("""
                {"resourceType":"ServiceRequest",
                 "requester":{"reference":"Practitioner/R","display":"Mercy Kawira"},
                 "performer":[{"reference":"Organization/O","display":"Embu"}],
                 "note":[{"authorReference":{"reference":"Practitioner/N","display":"Gilbert"}}],
                 "supportingInfo":[{"reference":"Practitioner/Z"}]}""");
        Map<String, String> displays = new LinkedHashMap<>();

        PractitionerExtractor.collectDisplays(body, displays);

        assertThat(displays).containsExactlyInAnyOrderEntriesOf(Map.of(
                "Practitioner/R", "Mercy Kawira", "Practitioner/N", "Gilbert"));
    }
}
