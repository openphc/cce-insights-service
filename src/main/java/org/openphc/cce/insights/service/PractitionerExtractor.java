package org.openphc.cce.insights.service;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/**
 * Extracts a Practitioner reference/display pair directly from a FHIR resource body.
 *
 * <p>Requires an actual {@code Practitioner/...} reference to match (a display-only value with
 * no reference is useless as a grouping key for a practitioner leaderboard). The practitioner
 * ranking, events by practitioner and the patient timeline all use it, so a practitioner is
 * found on the same events everywhere. Covers the fields the resource types carry a practitioner
 * in, tried in this order:
 * <ul>
 *   <li>{@code Encounter.participant[].individual}</li>
 *   <li>{@code performer[]}: a flat Reference (Observation, Consent, ServiceRequest,
 *       DiagnosticReport) or one wrapped under "actor" (Procedure, MedicationDispense,
 *       Immunization)</li>
 *   <li>{@code requester} (MedicationRequest, ServiceRequest)</li>
 *   <li>{@code asserter}, then {@code recorder} (Condition, AllergyIntolerance, Procedure)</li>
 *   <li>{@code author}: an array (Composition) or a single Reference (CarePlan)</li>
 * </ul>
 */
final class PractitionerExtractor {

    /**
     * The FHIR resource types {@link #extract} can find a practitioner in. The practitioner
     * candidate query reads only these: see
     * {@code MatcherEventLogRepositoryImpl#PRACTITIONER_RESOURCE_TYPES}, which must list the same.
     */
    static final List<String> RESOURCE_TYPES = List.of(
            "Encounter", "Observation", "Condition", "AllergyIntolerance", "Consent",
            "ServiceRequest", "MedicationRequest", "MedicationDispense", "Procedure",
            "DiagnosticReport", "Immunization", "Composition", "CarePlan");

    private PractitionerExtractor() {}

    record PractitionerRef(String reference, String display) {

        /** The name to show: the display, else the ID without its "Practitioner/" prefix. */
        String label() {
            return display != null ? display : bareId(reference);
        }
    }

    static PractitionerRef extract(JsonNode root) {
        JsonNode participants = root.get("participant");
        if (participants != null && participants.isArray()) {
            for (JsonNode p : participants) {
                PractitionerRef found = fromReference(p.get("individual"));
                if (found != null) return found;
            }
        }

        JsonNode performers = root.get("performer");
        if (performers != null && performers.isArray()) {
            for (JsonNode perf : performers) {
                // Procedure etc. wrap the reference under "actor"; Observation/Consent put it directly.
                JsonNode target = perf.has("actor") ? perf.get("actor") : perf;
                PractitionerRef found = fromReference(target);
                if (found != null) return found;
            }
        }

        for (String field : new String[]{"requester", "asserter", "recorder"}) {
            PractitionerRef found = fromReference(root.get(field));
            if (found != null) return found;
        }

        JsonNode author = root.get("author");
        if (author != null && author.isArray()) {
            for (JsonNode a : author) {
                PractitionerRef found = fromReference(a);
                if (found != null) return found;
            }
        } else {
            PractitionerRef found = fromReference(author);
            if (found != null) return found;
        }

        return null;
    }

    /**
     * Puts every Practitioner reference in the body that carries a display, anywhere in it, into
     * {@code displays} (reference to display; the first display seen for a reference is kept).
     */
    static void collectDisplays(JsonNode node, Map<String, String> displays) {
        if (node == null) return;
        if (node.isArray()) {
            for (JsonNode child : node) collectDisplays(child, displays);
            return;
        }
        if (!node.isObject()) return;
        PractitionerRef found = fromReference(node);
        if (found != null && found.display() != null) {
            displays.putIfAbsent(found.reference(), found.display());
        }
        for (JsonNode child : node) collectDisplays(child, displays);
    }

    /** "Practitioner/ABC" → "ABC". */
    static String bareId(String reference) {
        if (reference == null) return null;
        int slash = reference.indexOf('/');
        return slash >= 0 ? reference.substring(slash + 1) : reference;
    }

    private static PractitionerRef fromReference(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        String ref = node.has("reference") ? node.get("reference").asString(null) : null;
        if (ref == null || !ref.startsWith("Practitioner/")) return null;
        String display = node.has("display") ? node.get("display").asString(null) : null;
        if (display != null && display.isBlank()) display = null;
        return new PractitionerRef(ref, display);
    }
}
