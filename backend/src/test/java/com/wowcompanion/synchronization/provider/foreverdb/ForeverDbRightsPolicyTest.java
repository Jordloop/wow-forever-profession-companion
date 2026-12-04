package com.wowcompanion.synchronization.provider.foreverdb;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForeverDbRightsPolicyTest {
    private final ForeverDbRightsPolicy policy = new ForeverDbRightsPolicy();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void acceptsExplicitlyLicensedForeverDbAndSourceContributions() throws Exception {
        var record = objectMapper.readTree("""
            {"sources":[
              {"key":"foreverdb","licence":"GPL-3.0","label":"ForeverDB","url":"https://foreverdb.net"},
              {"key":"everloot","licence":"CC BY-SA 4.0","label":"Everloot","url":"https://example.org"}
            ]}
            """);

        var result = policy.assess(record);

        assertTrue(result.reusable());
        assertEquals(2, result.sources().size());
    }

    @Test
    void rejectsMissingOrUnresolvedSourceLicensingWithoutExposingRecordValues() throws Exception {
        var missing = policy.assess(objectMapper.readTree("{\"id\":9}"));
        var unresolved = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"client","licence":"unknown","label":"Client","url":"https://example.org"}
            ]}
            """));

        assertFalse(missing.reusable());
        assertEquals("SOURCE_EVIDENCE_MISSING", missing.exclusionReason());
        assertFalse(unresolved.reusable());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", unresolved.exclusionReason());
        assertTrue(unresolved.sources().isEmpty());
    }

    @Test
    void requiresAnApprovedSourceCategoryInAdditionToAnAllowedLicense() throws Exception {
        var unrecognizedCategory = policy.assess(objectMapper.readTree("""
            {"id":9,"name":"Uncleared","sources":[
              {"key":"community","licence":"MIT","label":"Community","url":"https://example.org"}
            ]}
            """));
        var mismatchedCategoryLicense = policy.assess(objectMapper.readTree("""
            {"id":10,"name":"Uncleared","sources":[
              {"key":"foreverdb","licence":"MIT","label":"ForeverDB","url":"https://foreverdb.net"}
            ]}
            """));
        var mixedSources = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"foreverdb","licence":"GPL-3.0","label":"ForeverDB","url":"https://foreverdb.net"},
              {"key":"unknown","licence":"MIT","label":"Unknown source","url":"https://example.org"}
            ]}
            """));
        var sourceIdentityMismatch = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"cmangos","licence":"MIT","label":"Everloot","url":"https://example.org"}
            ]}
            """));
        var unrecognizedSourceKey = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"unrecognized","licence":"MIT","label":"Everloot","url":"https://example.org"}
            ]}
            """));

        assertFalse(unrecognizedCategory.reusable());
        assertFalse(mismatchedCategoryLicense.reusable());
        assertFalse(mixedSources.reusable());
        assertFalse(sourceIdentityMismatch.reusable());
        assertFalse(unrecognizedSourceKey.reusable());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", unrecognizedCategory.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", mismatchedCategoryLicense.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", mixedSources.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", sourceIdentityMismatch.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", unrecognizedSourceKey.exclusionReason());
    }

    @Test
    void rejectsInvalidSourceMetadataAndComparisonOnlySource() throws Exception {
        var invalid = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"licensed","licence":"MIT","label":"Licensed","url":"javascript:alert(1)"}
            ]}
            """));
        var comparisonOnly = policy.assess(objectMapper.readTree("""
            {"sources":[
              {"key":"vmangos","licence":"GPL-3.0","label":"Comparison","url":"https://example.org"}
            ]}
            """));

        assertEquals("SOURCE_EVIDENCE_INVALID", invalid.exclusionReason());
        assertEquals("SOURCE_LICENSE_UNRESOLVED", comparisonOnly.exclusionReason());
    }
}
