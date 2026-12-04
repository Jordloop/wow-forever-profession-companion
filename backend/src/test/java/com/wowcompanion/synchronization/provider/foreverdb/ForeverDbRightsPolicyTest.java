package com.wowcompanion.synchronization.provider.foreverdb;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForeverDbRightsPolicyTest {
    private final ForeverDbRightsPolicy policy = new ForeverDbRightsPolicy();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void acceptsMissingNullAndEmptySourcesWithoutInventingSourceMetadata() throws Exception {
        var missing = policy.assess(objectMapper.readTree("{\"id\":9}"));
        var nullSources = policy.assess(objectMapper.readTree("{\"id\":10,\"sources\":null}"));
        var emptySources = policy.assess(objectMapper.readTree("{\"id\":11,\"sources\":[]}"));

        assertTrue(missing.reusable());
        assertTrue(nullSources.reusable());
        assertTrue(emptySources.reusable());
        assertNull(missing.exclusionReason());
        assertTrue(missing.sources().isEmpty());
        assertTrue(nullSources.sources().isEmpty());
        assertTrue(emptySources.sources().isEmpty());
    }

    @Test
    void acceptsDeclaredReusableLicensesWithoutAnApprovedSourceKeyList() throws Exception {
        var record = objectMapper.readTree("""
            {"sources":[
              {"key":"community","licence":"CC BY 4.0","label":"Community data","url":"https://example.org"},
              {"key":"everloot","licence":"CC BY-SA 4.0","label":"Everloot","url":"https://example.org"}
            ]}
            """);

        var result = policy.assess(record);

        assertTrue(result.reusable());
        assertEquals(2, result.sources().size());
        assertEquals("CC BY 4.0", result.sources().getFirst().licence());
        assertEquals("community", result.sources().getFirst().key());
    }

    @Test
    void rejectsOutsideSourceWithUnresolvedLicense() throws Exception {
        var unresolved = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"client","licence":"unknown","label":"Client","url":"https://example.org"}
            ]}
            """));

        assertFalse(unresolved.reusable());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", unresolved.exclusionReason());
        assertTrue(unresolved.sources().isEmpty());
    }

    @Test
    void rejectsMalformedSourceMetadataAndComparisonOnlySource() throws Exception {
        var invalid = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"licensed","licence":"MIT","label":"Licensed","url":"javascript:alert(1)"}
            ]}
            """));
        var comparisonOnly = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"vmangos","licence":"GPL-2.0-or-later","label":"Comparison","url":"https://example.org"}
            ]}
            """));
        var malformedSources = policy.assess(objectMapper.readTree("""
            {"sources":{"key":"community","licence":"MIT"}}
            """));
        var mismatchedForeverDbUrl = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"foreverdb","licence":"GPL-3.0","label":"ForeverDB","url":"https://example.org"}
            ]}
            """));

        assertEquals("SOURCE_EVIDENCE_INVALID", invalid.exclusionReason());
        assertEquals("SOURCE_EVIDENCE_INVALID", malformedSources.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", comparisonOnly.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", mismatchedForeverDbUrl.exclusionReason());
    }
}
