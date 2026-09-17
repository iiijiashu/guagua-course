package com.example.npucourse.data.migration

data class LegacyUpgradeStatus(
    val database: LegacyV3MigrationStatus = LegacyV3MigrationStatus(),
    val settings: LegacySettingsMigrationStatus = LegacySettingsMigrationStatus(),
    val alarms: LegacyAlarmCleanupStatus = LegacyAlarmCleanupStatus()
) {
    val blocksDefaultInitialization: Boolean
        get() = database.blocksDefaultInitialization
}
