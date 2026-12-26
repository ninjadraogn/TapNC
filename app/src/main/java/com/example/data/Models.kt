package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ActionType(val shortCode: String, val displayLabel: String) {
    GOOGLE_HOME("gh", "Google Home / Assistant"),
    WEBHOOK("wh", "Smart Webhook (HTTP)"),
    DEVICE_VOLUME("vol", "Device Volume Preset"),
    DEVICE_DND("dnd", "Do Not Disturb"),
    DEVICE_SETTINGS("set", "Connectivity Settings"),
    DEVICE_APP("app", "Launch App"),
    DEVICE_TIMER("tmr", "Quick Timer"),
    WAIT_DELAY("dly", "Wait Delay");

    companion object {
        fun fromNameSafe(raw: String?): ActionType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) || it.shortCode.equals(raw, ignoreCase = true) }
                ?: GOOGLE_HOME
    }
}

enum class TagLockState(val displayLabel: String) {
    WRITABLE("Writable"),
    PASSWORD_PROTECTED("Password Protected"),
    PERMANENTLY_LOCKED("Permanently Locked");

    companion object {
        fun fromNameSafe(raw: String?): TagLockState =
            entries.firstOrNull { it.name == raw } ?: WRITABLE
    }
}

enum class TriggerSource(val displayLabel: String) {
    NFC_TAP("NFC Tap"),
    MANUAL_RUN("Manual Run"),
    WRITE_VERIFY("Write Verified"),
    HOME_SHORTCUT("Home Shortcut"),
    QUICK_TILE("Quick Settings Tile");

    companion object {
        fun fromNameSafe(raw: String?): TriggerSource =
            entries.firstOrNull { it.name == raw } ?: MANUAL_RUN
    }
}

enum class ExecutionStatus(val displayLabel: String) {
    SUCCESS("Success"),
    PARTIAL("Partial"),
    FAILED("Failed");

    companion object {
        fun fromNameSafe(raw: String?): ExecutionStatus =
            entries.firstOrNull { it.name == raw } ?: FAILED
    }
}

@Keep
@IgnoreExtraProperties
data class RoutineActionData(
    val type: String = ActionType.GOOGLE_HOME.name,
    val label: String = "",
    val target: String = "",
    val method: String = "POST",
    val payload: String = "",
    val authHeader: String = "",
    val valueInt: Long = 0L
) {
    fun actionType(): ActionType = ActionType.fromNameSafe(type)

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "type" to actionType().name,
        "label" to label.take(60),
        "target" to target.take(300),
        "method" to method.uppercase().take(10),
        "payload" to payload.take(300),
        "authHeader" to authHeader.take(200),
        "valueInt" to valueInt
    )
}

@Keep
@IgnoreExtraProperties
data class RoutineDocument(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val room: String = "Living Room",
    val iconKey: String = "home",
    val description: String = "",
    val actions: List<Map<String, Any>> = emptyList(),
    val compactJson: String = "{}",
    val estimatedBytes: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val lastTriggeredAt: Timestamp? = null
) {
    fun parsedActions(): List<RoutineActionData> = actions.map { map ->
        RoutineActionData(
            type = (map["type"] as? String) ?: ActionType.GOOGLE_HOME.name,
            label = (map["label"] as? String).orEmpty(),
            target = (map["target"] as? String).orEmpty(),
            method = (map["method"] as? String) ?: "POST",
            payload = (map["payload"] as? String).orEmpty(),
            authHeader = (map["authHeader"] as? String).orEmpty(),
            valueInt = (map["valueInt"] as? Number)?.toLong() ?: 0L
        )
    }
}

@Keep
@IgnoreExtraProperties
data class NfcTagDocument(
    @DocumentId val id: String = "",
    val userId: String = "",
    val tagUid: String = "",
    val label: String = "",
    val room: String = "",
    val routineId: String = "",
    val chipType: String = "NTAG215",
    val payloadJson: String = "{}",
    val payloadBytes: Long = 0L,
    val maxCapacityBytes: Long = 504L,
    val lockState: String = TagLockState.WRITABLE.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val lastWrittenAt: Timestamp? = null,
    val lastTappedAt: Timestamp? = null
) {
    fun parsedLockState(): TagLockState = TagLockState.fromNameSafe(lockState)
}

@Keep
@IgnoreExtraProperties
data class ExecutionLogDocument(
    @DocumentId val id: String = "",
    val userId: String = "",
    val routineName: String = "",
    val routineId: String = "",
    val tagUid: String = "",
    val triggerSource: String = TriggerSource.MANUAL_RUN.name,
    val status: String = ExecutionStatus.SUCCESS.name,
    val stepSummary: String = "",
    val errorDetail: String = "",
    @ServerTimestamp val executedAt: Timestamp? = null
) {
    fun parsedSource(): TriggerSource = TriggerSource.fromNameSafe(triggerSource)
    fun parsedStatus(): ExecutionStatus = ExecutionStatus.fromNameSafe(status)
}
