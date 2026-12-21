package io.github.magisk317.relay.ui.home.settings

data class SettingsBackupDialogEventBindings(
    val backupInspectionEventId: Long? = null,
    val restoreEventId: Long? = null,
) {
    fun needsBackupInspectionInitialization(eventId: Long): Boolean =
        backupInspectionEventId != eventId

    fun needsRestoreInitialization(eventId: Long): Boolean = restoreEventId != eventId

    fun bindBackupInspection(eventId: Long): SettingsBackupDialogEventBindings =
        copy(backupInspectionEventId = eventId)

    fun bindRestore(eventId: Long): SettingsBackupDialogEventBindings =
        copy(restoreEventId = eventId)

    fun clearBackupInspection(): SettingsBackupDialogEventBindings =
        copy(backupInspectionEventId = null)

    fun clearRestore(): SettingsBackupDialogEventBindings = copy(restoreEventId = null)
}
