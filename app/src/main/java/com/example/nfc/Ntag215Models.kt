package com.example.nfc

import com.example.data.RoutineActionData
import com.example.data.TagLockState

object Ntag215Constants {
    const val TAPFLOW_MIME_TYPE = "application/vnd.tapflow.routine+json"
    const val NTAG213_USABLE_NDEF_BYTES = 144
    const val NTAG215_USABLE_NDEF_BYTES = 504
    const val NTAG216_USABLE_NDEF_BYTES = 888
    const val MIFARE_CLASSIC_1K_NDEF_BYTES = 716
    const val TYPE4_DEFAULT_NDEF_BYTES = 2048
    const val TYPE5_DEFAULT_NDEF_BYTES = 256
    const val MAX_SUPPORTED_NDEF_BYTES = 8192

    const val NTAG213_TOTAL_PAGES = 45
    const val NTAG215_TOTAL_PAGES = 135
    const val NTAG216_TOTAL_PAGES = 231
    const val NTAG215_FIRST_USER_PAGE = 4
    const val NTAG215_LAST_USER_PAGE = 129
    const val NTAG215_PAGE_CFG0 = 0x83 // Page 131: MIRROR, RFUI, MIRROR_PAGE, AUTH0
    const val NTAG215_PAGE_CFG1 = 0x84 // Page 132: ACCESS, AUTHLIM
    const val NTAG215_PAGE_PWD = 0x85  // Page 133: 32-bit PWD
    const val NTAG215_PAGE_PACK = 0x86 // Page 134: 16-bit PACK + RFUI
    const val NDEF_TLV_OVERHEAD_BYTES = 4 // Type (1) + Length (1 or 3) + Terminator TLV (1)
}

/**
 * Hardware configuration page layout for NXP NTAG213, NTAG215, and NTAG216 chips.
 * All three share the exact same PWD_AUTH (0x1B) and WRITE (0xA2) protocol at chip-specific pages.
 */
data class Ntag21xConfigPages(
    val chipName: String,
    val totalPages: Int,
    val usableBytes: Int,
    val dynamicLockPage: Int,
    val cfg0Page: Int,
    val cfg1Page: Int,
    val pwdPage: Int,
    val packPage: Int,
    val maxProtectedPage: Int
) {
    companion object {
        val NTAG213 = Ntag21xConfigPages(
            chipName = "NTAG213",
            totalPages = 45,
            usableBytes = 144,
            dynamicLockPage = 40,
            cfg0Page = 0x29, // 41
            cfg1Page = 0x2A, // 42
            pwdPage = 0x2B,  // 43
            packPage = 0x2C, // 44
            maxProtectedPage = 0x28
        )
        val NTAG215 = Ntag21xConfigPages(
            chipName = "NTAG215",
            totalPages = 135,
            usableBytes = 504,
            dynamicLockPage = 130,
            cfg0Page = 0x83, // 131
            cfg1Page = 0x84, // 132
            pwdPage = 0x85,  // 133
            packPage = 0x86, // 134
            maxProtectedPage = 0x81
        )
        val NTAG216 = Ntag21xConfigPages(
            chipName = "NTAG216",
            totalPages = 231,
            usableBytes = 888,
            dynamicLockPage = 226,
            cfg0Page = 0xE3, // 227
            cfg1Page = 0xE4, // 228
            pwdPage = 0xE5,  // 229
            packPage = 0xE6, // 230
            maxProtectedPage = 0xE1
        )

        fun forStorageByte(storageByte: Int): Ntag21xConfigPages? = when (storageByte) {
            0x0F -> NTAG213
            0x11 -> NTAG215
            0x13 -> NTAG216
            else -> null
        }

        fun forTotalPages(totalPages: Int): Ntag21xConfigPages? = when (totalPages) {
            45 -> NTAG213
            135 -> NTAG215
            231 -> NTAG216
            else -> null
        }
    }
}

/**
 * Target NFC tag profile selector in Studio so users can size payloads accurately for
 * NTAG213, NTAG215, NTAG216, MIFARE Classic 1K, Type 4 (DESFire/NTAG 424), Type 5 (ISO 15693), or Auto.
 */
enum class NfcTagProfile(
    val shortLabel: String,
    val subtitle: String,
    val capacityBytes: Int,
    val supportsNtagPassword: Boolean
) {
    NTAG215("NTAG215 (504B)", "Standard stickers, cards & coins", 504, true),
    NTAG213("NTAG213 (144B)", "Compact stickers & keyfobs (turn AAR off to save 46B)", 144, true),
    NTAG216("NTAG216 (888B)", "High-capacity multi-device routines", 888, true),
    MIFARE_CLASSIC_1K("MIFARE 1K (716B)", "Classic keycards & fobs", 716, false),
    TYPE4_DESFIRE("Type 4 / DESFire (2KB)", "ISO-DEP, DESFire EV1–EV3 & NTAG 424", 2048, false),
    TYPE5_ISO15693("Type 5 / ICODE (256B)", "ISO 15693, ICODE SLIX & ST25TV", 256, false),
    AUTO("Any Tag (Auto)", "Adapts to the scanned tag's actual capacity (up to 8KB)", 8192, false)
}

enum class TagLockMode(val displayLabel: String) {
    NONE("Keep Writable"),
    PASSWORD_PROTECT("Password Protect (NTAG213/215/216)"),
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
        "Fix JSON formatting (matching braces, quotes, and commas) before writing to the NFC tag."
    ),
    PAYLOAD_EXCEEDS_504_BYTES(
        "Payload Exceeds Target Tag Capacity",
        "Shorten labels/URLs, turn off the AAR record (saves ~46B), select a larger tag profile (NTAG216 / Type 4), or tap 'Compact JSON'."
    ),
    PAYLOAD_EXCEEDS_TAG_CAPACITY(
        "Payload Larger Than Detected Tag",
        "The scanned NFC tag has less usable NDEF memory than this routine needs. Turn off AAR, shorten actions, or use a higher-capacity tag (NTAG215 / NTAG216 / Type 4)."
    ),
    TAG_READ_ONLY(
        "Tag Is Permanently Locked",
        "This tag's lock bits are fused read-only and cannot be modified. You can still bind a UID Smart Rule to it in the Lab tab, or use a fresh writable tag."
    ),
    TAG_NOT_NDEF_COMPATIBLE(
        "Tag Is Not NDEF Writable",
        "This chip does not expose writable NDEF memory. Inspect it in the Lab tab to bind a UID-only Smart Rule, or use an NTAG213/215/216, MIFARE, Type 4, or Type 5 NDEF tag."
    ),
    TAG_LOST(
        "Tag Moved Too Soon",
        "Hold the NFC tag steady against the back of your phone until verification completes."
    ),
    WRITE_VERIFICATION_FAILED(
        "Write Verification Mismatch",
        "Data read back from the tag did not match the written payload. Hold steady and retry."
    ),
    LOCK_NOT_SUPPORTED(
        "Hardware Lock Unsupported",
        "Payload was written, but this tag reported that NDEF makeReadOnly() is unsupported."
    ),
    LOCK_FAILED(
        "Tag Locking Failed",
        "Payload was written, but fusing read-only lock bits failed. Keep the tag steady and retry lock in Lab."
    ),
    PASSWORD_INVALID(
        "Invalid 4-Byte Password",
        "NTAG213/215/216 passwords must be exactly 4 ASCII characters (e.g., 4920 or HOME)."
    ),
    PASSWORD_AUTH_FAILED(
        "Tag Password Authentication Failed",
        "The tag rejected the 4-byte NTAG password. Verify the unlock password and try again."
    ),
    PASSWORD_CONFIG_FAILED(
        "Password Protection Unsupported / Failed",
        "Payload was written, but hardware PWD/AUTH0 protection is only supported on NXP NTAG213, NTAG215, and NTAG216 chips."
    ),
    UNIVERSAL_URI_UNSUPPORTED(
        "Universal Web Link Requires an HTTPS/LAN URL",
        "Phones without TapNC can only open standard web links (Home Assistant Tag URL, Alexa Routine URL, IFTTT, Shelly, or Tasmota GET). Switch to 'Android (TapNC)' for direct device protocols."
    ),
    IO_ERROR(
        "NFC Communication Error",
        "An NFC I/O error interrupted the transfer. Remove thick cases/metal interference and tap again."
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
    val label: String = "NFC Tag",
    val room: String = "Living Room",
    val routineId: String? = null,
    val targetMaxBytes: Int = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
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
    val memoryPages: List<Ntag215MemoryPage> = emptyList(),
    val nfcForumType: String = "Type 2",
    val supportsNtagPassword: Boolean = false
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
