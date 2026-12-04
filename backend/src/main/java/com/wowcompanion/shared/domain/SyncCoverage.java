package com.wowcompanion.shared.domain;

public record SyncCoverage(
        long transportRecords,
        long rightsClearedRecords,
        long usableRecords,
        long excludedRightsRecords,
        long excludedContractRecords) {
    public SyncCoverage {
        if (transportRecords < 0 || rightsClearedRecords < 0 || usableRecords < 0
                || excludedRightsRecords < 0 || excludedContractRecords < 0
                || rightsClearedRecords > transportRecords
                || usableRecords > rightsClearedRecords
                || excludedRightsRecords > transportRecords
                || excludedContractRecords > rightsClearedRecords
                || usableRecords + excludedContractRecords > rightsClearedRecords
                || rightsClearedRecords + excludedRightsRecords > transportRecords) {
            throw new IllegalArgumentException("Synchronization coverage counts are inconsistent.");
        }
    }

    public static SyncCoverage unspecified(long usableRecords) {
        return new SyncCoverage(usableRecords, usableRecords, usableRecords, 0, 0);
    }
}
