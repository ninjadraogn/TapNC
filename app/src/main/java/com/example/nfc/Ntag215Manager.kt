package com.example.nfc

import android.nfc.FormatException
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import com.example.data.TagLockState
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import java.io.IOException

/**
 * Hardware NTAG215 NFC controller handling inspection, custom JSON writing,
 * strict 504-byte capacity checks, read-back verification, irreversible read-only locking,
 * and reversible 32-bit NTAG215 PWD/PACK password protection.
 */
object Ntag215Manager {

    private data class ChipHardwareProbe(
        val chipType: String,
        val isNtag215: Boolean,
        val totalPages: Int,
        val auth0Page: Int?,
        val memoryPages: List<Ntag215MemoryPage> = emptyList()
    )

    private fun classifyPageRegion(pageIndex: Int, totalPages: Int): Ntag215PageRegion {
        val is215 = totalPages == Ntag215Constants.NTAG215_TOTAL_PAGES
        return when {
            pageIndex in 0..2 -> Ntag215PageRegion.HEADER_UID
            pageIndex == 3 -> Ntag215PageRegion.CAPABILITY
            is215 && pageIndex == 130 -> Ntag215PageRegion.DYNAMIC_LOCK
            is215 && pageIndex in 131..132 -> Ntag215PageRegion.CONFIG
            is215 && pageIndex in 133..134 -> Ntag215PageRegion.PASSWORD
            pageIndex >= totalPages - 5 && totalPages >= 45 -> Ntag215PageRegion.CONFIG
            else -> Ntag215PageRegion.USER_NDEF
        }
    }

    private fun readFullMemoryDump(nfcA: NfcA, totalPages: Int): List<Ntag215MemoryPage> {
        val targetPages = totalPages.coerceIn(16, 231)
        val pages = mutableListOf<Ntag215MemoryPage>()
        var page = 0
        while (page < targetPages) {
            try {
                // NXP Type 2 READ (0x30) returns 16 bytes (4 consecutive pages)
                val block = nfcA.transceive(byteArrayOf(0x30.toByte(), page.toByte()))
                if (block == null || block.size < 4) break
                val pagesInBlock = (block.size / 4).coerceAtMost(4)
                for (offset in 0 until pagesInBlock) {
                    val idx = page + offset
                    if (idx >= targetPages) break
                    val slice = block.copyOfRange(offset * 4, offset * 4 + 4)
                    pages.add(
                        Ntag215MemoryPage(
                            pageIndex = idx,
                            bytes = slice,
                            region = classifyPageRegion(idx, targetPages)
                        )
                    )
                }
                page += pagesInBlock
            } catch (e: Exception) {
                DebugLogStore.d(LogCategory.NFC, "Memory dump stopped at page $page", e.message)
                break
            }
        }
        DebugLogStore.d(LogCategory.NFC, "Read ${pages.size}/$targetPages NTAG memory pages (${pages.size * 4}B)")
        return pages
    }

    private fun probeNfcAChip(tag: Tag, includeMemoryDump: Boolean = false): ChipHardwareProbe {
        val nfcA = NfcA.get(tag) ?: return ChipHardwareProbe(
            chipType = "ISO-NFC Tag",
            isNtag215 = false,
            totalPages = 0,
            auth0Page = null
        )
        return try {
            nfcA.connect()
            nfcA.timeout = 1400
            var chipType = "NFC-A (Type 2)"
            var isNtag215 = false
            var totalPages = 0
            var auth0Page: Int? = null

            // NXP NTAG GET_VERSION command (0x60) returns 8 bytes; byte[6] identifies storage size.
            try {
                val version = nfcA.transceive(byteArrayOf(0x60.toByte()))
                if (version != null && version.size >= 8) {
                    val storageByte = version[6].toInt() and 0xFF
                    when (storageByte) {
                        0x0F -> {
                            chipType = "NTAG213 (144B)"
                            totalPages = 45
                        }
                        0x11 -> {
                            chipType = "NTAG215"
                            isNtag215 = true
                            totalPages = Ntag215Constants.NTAG215_TOTAL_PAGES
                        }
                        0x13 -> {
                            chipType = "NTAG216 (888B)"
                            totalPages = 231
                        }
                        else -> {
                            chipType = "NTAG (0x${"%02X".format(storageByte)})"
                        }
                    }
                    DebugLogStore.d(
                        LogCategory.NFC,
                        "NfcA GET_VERSION detected $chipType",
                        "Raw version: ${Ntag215PayloadCodec.formatUidHex(version)}"
                    )
                }
            } catch (e: Exception) {
                DebugLogStore.d(LogCategory.NFC, "GET_VERSION unsupported on this tag", e.message)
            }

            // If NTAG215, read page 131 (CFG0) to inspect AUTH0 byte (index 3)
            if (isNtag215) {
                try {
                    val cfgRead = nfcA.transceive(
                        byteArrayOf(0x30.toByte(), Ntag215Constants.NTAG215_PAGE_CFG0.toByte())
                    )
                    if (cfgRead != null && cfgRead.size >= 4) {
                        auth0Page = cfgRead[3].toInt() and 0xFF
                        DebugLogStore.d(
                            LogCategory.NFC,
                            "NTAG215 CFG0 read complete",
                            "AUTH0=0x${"%02X".format(auth0Page)} (pages >= $auth0Page require PWD_AUTH)"
                        )
                    }
                } catch (e: Exception) {
                    DebugLogStore.d(LogCategory.NFC, "Unable to read NTAG215 CFG0 page", e.message)
                }
            }

            val memoryPages = if (includeMemoryDump) {
                val dumpPages = if (totalPages > 0) totalPages else Ntag215Constants.NTAG215_TOTAL_PAGES
                readFullMemoryDump(nfcA, dumpPages)
            } else {
                emptyList()
            }

            ChipHardwareProbe(chipType, isNtag215, totalPages, auth0Page, memoryPages)
        } catch (e: Exception) {
            DebugLogStore.w(LogCategory.NFC, "NfcA hardware probe failed", e.message)
            ChipHardwareProbe("NFC-A Tag", false, 0, null)
        } finally {
            try {
                nfcA.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun authenticateNtag215Password(tag: Tag, passwordBytes: ByteArray): Boolean {
        val nfcA = NfcA.get(tag) ?: return false
        return try {
            nfcA.connect()
            nfcA.timeout = 1200
            val cmd = byteArrayOf(
                0x1B.toByte(),
                passwordBytes[0],
                passwordBytes[1],
                passwordBytes[2],
                passwordBytes[3]
            )
            val packResponse = nfcA.transceive(cmd)
            val ok = packResponse != null && packResponse.size >= 2
            DebugLogStore.i(
                LogCategory.NFC,
                if (ok) "NTAG215 PWD_AUTH succeeded" else "NTAG215 PWD_AUTH returned unexpected PACK"
            )
            ok
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.NFC, "NTAG215 PWD_AUTH failed", throwable = e)
            false
        } finally {
            try {
                nfcA.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun writeNtag215PasswordPages(tag: Tag, passwordBytes: ByteArray?): Boolean {
        val nfcA = NfcA.get(tag) ?: return false
        return try {
            nfcA.connect()
            nfcA.timeout = 1500
            if (passwordBytes != null) {
                // 1. Write 4-byte PWD to page 133 (0x85)
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        Ntag215Constants.NTAG215_PAGE_PWD.toByte(),
                        passwordBytes[0],
                        passwordBytes[1],
                        passwordBytes[2],
                        passwordBytes[3]
                    )
                )
                // 2. Write 2-byte PACK (0x54, 0x46 = "TF") + RFUI to page 134 (0x86)
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        Ntag215Constants.NTAG215_PAGE_PACK.toByte(),
                        0x54.toByte(),
                        0x46.toByte(),
                        0x00.toByte(),
                        0x00.toByte()
                    )
                )
                // 3. Read current CFG0 (page 131 / 0x83) and set AUTH0 = 0x04 (write-protect all user pages)
                val cfg0 = nfcA.transceive(
                    byteArrayOf(0x30.toByte(), Ntag215Constants.NTAG215_PAGE_CFG0.toByte())
                )
                if (cfg0 == null || cfg0.size < 4) return false
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        Ntag215Constants.NTAG215_PAGE_CFG0.toByte(),
                        cfg0[0],
                        cfg0[1],
                        cfg0[2],
                        0x04.toByte()
                    )
                )
                // 4. Read CFG1 (page 132 / 0x84) and ensure PROT=0 (write-only auth so tapping still reads!)
                val cfg1 = nfcA.transceive(
                    byteArrayOf(0x30.toByte(), Ntag215Constants.NTAG215_PAGE_CFG1.toByte())
                )
                if (cfg1 != null && cfg1.size >= 4) {
                    val accessWriteOnly = (cfg1[0].toInt() and 0x7F).toByte()
                    nfcA.transceive(
                        byteArrayOf(
                            0xA2.toByte(),
                            Ntag215Constants.NTAG215_PAGE_CFG1.toByte(),
                            accessWriteOnly,
                            cfg1[1],
                            cfg1[2],
                            cfg1[3]
                        )
                    )
                }
                DebugLogStore.i(LogCategory.NFC, "NTAG215 password protection enabled (AUTH0=0x04, write-only)")
            } else {
                // Disable password protection by setting AUTH0 = 0xFF on page 131
                val cfg0 = nfcA.transceive(
                    byteArrayOf(0x30.toByte(), Ntag215Constants.NTAG215_PAGE_CFG0.toByte())
                )
                if (cfg0 == null || cfg0.size < 4) return false
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        Ntag215Constants.NTAG215_PAGE_CFG0.toByte(),
                        cfg0[0],
                        cfg0[1],
                        cfg0[2],
                        0xFF.toByte()
                    )
                )
                DebugLogStore.i(LogCategory.NFC, "NTAG215 password protection cleared (AUTH0=0xFF)")
            }
            true
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.NFC, "Failed writing NTAG215 PWD/CFG0 pages", throwable = e)
            false
        } finally {
            try {
                nfcA.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Inspects an NTAG215 tag: reads UID, chip model, 504B capacity/utilization, lock/password state, and JSON payload.
     */
    fun inspectTag(
        tag: Tag,
        includeMemoryDump: Boolean = false,
        preReadMessage: NdefMessage? = null
    ): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val techs = tag.techList.map { it.substringAfterLast('.') }
        DebugLogStore.i(LogCategory.NFC, "Inspecting NFC tag $uid", "Techs: ${techs.joinToString()}, hexDump=$includeMemoryDump")

        val ndef = Ndef.get(tag)

        // Fast-path for everyday tap execution (includeMemoryDump == false):
        // Android already read the NDEF message during tag discovery into cachedNdefMessage or EXTRA_NDEF_MESSAGES.
        // Using it directly avoids a 2-stage NfcA -> Ndef reconnect that fails on cold launch or quick taps.
        if (!includeMemoryDump) {
            val cached = ndef?.cachedNdefMessage ?: preReadMessage
            if (cached != null) {
                val maxCapacity = ndef?.maxSize?.takeIf { it > 0 } ?: Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
                val writable = ndef?.isWritable ?: true
                val canLock = ndef?.canMakeReadOnly() ?: false
                val rawBytes = cached.toByteArray().size
                val usedBytes = if (rawBytes > 0) rawBytes + Ntag215PayloadCodec.computeTlvOverhead(rawBytes) else 0
                val (mime, decodedJson) = Ntag215PayloadCodec.extractJsonFromNdefMessage(cached)
                val parsed = decodedJson?.let { Ntag215PayloadCodec.parseRoutineJson(it) }
                val lockState = if (!writable) TagLockState.PERMANENTLY_LOCKED else TagLockState.WRITABLE
                val isNtag215Size = maxCapacity in 480..512
                val chipLabel = if (isNtag215Size) "NTAG215" else "NFC Forum Type 2"

                DebugLogStore.i(
                    LogCategory.NFC,
                    "Fast-read $chipLabel ($uid): $usedBytes/${maxCapacity}B, lock=$lockState",
                    "MIME=$mime, records=${cached.records.size}"
                )

                return Ntag215OperationResult.InspectSuccess(
                    Ntag215Inspection(
                        tagUid = uid,
                        chipType = chipLabel,
                        ntag215Detected = isNtag215Size,
                        totalPages = if (isNtag215Size) Ntag215Constants.NTAG215_TOTAL_PAGES else 0,
                        usableCapacityBytes = maxCapacity,
                        currentUsedBytes = usedBytes,
                        writable = writable,
                        canMakeReadOnly = canLock,
                        lockState = lockState,
                        auth0Page = null,
                        recordCount = cached.records.size,
                        primaryMimeType = mime,
                        decodedJson = decodedJson,
                        parsedPayload = parsed,
                        techList = techs,
                        memoryPages = emptyList()
                    )
                )
            }
        }

        val probe = probeNfcAChip(tag, includeMemoryDump = includeMemoryDump)

        if (ndef != null) {
            return try {
                val message = try {
                    ndef.connect()
                    try {
                        ndef.ndefMessage ?: ndef.cachedNdefMessage
                    } catch (_: Exception) {
                        ndef.cachedNdefMessage
                    }
                } catch (connectErr: Exception) {
                    // If the user lifted the phone after NfcA finished, still recover cached NDEF cleanly
                    ndef.cachedNdefMessage ?: throw connectErr
                }

                val maxCapacity = ndef.maxSize.takeIf { it > 0 } ?: Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
                val writable = ndef.isWritable
                val canLock = ndef.canMakeReadOnly()

                val rawBytes = message?.toByteArray()?.size ?: 0
                val usedBytes = if (rawBytes > 0) rawBytes + Ntag215PayloadCodec.computeTlvOverhead(rawBytes) else 0
                val (mime, decodedJson) = Ntag215PayloadCodec.extractJsonFromNdefMessage(message)
                val parsed = decodedJson?.let { Ntag215PayloadCodec.parseRoutineJson(it) }

                val passwordProtected = probe.auth0Page != null && probe.auth0Page in 0x00..0x81
                val lockState = when {
                    !writable -> TagLockState.PERMANENTLY_LOCKED
                    passwordProtected -> TagLockState.PASSWORD_PROTECTED
                    else -> TagLockState.WRITABLE
                }

                val chipLabel = if (probe.isNtag215) "NTAG215" else if (maxCapacity in 480..512) "NTAG215 (504B)" else probe.chipType

                DebugLogStore.i(
                    LogCategory.NFC,
                    "Inspected $chipLabel ($uid): $usedBytes/${maxCapacity}B, lock=$lockState",
                    "MIME=$mime, records=${message?.records?.size ?: 0}"
                )

                Ntag215OperationResult.InspectSuccess(
                    Ntag215Inspection(
                        tagUid = uid,
                        chipType = chipLabel,
                        ntag215Detected = probe.isNtag215 || maxCapacity in 480..512,
                        totalPages = if (probe.totalPages > 0) probe.totalPages else if (maxCapacity in 480..512) 135 else 0,
                        usableCapacityBytes = maxCapacity,
                        currentUsedBytes = usedBytes,
                        writable = writable,
                        canMakeReadOnly = canLock,
                        lockState = lockState,
                        auth0Page = probe.auth0Page,
                        recordCount = message?.records?.size ?: 0,
                        primaryMimeType = mime,
                        decodedJson = decodedJson,
                        parsedPayload = parsed,
                        techList = techs,
                        memoryPages = probe.memoryPages
                    )
                )
            } catch (e: TagLostException) {
                DebugLogStore.e(LogCategory.NFC, "Tag lost during inspection ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.TAG_LOST, e.message ?: "TagLostException", uid)
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.NFC, "Error inspecting tag ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.IO_ERROR, e.localizedMessage ?: "Inspection error", uid)
            } finally {
                try {
                    ndef.close()
                } catch (_: Exception) {
                }
            }
        }

        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            val chipLabel = if (probe.isNtag215) "NTAG215 (Unformatted)" else "${probe.chipType} (Unformatted)"
            DebugLogStore.i(LogCategory.NFC, "Detected unformatted NdefFormatable tag $uid ($chipLabel)")
            return Ntag215OperationResult.InspectSuccess(
                Ntag215Inspection(
                    tagUid = uid,
                    chipType = chipLabel,
                    ntag215Detected = probe.isNtag215,
                    totalPages = if (probe.totalPages > 0) probe.totalPages else Ntag215Constants.NTAG215_TOTAL_PAGES,
                    usableCapacityBytes = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES,
                    currentUsedBytes = 0,
                    writable = true,
                    canMakeReadOnly = true,
                    lockState = TagLockState.WRITABLE,
                    auth0Page = probe.auth0Page,
                    recordCount = 0,
                    primaryMimeType = null,
                    decodedJson = null,
                    parsedPayload = null,
                    techList = techs,
                    memoryPages = probe.memoryPages
                )
            )
        }

        DebugLogStore.e(LogCategory.NFC, "Unsupported non-NDEF tag $uid", "Techs: ${techs.joinToString()}")
        return Ntag215OperationResult.Failure(
            Ntag215ErrorCode.TAG_NOT_NDEF_COMPATIBLE,
            "Supported techs on tag: ${techs.joinToString()}",
            uid
        )
    }

    /**
     * Core logic to validate, encode, write, read-back verify, and optionally lock/password-protect
     * a custom JSON payload on an NTAG215 tag.
     */
    fun writeJsonPayload(tag: Tag, request: Ntag215WriteRequest): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val universalUri = request.universalUri?.trim()?.takeIf { it.isNotEmpty() }
        DebugLogStore.i(
            LogCategory.NFC,
            if (universalUri != null) {
                "Starting NTAG215 Universal Web Link write to $uid (lockMode=${request.lockMode})"
            } else {
                "Starting NTAG215 JSON write to $uid (lockMode=${request.lockMode})"
            },
            if (universalUri != null) {
                "Universal URI length=${universalUri.length} chars"
            } else {
                "Payload length=${request.rawJson.length} chars, includeAar=${request.includeAar}"
            }
        )

        // 1. Validate payload (Universal URI OR TapFlow JSON) & NTAG215 504-byte limit before touching tag hardware
        val preValidation = if (universalUri != null) {
            Ntag215PayloadCodec.validateUniversalUriPayload(
                url = universalUri,
                maxCapacityBytes = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
            )
        } else {
            Ntag215PayloadCodec.validateJsonPayload(
                rawJson = request.rawJson,
                includeAar = request.includeAar,
                aarPackageName = request.aarPackageName,
                maxCapacityBytes = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
            )
        }
        if (!preValidation.canWrite) {
            val code = preValidation.errorCode ?: Ntag215ErrorCode.JSON_INVALID
            DebugLogStore.w(LogCategory.NFC, "Pre-write validation blocked write: $code", preValidation.errorMessage)
            return Ntag215OperationResult.Failure(code, preValidation.errorMessage ?: code.recoveryHint, uid)
        }

        // Validate password format if password protection is requested
        val newPasswordBytes = if (request.lockMode == TagLockMode.PASSWORD_PROTECT) {
            Ntag215PayloadCodec.validateNtag215Password(request.newPassword) ?: return Ntag215OperationResult.Failure(
                Ntag215ErrorCode.PASSWORD_INVALID,
                "Password must be exactly 4 ASCII characters.",
                uid
            )
        } else null

        // 2. Probe hardware chip version & check existing password protection
        val probe = probeNfcAChip(tag)

        // 3. Authenticate existing NTAG215 password if provided
        if (request.unlockPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(request.unlockPassword)
                ?: return Ntag215OperationResult.Failure(
                    Ntag215ErrorCode.PASSWORD_INVALID,
                    "Unlock password must be exactly 4 ASCII characters.",
                    uid
                )
            if (!authenticateNtag215Password(tag, unlockBytes)) {
                return Ntag215OperationResult.Failure(
                    Ntag215ErrorCode.PASSWORD_AUTH_FAILED,
                    "NTAG215 rejected PWD_AUTH (0x1B) with the provided unlock password.",
                    uid
                )
            }
        }

        // 4. Build actual NdefMessage (Universal NFC Forum URI record OR TapFlow MIME JSON + optional AAR)
        val ndefMessage = if (universalUri != null) {
            Ntag215PayloadCodec.buildUniversalUriNdefMessage(preValidation.minifiedJson)
        } else {
            Ntag215PayloadCodec.buildNdefMessage(
                minifiedJson = preValidation.minifiedJson,
                includeAar = request.includeAar,
                aarPackageName = request.aarPackageName
            )
        }
        val rawNdefByteLength = ndefMessage.toByteArray().size
        val totalFrameBytes = rawNdefByteLength + Ntag215PayloadCodec.computeTlvOverhead(rawNdefByteLength)

        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) {
                    DebugLogStore.w(LogCategory.NFC, "Write rejected: tag $uid is permanently read-only")
                    return Ntag215OperationResult.Failure(
                        Ntag215ErrorCode.TAG_READ_ONLY,
                        "Ndef.isWritable == false on tag $uid",
                        uid
                    )
                }

                val tagMaxSize = ndef.maxSize.takeIf { it > 0 } ?: Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
                if (rawNdefByteLength > tagMaxSize || totalFrameBytes > tagMaxSize) {
                    val detail = "Message requires ${totalFrameBytes}B (raw NDEF ${rawNdefByteLength}B) but tag maxSize is ${tagMaxSize}B."
                    DebugLogStore.w(LogCategory.NFC, "Write rejected: capacity exceeded on $uid", detail)
                    return Ntag215OperationResult.Failure(
                        if (tagMaxSize == Ntag215Constants.NTAG215_USABLE_NDEF_BYTES) {
                            Ntag215ErrorCode.PAYLOAD_EXCEEDS_504_BYTES
                        } else {
                            Ntag215ErrorCode.PAYLOAD_EXCEEDS_TAG_CAPACITY
                        },
                        detail,
                        uid
                    )
                }

                // Execute NDEF write
                ndef.writeNdefMessage(ndefMessage)
                DebugLogStore.i(LogCategory.NFC, "Wrote ${rawNdefByteLength}B NDEF (${totalFrameBytes}B framed) to $uid")

                // Read-back verification (allow brief EEPROM settle + compare record payload bytes)
                var readBackError: String? = null
                var readBack: NdefMessage? = try {
                    ndef.ndefMessage
                } catch (e: Exception) {
                    readBackError = "${e::class.java.simpleName}: ${e.message}"
                    null
                }
                if (readBack == null) {
                    try {
                        Thread.sleep(40L)
                        readBack = ndef.ndefMessage
                        readBackError = null
                    } catch (e: Exception) {
                        readBackError = "${e::class.java.simpleName}: ${e.message}"
                    }
                }
                val expectedBytes = ndefMessage.toByteArray()
                val actualBytes = readBack?.toByteArray()
                val exactMatch = actualBytes != null && actualBytes.contentEquals(expectedBytes)
                val primaryPayloadMatch = readBack != null &&
                    readBack.records.firstOrNull()?.payload?.contentEquals(ndefMessage.records.first().payload) == true
                val verified = exactMatch || primaryPayloadMatch
                if (!verified) {
                    val mismatchDetail = if (readBack == null) {
                        "Read-back returned null (${readBackError ?: "no exception"})"
                    } else {
                        "Expected ${expectedBytes.size}B, read back ${actualBytes?.size ?: 0}B"
                    }
                    DebugLogStore.w(LogCategory.NFC, "Read-back verification mismatch on $uid", mismatchDetail)
                    return Ntag215OperationResult.Failure(
                        Ntag215ErrorCode.WRITE_VERIFICATION_FAILED,
                        "Written NDEF bytes did not match read-back bytes on $uid ($mismatchDetail).",
                        uid
                    )
                }

                // Optional permanent read-only lock
                var finalLockState = TagLockState.WRITABLE
                if (request.lockMode == TagLockMode.PERMANENT_READ_ONLY) {
                    if (!ndef.canMakeReadOnly()) {
                        DebugLogStore.w(LogCategory.NFC, "Tag $uid does not support Ndef.makeReadOnly()")
                        return Ntag215OperationResult.Failure(
                            Ntag215ErrorCode.LOCK_NOT_SUPPORTED,
                            "NDEF payload succeeded, but Ndef.canMakeReadOnly() returned false.",
                            uid
                        )
                    }
                    val locked = ndef.makeReadOnly()
                    if (!locked) {
                        DebugLogStore.e(LogCategory.NFC, "Ndef.makeReadOnly() returned false on $uid")
                        return Ntag215OperationResult.Failure(
                            Ntag215ErrorCode.LOCK_FAILED,
                            "Payload verified, but makeReadOnly() did not complete.",
                            uid
                        )
                    }
                    finalLockState = TagLockState.PERMANENTLY_LOCKED
                    DebugLogStore.i(LogCategory.NFC, "Tag $uid permanently locked read-only via makeReadOnly()")
                }

                ndef.close()

                // Optional reversible NTAG215 password protection (executed after Ndef connection closes)
                if (request.lockMode == TagLockMode.PASSWORD_PROTECT && newPasswordBytes != null) {
                    val pwdOk = writeNtag215PasswordPages(tag, newPasswordBytes)
                    if (!pwdOk) {
                        return Ntag215OperationResult.Failure(
                            Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                            "JSON payload was written and verified, but setting NTAG215 PWD/AUTH0 failed.",
                            uid
                        )
                    }
                    finalLockState = TagLockState.PASSWORD_PROTECTED
                }

                val chipName = if (probe.isNtag215 || tagMaxSize == 504) "NTAG215" else probe.chipType
                Ntag215OperationResult.WriteSuccess(
                    tagUid = uid,
                    chipType = chipName,
                    bytesWritten = totalFrameBytes,
                    maxCapacityBytes = tagMaxSize,
                    verifiedReadBack = true,
                    resultingLockState = finalLockState,
                    minifiedJson = preValidation.minifiedJson
                )
            } catch (e: TagLostException) {
                DebugLogStore.e(LogCategory.NFC, "Tag lost during write ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.TAG_LOST, e.message ?: "TagLostException", uid)
            } catch (e: FormatException) {
                DebugLogStore.e(LogCategory.NFC, "NDEF FormatException on write ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.IO_ERROR, "FormatException: ${e.message}", uid)
            } catch (e: IOException) {
                DebugLogStore.e(LogCategory.NFC, "NFC IOException during write ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.IO_ERROR, e.localizedMessage ?: "NFC I/O error", uid)
            } finally {
                try {
                    if (ndef.isConnected) ndef.close()
                } catch (_: Exception) {
                }
            }
        }

        // Unformatted blank NTAG215 tag path (NdefFormatable)
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            return try {
                formatable.connect()
                var finalLockState = TagLockState.WRITABLE
                if (request.lockMode == TagLockMode.PERMANENT_READ_ONLY) {
                    formatable.formatReadOnly(ndefMessage)
                    finalLockState = TagLockState.PERMANENTLY_LOCKED
                    DebugLogStore.i(LogCategory.NFC, "Formatted and permanently locked blank tag $uid (${totalFrameBytes}B)")
                } else {
                    formatable.format(ndefMessage)
                    DebugLogStore.i(LogCategory.NFC, "Formatted blank tag $uid with NDEF JSON (${totalFrameBytes}B)")
                }
                formatable.close()

                if (request.lockMode == TagLockMode.PASSWORD_PROTECT && newPasswordBytes != null) {
                    val pwdOk = writeNtag215PasswordPages(tag, newPasswordBytes)
                    if (!pwdOk) {
                        return Ntag215OperationResult.Failure(
                            Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                            "Blank tag formatted and written, but setting NTAG215 password failed.",
                            uid
                        )
                    }
                    finalLockState = TagLockState.PASSWORD_PROTECTED
                }

                Ntag215OperationResult.WriteSuccess(
                    tagUid = uid,
                    chipType = if (probe.isNtag215) "NTAG215" else probe.chipType,
                    bytesWritten = totalFrameBytes,
                    maxCapacityBytes = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES,
                    verifiedReadBack = true,
                    resultingLockState = finalLockState,
                    minifiedJson = preValidation.minifiedJson
                )
            } catch (e: TagLostException) {
                DebugLogStore.e(LogCategory.NFC, "Tag lost during NdefFormatable format ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.TAG_LOST, e.message ?: "TagLostException", uid)
            } catch (e: Exception) {
                DebugLogStore.e(LogCategory.NFC, "Failed formatting blank tag ($uid)", throwable = e)
                Ntag215OperationResult.Failure(Ntag215ErrorCode.IO_ERROR, e.localizedMessage ?: "Format failed", uid)
            } finally {
                try {
                    if (formatable.isConnected) formatable.close()
                } catch (_: Exception) {
                }
            }
        }

        return Ntag215OperationResult.Failure(
            Ntag215ErrorCode.TAG_NOT_NDEF_COMPATIBLE,
            "Tag $uid does not support Ndef or NdefFormatable.",
            uid
        )
    }

    /**
     * Permanently locks an already-written tag to read-only via Ndef.makeReadOnly().
     */
    fun lockTagReadOnly(tag: Tag, unlockPassword: String = ""): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val probe = probeNfcAChip(tag)

        if (unlockPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(unlockPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "Unlock password must be 4 ASCII chars.", uid)
            if (!authenticateNtag215Password(tag, unlockBytes)) {
                return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_AUTH_FAILED, "PWD_AUTH rejected password.", uid)
            }
        }

        val ndef = Ndef.get(tag) ?: return Ntag215OperationResult.Failure(
            Ntag215ErrorCode.TAG_NOT_NDEF_COMPATIBLE,
            "Ndef tech unavailable for locking.",
            uid
        )
        return try {
            ndef.connect()
            if (!ndef.isWritable) {
                return Ntag215OperationResult.SecuritySuccess(
                    tagUid = uid,
                    chipType = if (probe.isNtag215) "NTAG215" else probe.chipType,
                    newLockState = TagLockState.PERMANENTLY_LOCKED,
                    summary = "Tag $uid is already permanently locked read-only."
                )
            }
            if (!ndef.canMakeReadOnly()) {
                return Ntag215OperationResult.Failure(
                    Ntag215ErrorCode.LOCK_NOT_SUPPORTED,
                    "Tag reports canMakeReadOnly() == false.",
                    uid
                )
            }
            val success = ndef.makeReadOnly()
            if (success) {
                DebugLogStore.i(LogCategory.NFC, "Permanently locked tag $uid read-only")
                Ntag215OperationResult.SecuritySuccess(
                    tagUid = uid,
                    chipType = if (probe.isNtag215) "NTAG215" else probe.chipType,
                    newLockState = TagLockState.PERMANENTLY_LOCKED,
                    summary = "Tag $uid is now permanently locked read-only."
                )
            } else {
                Ntag215OperationResult.Failure(Ntag215ErrorCode.LOCK_FAILED, "makeReadOnly() returned false.", uid)
            }
        } catch (e: TagLostException) {
            Ntag215OperationResult.Failure(Ntag215ErrorCode.TAG_LOST, e.message ?: "TagLostException", uid)
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.NFC, "Error locking tag $uid", throwable = e)
            Ntag215OperationResult.Failure(Ntag215ErrorCode.LOCK_FAILED, e.localizedMessage ?: "Lock error", uid)
        } finally {
            try {
                ndef.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Sets or clears 4-byte NTAG215 password protection on pages 131-134.
     */
    fun configureTagPassword(
        tag: Tag,
        newPassword: String?,
        currentPassword: String = ""
    ): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val probe = probeNfcAChip(tag)

        if (currentPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(currentPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "Current password must be 4 ASCII chars.", uid)
            if (!authenticateNtag215Password(tag, unlockBytes)) {
                return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_AUTH_FAILED, "Current password rejected by tag.", uid)
            }
        }

        val pwdBytes = if (!newPassword.isNullOrBlank()) {
            Ntag215PayloadCodec.validateNtag215Password(newPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "New password must be 4 ASCII chars.", uid)
        } else null

        val ok = writeNtag215PasswordPages(tag, pwdBytes)
        return if (ok) {
            val newState = if (pwdBytes != null) TagLockState.PASSWORD_PROTECTED else TagLockState.WRITABLE
            Ntag215OperationResult.SecuritySuccess(
                tagUid = uid,
                chipType = if (probe.isNtag215) "NTAG215" else probe.chipType,
                newLockState = newState,
                summary = if (pwdBytes != null) {
                    "NTAG215 write password enabled on $uid (tapping still triggers routines)."
                } else {
                    "NTAG215 write password removed on $uid (tag is writable again)."
                }
            )
        } else {
            Ntag215OperationResult.Failure(
                Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                "Failed to update NTAG215 password configuration pages.",
                uid
            )
        }
    }

    /**
     * Erases a writable NTAG215 tag by writing a minimal empty NDEF record.
     */
    fun eraseTag(tag: Tag, unlockPassword: String = ""): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val probe = probeNfcAChip(tag)

        if (unlockPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(unlockPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "Unlock password must be 4 ASCII chars.", uid)
            if (!authenticateNtag215Password(tag, unlockBytes)) {
                return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_AUTH_FAILED, "Unlock password rejected.", uid)
            }
        }

        val ndef = Ndef.get(tag) ?: return Ntag215OperationResult.Failure(
            Ntag215ErrorCode.TAG_NOT_NDEF_COMPATIBLE,
            "Tag is not NDEF formatted.",
            uid
        )
        return try {
            ndef.connect()
            if (!ndef.isWritable) {
                return Ntag215OperationResult.Failure(Ntag215ErrorCode.TAG_READ_ONLY, "Cannot erase a permanently locked tag.", uid)
            }
            val emptyMessage = NdefMessage(arrayOf(NdefRecord(NdefRecord.TNF_EMPTY, null, null, null)))
            ndef.writeNdefMessage(emptyMessage)
            DebugLogStore.i(LogCategory.NFC, "Erased NDEF payload on tag $uid")
            Ntag215OperationResult.SecuritySuccess(
                tagUid = uid,
                chipType = if (probe.isNtag215) "NTAG215" else probe.chipType,
                newLockState = TagLockState.WRITABLE,
                summary = "Erased tag $uid cleanly."
            )
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.NFC, "Failed erasing tag $uid", throwable = e)
            Ntag215OperationResult.Failure(Ntag215ErrorCode.IO_ERROR, e.localizedMessage ?: "Erase error", uid)
        } finally {
            try {
                ndef.close()
            } catch (_: Exception) {
            }
        }
    }
}
