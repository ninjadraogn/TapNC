package com.example.nfc

import com.example.data.RoutineActionData
import com.example.data.TagLockState

object Ntag215Constants {
    const val TAPFLOW_MIME_TYPE = "application/vnd.tapflow.routine+json"
    const val NTAG215_USABLE_NDEF_BYTES = 504
    const val NTAG215_TOTAL_PAGES = 135
    const val NTAG215_FIRST_USER_PAGE = 4
    const val NTAG215_LAST_USER_PAGE = 129
    const val NTAG215_PAGE_CFG0 = 0x83 // Page 131: MIRROR, RFUI, MIRROR_PAGE, AUTH0
    const val NTAG215_PAGE_CFG1 = 0x84 // Page 132: ACCESS, AUTHLIM
    const val NTAG215_PAGE_PWD = 0x85  // Page 133: 32-bit PWD
    const val NTAG215_PAGE_PACK = 0x86 // Page 134: 16-bit PACK + RFUI
    const val NDEF_TLV_OVERHEAD_BYTES = 4 // Type (1) + Length (1 or 3) + Terminator TLV (1)
}

enum class TagLockMode(val displayLabel: String) {
    NONE("Keep Writable"),
    PASSWORD_PROTECT("Password Protect (Reversible)"),
    PERMANENT_READ_ONLY("Lock Read-Only (Permanent)")
}

enum class TagCompatibilityMode(val displayLabel: String) {
    TAPFLOW_ANDROID("Android (TapNC)"),
    UNIVERSAL_WEB_LINK("Any Phone / iPhone")
}

enum class Ntag215ErrorCode(val title: String, val recoveryHint: String) {
    PAYLOAD_EMPTY(
        "Empty JSON Payload",
        "Enter a valid JSON object or add at least one smart home action before writing."
    ),
    JSON_INVALID(
        "Invalid JSON Syntax",
        "Fix JSON formatting (matching braces, quotes, and commas) before writing to NTAG215."
    ),
    PAYLOAD_EXCEEDS_504_BYTES(
        "Exceeds NTAG215 504-Byte Limit",
        "Shorten labels/URLs, disable the AAR record, or tap 'AI Optimize' to compress under 504 bytes."
    ),
    PAYLOAD_EXCEEDS_TAG_CAPACITY(
        "Payload Larger Than Detected Tag",
        "The scanned tag reports less usable NDEF memory than required. Use a genuine NTAG215 (504B) tag."
    ),
    TAG_READ_ONLY(
        "Tag Is Permanently Locked",
        "This tag's lock bits are fused read-only and cannot be modified. Use a fresh writable NTAG215 tag."
    ),
    TAG_NOT_NDEF_COMPATIBLE(
        "Unsupported Tag Format",
        "Tag does not expose NDEF or NdefFormatable technology. Verify it is an ISO 14443-3A NTAG215 chip."
    ),
    TAG_LOST(
        "Tag Moved Too Soon",
        "Hold the NTAG215 tag steady against the back of your phone until verification completes."
    ),
    WRITE_VERIFICATION_FAILED(
        "Write Verification Mismatch",
        "Data read back from the tag did not match the written JSON. Hold steady and retry."
    ),
    LOCK_NOT_SUPPORTED(
        "Hardware Lock Unsupported",
        "Payload was written, but this tag reported that NDEF makeReadOnly() is unsupported."
    ),
    LOCK_FAILED(
        "Tag Locking Failed",
        "Payload was written, but fusing read-only lock bits failed. Keep the tag steady and retry lock in Inspector."
    ),
    PASSWORD_INVALID(
        "Invalid 4-Byte Password",
        "NTAG215 passwords must be exactly 4 ASCII characters (e.g., 4920 or HOME)."
    ),
    PASSWORD_AUTH_FAILED(
        "Tag Password Authentication Failed",
        "The tag rejected the 4-byte NTAG215 password. Verify the unlock password and try again."
    ),
    PASSWORD_CONFIG_FAILED(
        "Password Protection Failed",
        "Payload was written, but writing NTAG215 PWD/AUTH0 config pages failed. Confirm chip is genuine NTAG215."
    ),
    UNIVERSAL_URI_UNSUPPORTED(
        "Universal Web Link Requires an HTTPS/LAN URL",
        "Phones without TapNC can only open standard web links (like an IFTTT Webhook or Shelly GET URL). Switch to 'Android (TapNC)' for direct Kasa/Tapo Wi-Fi control, or add an IFTTT Webhook step."
    ),
    IO_ERROR(
        "NFC Communication Error",
        "An NFC I/O error interrupted the transfer. Remove cases/metal interference and tap again."
    )
}

data class PayloadValidationResult(
    val validJson: Boolean,
    val withinCapacity: Boolean,
    val minifiedJson: String,
    val jsonPayloadBytes: Int,
    val mimeHeaderBytes: Int,
    val aarBytes: Int,
    val tlvOverheadBytes: Int,
    val totalNdefBytes: Int,
    val maxAllowedBytes: Int = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES,
    val errorCode: Ntag215ErrorCode? = null,
    val errorMessage: String? = null,
    val warningMessage: String? = null
) {
    val canWrite: Boolean get() = validJson && withinCapacity && errorCode == null
    val remainingBytes: Int get() = maxAllowedBytes - totalNdefBytes
    val utilizationFraction: Float get() =
        if (maxAllowedBytes <= 0) 1f else (totalNdefBytes.toFloat() / maxAllowedBytes.toFloat()).coerceIn(0f, 1.5f)
}

enum class Ntag215PageRegion(val label: String) {
    HEADER_UID("UID / LOCK"),
    CAPABILITY("CC"),
    USER_NDEF("USER DATA"),
    DYNAMIC_LOCK("DYN LOCK"),
    CONFIG("CFG0/CFG1"),
    PASSWORD("PWD / PACK")
}

data class Ntag215MemoryPage(
    val pageIndex: Int,
    val bytes: ByteArray,
    val region: Ntag215PageRegion
) {
    val hexString: String
        get() = bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    val asciiString: String
        get() = bytes.map { b ->
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) c.toChar() else '.'
        }.joinToString("")
}

data class ParsedRoutinePayload(
    val schemaVersion: Int,
    val routineName: String,
    val routineId: String?,
    val actions: List<RoutineActionData>,
    val rawJson: String,
    val customGenericJson: Boolean,
    val behaviorMode: com.example.automation.TagBehaviorMode = com.example.automation.TagBehaviorMode.STANDARD,
    val secondaryActions: List<RoutineActionData> = emptyList(),
    val scheduleStartHour: Int = 21,
    val scheduleEndHour: Int = 6
)

data class Ntag215WriteRequest(
    val rawJson: String,
    val universalUri: String? = null,
    val includeAar: Boolean = true,
    val aarPackageName: String = "",
    val lockMode: TagLockMode = TagLockMode.NONE,
    val newPassword: String = "",
    val unlockPassword: String = "",
    val label: String = "NTAG215 Tag",
    val room: String = "Living Room",
    val routineId: String? = null
)

data class Ntag215Inspection(
    val tagUid: String,
    val chipType: String,
    val ntag215Detected: Boolean,
    val totalPages: Int,
    val usableCapacityBytes: Int,
    val currentUsedBytes: Int,
    val writable: Boolean,
    val canMakeReadOnly: Boolean,
    val lockState: TagLockState,
    val auth0Page: Int?,
    val recordCount: Int,
    val primaryMimeType: String?,
    val decodedJson: String?,
    val parsedPayload: ParsedRoutinePayload?,
    val techList: List<String>,
    val memoryPages: List<Ntag215MemoryPage> = emptyList()
)

sealed interface Ntag215OperationResult {
    data class WriteSuccess(
        val tagUid: String,
        val chipType: String,
        val bytesWritten: Int,
        val maxCapacityBytes: Int,
        val verifiedReadBack: Boolean,
        val resultingLockState: TagLockState,
        val minifiedJson: String
    ) : Ntag215OperationResult

    data class InspectSuccess(
        val inspection: Ntag215Inspection
    ) : Ntag215OperationResult

    data class SecuritySuccess(
        val tagUid: String,
        val chipType: String,
        val newLockState: TagLockState,
        val summary: String
    ) : Ntag215OperationResult

    data class Failure(
        val code: Ntag215ErrorCode,
        val technicalDetail: String,
        val tagUid: String? = null
    ) : Ntag215OperationResult
}
