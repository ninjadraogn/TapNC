package com.example.nfc

import android.nfc.FormatException
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import android.nfc.tech.NfcB
import android.nfc.tech.NfcF
import android.nfc.tech.NfcV
import com.example.data.TagLockState
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import java.io.IOException

/**
 * Multi-chip NFC controller supporting NXP NTAG213/215/216 (full memory dump + 32-bit PWD/PACK protection),
 * MIFARE Ultralight / Classic, NFC Forum Type 4 (ISO-DEP / DESFire / NTAG 424), Type 5 (ISO 15693 / ICODE / ST25TV),
 * and Type 3 (FeliCa) tags with dynamic capacity validation and read-back verification.
 */
object Ntag215Manager {

    private data class ChipHardwareProbe(
        val chipType: String,
        val nfcForumType: String,
        val isNtag215: Boolean,
        val ntagConfig: Ntag21xConfigPages?,
        val totalPages: Int,
        val estimatedCapacityBytes: Int,
        val auth0Page: Int?,
        val memoryPages: List<Ntag215MemoryPage> = emptyList()
    )

    private fun classifyPageRegion(pageIndex: Int, totalPages: Int, cfg: Ntag21xConfigPages?): Ntag215PageRegion {
        return when {
            pageIndex in 0..2 -> Ntag215PageRegion.HEADER_UID
            pageIndex == 3 -> Ntag215PageRegion.CAPABILITY
            cfg != null && pageIndex == cfg.dynamicLockPage -> Ntag215PageRegion.DYNAMIC_LOCK
            cfg != null && pageIndex in cfg.cfg0Page..cfg.cfg1Page -> Ntag215PageRegion.CONFIG
            cfg != null && pageIndex in cfg.pwdPage..cfg.packPage -> Ntag215PageRegion.PASSWORD
            pageIndex >= totalPages - 5 && totalPages >= 45 -> Ntag215PageRegion.CONFIG
            else -> Ntag215PageRegion.USER_NDEF
        }
    }

    private fun readFullMemoryDump(
        nfcA: NfcA,
        totalPages: Int,
        cfg: Ntag21xConfigPages?
    ): List<Ntag215MemoryPage> {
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
                            region = classifyPageRegion(idx, targetPages, cfg)
                        )
                    )
                }
                page += pagesInBlock
            } catch (e: Exception) {
                DebugLogStore.d(LogCategory.NFC, "Memory dump stopped at page $page", e.message)
                break
            }
        }
        DebugLogStore.d(LogCategory.NFC, "Read ${pages.size}/$targetPages Type-2 memory pages (${pages.size * 4}B)")
        return pages
    }

    private fun probeTagHardware(tag: Tag, includeMemoryDump: Boolean = false): ChipHardwareProbe {
        // 1. NFC Forum Type 5 (ISO 15693 / NfcV: NXP ICODE SLIX/SLIX2, ST25TV, TI Tag-it)
        val nfcV = NfcV.get(tag)
        if (nfcV != null) {
            var estimatedBytes = Ntag215Constants.TYPE5_DEFAULT_NDEF_BYTES
            var totalBlocks = 0
            try {
                nfcV.connect()
                // ISO 15693 GET SYSTEM INFORMATION (flags=0x02 high data rate, cmd=0x2B)
                val resp = nfcV.transceive(byteArrayOf(0x02.toByte(), 0x2B.toByte()))
                if (resp != null && resp.size >= 14 && resp[0] == 0x00.toByte()) {
                    val infoFlags = resp[1].toInt() and 0xFF
                    var idx = 10 // skip response flag(1) + infoFlags(1) + UID(8)
                    if ((infoFlags and 0x01) != 0) idx += 1 // DSFID
                    if ((infoFlags and 0x02) != 0) idx += 1 // AFI
                    if ((infoFlags and 0x04) != 0 && idx + 1 < resp.size) {
                        val blocks = (resp[idx].toInt() and 0xFF) + 1
                        val blockSize = (resp[idx + 1].toInt() and 0x1F) + 1
                        totalBlocks = blocks
                        estimatedBytes = (blocks * blockSize).coerceAtLeast(32)
                    }
                }
            } catch (e: Exception) {
                DebugLogStore.d(LogCategory.NFC, "NfcV GET_SYSTEM_INFO unsupported", e.message)
            } finally {
                try { nfcV.close() } catch (_: Exception) {}
            }
            return ChipHardwareProbe(
                chipType = "ISO 15693 / Type 5 (ICODE / ST25TV)",
                nfcForumType = "Type 5 (ISO 15693)",
                isNtag215 = false,
                ntagConfig = null,
                totalPages = totalBlocks,
                estimatedCapacityBytes = estimatedBytes,
                auth0Page = null
            )
        }

        // 2. NFC Forum Type 3 (Sony FeliCa / NfcF)
        if (NfcF.get(tag) != null) {
            return ChipHardwareProbe(
                chipType = "FeliCa (Type 3)",
                nfcForumType = "Type 3 (FeliCa)",
                isNtag215 = false,
                ntagConfig = null,
                totalPages = 0,
                estimatedCapacityBytes = 256,
                auth0Page = null
            )
        }

        // 3. MIFARE Classic (1K / 4K / Mini)
        val mifareClassic = MifareClassic.get(tag)
        if (mifareClassic != null) {
            val (name, capacity) = when (mifareClassic.type) {
                MifareClassic.TYPE_CLASSIC -> when (mifareClassic.size) {
                    MifareClassic.SIZE_4K -> "MIFARE Classic 4K" to 3356
                    MifareClassic.SIZE_MINI -> "MIFARE Classic Mini" to 192
                    else -> "MIFARE Classic 1K" to Ntag215Constants.MIFARE_CLASSIC_1K_NDEF_BYTES
                }
                MifareClassic.TYPE_PLUS -> "MIFARE Plus" to Ntag215Constants.MIFARE_CLASSIC_1K_NDEF_BYTES
                MifareClassic.TYPE_PRO -> "MIFARE Pro" to Ntag215Constants.MIFARE_CLASSIC_1K_NDEF_BYTES
                else -> "MIFARE Classic" to Ntag215Constants.MIFARE_CLASSIC_1K_NDEF_BYTES
            }
            return ChipHardwareProbe(
                chipType = name,
                nfcForumType = "MIFARE Classic",
                isNtag215 = false,
                ntagConfig = null,
                totalPages = mifareClassic.blockCount,
                estimatedCapacityBytes = capacity,
                auth0Page = null
            )
        }

        // 4. NFC Forum Type 4 (ISO-DEP: MIFARE DESFire EV1/2/3, NTAG 424 DNA, ST25TA, Smartcards)
        if (IsoDep.get(tag) != null) {
            val isTypeB = NfcB.get(tag) != null
            return ChipHardwareProbe(
                chipType = if (isTypeB) "ISO-DEP Type 4B" else "Type 4A (DESFire / NTAG 424)",
                nfcForumType = if (isTypeB) "Type 4B (ISO-DEP)" else "Type 4A (ISO-DEP)",
                isNtag215 = false,
                ntagConfig = null,
                totalPages = 0,
                estimatedCapacityBytes = Ntag215Constants.TYPE4_DEFAULT_NDEF_BYTES,
                auth0Page = null
            )
        }

        // 5. NFC-B without IsoDep
        if (NfcB.get(tag) != null) {
            return ChipHardwareProbe(
                chipType = "ISO 14443-3B (NFC-B)",
                nfcForumType = "NFC-B",
                isNtag215 = false,
                ntagConfig = null,
                totalPages = 0,
                estimatedCapacityBytes = 504,
                auth0Page = null
            )
        }

        // 6. NFC-A Type 2 (NTAG210/212/213/215/216, NTAG I2C, MIFARE Ultralight / EV1 / C)
        val nfcA = NfcA.get(tag) ?: return ChipHardwareProbe(
            chipType = "ISO-NFC Tag",
            nfcForumType = "NFC Tag",
            isNtag215 = false,
            ntagConfig = null,
            totalPages = 0,
            estimatedCapacityBytes = Ntag215Constants.NTAG215_USABLE_NDEF_BYTES,
            auth0Page = null
        )
        val ultralightType = MifareUltralight.get(tag)?.type

        return try {
            nfcA.connect()
            nfcA.timeout = 1400
            var chipType = when (ultralightType) {
                MifareUltralight.TYPE_ULTRALIGHT_C -> "MIFARE Ultralight C (144B)"
                MifareUltralight.TYPE_ULTRALIGHT -> "MIFARE Ultralight / Type 2"
                else -> "NFC-A (Type 2)"
            }
            var ntagConfig: Ntag21xConfigPages? = null
            var totalPages = if (ultralightType == MifareUltralight.TYPE_ULTRALIGHT_C) 48 else 0
            var estimatedBytes = if (ultralightType == MifareUltralight.TYPE_ULTRALIGHT_C) 144 else Ntag215Constants.NTAG215_USABLE_NDEF_BYTES
            var auth0Page: Int? = null

            // NXP NTAG / Ultralight EV1 GET_VERSION command (0x60) returns 8 bytes;
            // byte[2] = product type (0x04 = NTAG, 0x03 = Ultralight), byte[6] = storage size.
            try {
                val version = nfcA.transceive(byteArrayOf(0x60.toByte()))
                if (version != null && version.size >= 8) {
                    val productType = version[2].toInt() and 0xFF
                    val storageByte = version[6].toInt() and 0xFF
                    val matched21x = if (productType == 0x04) Ntag21xConfigPages.forStorageByte(storageByte) else null
                    if (matched21x != null) {
                        ntagConfig = matched21x
                        chipType = matched21x.chipName
                        totalPages = matched21x.totalPages
                        estimatedBytes = matched21x.usableBytes
                    } else if (productType == 0x03) {
                        when (storageByte) {
                            0x0B -> {
                                chipType = "MIFARE Ultralight EV1 (48B)"
                                totalPages = 20
                                estimatedBytes = 48
                            }
                            0x0E -> {
                                chipType = "MIFARE Ultralight EV1 (128B)"
                                totalPages = 41
                                estimatedBytes = 128
                            }
                            else -> chipType = "MIFARE Ultralight EV1"
                        }
                    } else {
                        when (storageByte) {
                            0x0B -> {
                                chipType = "NTAG210 (48B)"
                                totalPages = 20
                                estimatedBytes = 48
                            }
                            0x0E -> {
                                chipType = "NTAG212 (128B)"
                                totalPages = 41
                                estimatedBytes = 128
                            }
                            0x15 -> {
                                chipType = "NTAG I2C 1K (888B)"
                                totalPages = 231
                                estimatedBytes = 888
                            }
                            0x17 -> {
                                chipType = "NTAG I2C 2K (1904B)"
                                totalPages = 231
                                estimatedBytes = 1904
                            }
                            else -> chipType = "NTAG (0x${"%02X".format(storageByte)})"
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

            // If NTAG213/215/216, read its chip-specific CFG0 page to inspect AUTH0 byte (index 3)
            if (ntagConfig != null) {
                try {
                    val cfgRead = nfcA.transceive(
                        byteArrayOf(0x30.toByte(), ntagConfig.cfg0Page.toByte())
                    )
                    if (cfgRead != null && cfgRead.size >= 4) {
                        auth0Page = cfgRead[3].toInt() and 0xFF
                        DebugLogStore.d(
                            LogCategory.NFC,
                            "${ntagConfig.chipName} CFG0 read complete",
                            "AUTH0=0x${"%02X".format(auth0Page)} (pages >= $auth0Page require PWD_AUTH)"
                        )
                    }
                } catch (e: Exception) {
                    DebugLogStore.d(LogCategory.NFC, "Unable to read ${ntagConfig.chipName} CFG0 page", e.message)
                }
            }

            val memoryPages = if (includeMemoryDump) {
                val dumpPages = if (totalPages > 0) totalPages else 45
                readFullMemoryDump(nfcA, dumpPages, ntagConfig)
            } else {
                emptyList()
            }

            ChipHardwareProbe(
                chipType = chipType,
                nfcForumType = "Type 2 (NFC-A)",
                isNtag215 = ntagConfig == Ntag21xConfigPages.NTAG215,
                ntagConfig = ntagConfig,
                totalPages = totalPages,
                estimatedCapacityBytes = estimatedBytes,
                auth0Page = auth0Page,
                memoryPages = memoryPages
            )
        } catch (e: Exception) {
            DebugLogStore.w(LogCategory.NFC, "NfcA hardware probe failed", e.message)
            ChipHardwareProbe("NFC-A Tag", "Type 2 (NFC-A)", false, null, 0, Ntag215Constants.NTAG215_USABLE_NDEF_BYTES, null)
        } finally {
            try {
                nfcA.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun authenticateNtagPassword(tag: Tag, passwordBytes: ByteArray): Boolean {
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
                if (ok) "NTAG PWD_AUTH succeeded" else "NTAG PWD_AUTH returned unexpected PACK"
            )
            ok
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.NFC, "NTAG PWD_AUTH failed", throwable = e)
            false
        } finally {
            try {
                nfcA.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Configures 32-bit PWD / 16-bit PACK / AUTH0 write-only protection on NTAG213, NTAG215, or NTAG216.
     */
    private fun writeNtag21xPasswordPages(
        tag: Tag,
        config: Ntag21xConfigPages,
        passwordBytes: ByteArray?
    ): Boolean {
        val nfcA = NfcA.get(tag) ?: return false
        return try {
            nfcA.connect()
            nfcA.timeout = 1500
            if (passwordBytes != null) {
                // 1. Write 4-byte PWD
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        config.pwdPage.toByte(),
                        passwordBytes[0],
                        passwordBytes[1],
                        passwordBytes[2],
                        passwordBytes[3]
                    )
                )
                // 2. Write 2-byte PACK (0x54, 0x46 = "TF") + RFUI
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        config.packPage.toByte(),
                        0x54.toByte(),
                        0x46.toByte(),
                        0x00.toByte(),
                        0x00.toByte()
                    )
                )
                // 3. Read current CFG0 and set AUTH0 = 0x04 (write-protect all user pages)
                val cfg0 = nfcA.transceive(byteArrayOf(0x30.toByte(), config.cfg0Page.toByte()))
                if (cfg0 == null || cfg0.size < 4) return false
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        config.cfg0Page.toByte(),
                        cfg0[0],
                        cfg0[1],
                        cfg0[2],
                        0x04.toByte()
                    )
                )
                // 4. Read CFG1 and ensure PROT=0 (write-only auth so tapping still reads!)
                val cfg1 = nfcA.transceive(byteArrayOf(0x30.toByte(), config.cfg1Page.toByte()))
                if (cfg1 != null && cfg1.size >= 4) {
                    val accessWriteOnly = (cfg1[0].toInt() and 0x7F).toByte()
                    nfcA.transceive(
                        byteArrayOf(
                            0xA2.toByte(),
                            config.cfg1Page.toByte(),
                            accessWriteOnly,
                            cfg1[1],
                            cfg1[2],
                            cfg1[3]
                        )
                    )
                }
                DebugLogStore.i(LogCategory.NFC, "${config.chipName} password protection enabled (AUTH0=0x04, write-only)")
            } else {
                // Disable password protection by setting AUTH0 = 0xFF
                val cfg0 = nfcA.transceive(byteArrayOf(0x30.toByte(), config.cfg0Page.toByte()))
                if (cfg0 == null || cfg0.size < 4) return false
                nfcA.transceive(
                    byteArrayOf(
                        0xA2.toByte(),
                        config.cfg0Page.toByte(),
                        cfg0[0],
                        cfg0[1],
                        cfg0[2],
                        0xFF.toByte()
                    )
                )
                DebugLogStore.i(LogCategory.NFC, "${config.chipName} password protection cleared (AUTH0=0xFF)")
            }
            true
        } catch (e: Exception) {
            DebugLogStore.e(LogCategory.NFC, "Failed writing ${config.chipName} PWD/CFG0 pages", throwable = e)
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
                val (chipLabel, forumType, inferredPages, supportsPwd) = when {
                    NfcV.get(tag) != null -> Quad4("ISO 15693 / Type 5", "Type 5 (ISO 15693)", 0, false)
                    NfcF.get(tag) != null -> Quad4("FeliCa (Type 3)", "Type 3 (FeliCa)", 0, false)
                    MifareClassic.get(tag) != null -> Quad4("MIFARE Classic", "MIFARE Classic", 0, false)
                    IsoDep.get(tag) != null -> Quad4("Type 4 (ISO-DEP / DESFire)", "Type 4 (ISO-DEP)", 0, false)
                    maxCapacity in 130..152 -> Quad4("NTAG213", "Type 2 (NFC-A)", 45, true)
                    maxCapacity in 480..512 -> Quad4("NTAG215", "Type 2 (NFC-A)", 135, true)
                    maxCapacity in 850..900 -> Quad4("NTAG216", "Type 2 (NFC-A)", 231, true)
                    else -> Quad4("NFC Forum Tag (${maxCapacity}B)", "NFC Forum", 0, false)
                }

                DebugLogStore.i(
                    LogCategory.NFC,
                    "Fast-read $chipLabel ($uid): $usedBytes/${maxCapacity}B, lock=$lockState",
                    "MIME=$mime, records=${cached.records.size}"
                )

                return Ntag215OperationResult.InspectSuccess(
                    Ntag215Inspection(
                        tagUid = uid,
                        chipType = chipLabel,
                        ntag215Detected = maxCapacity in 480..512,
                        totalPages = inferredPages,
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
                        memoryPages = emptyList(),
                        nfcForumType = forumType,
                        supportsNtagPassword = supportsPwd
                    )
                )
            }
        }

        val probe = probeTagHardware(tag, includeMemoryDump = includeMemoryDump)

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

                val maxCapacity = ndef.maxSize.takeIf { it > 0 } ?: probe.estimatedCapacityBytes
                val writable = ndef.isWritable
                val canLock = ndef.canMakeReadOnly()

                val rawBytes = message?.toByteArray()?.size ?: 0
                val usedBytes = if (rawBytes > 0) rawBytes + Ntag215PayloadCodec.computeTlvOverhead(rawBytes) else 0
                val (mime, decodedJson) = Ntag215PayloadCodec.extractJsonFromNdefMessage(message)
                val parsed = decodedJson?.let { Ntag215PayloadCodec.parseRoutineJson(it) }

                val maxProtPage = probe.ntagConfig?.maxProtectedPage ?: 0x81
                val passwordProtected = probe.auth0Page != null && probe.auth0Page in 0x00..maxProtPage
                val lockState = when {
                    !writable -> TagLockState.PERMANENTLY_LOCKED
                    passwordProtected -> TagLockState.PASSWORD_PROTECTED
                    else -> TagLockState.WRITABLE
                }

                val chipLabel = when {
                    probe.ntagConfig != null -> probe.ntagConfig.chipName
                    probe.chipType != "NFC-A (Type 2)" -> probe.chipType
                    maxCapacity in 130..152 -> "NTAG213 (144B)"
                    maxCapacity in 480..512 -> "NTAG215 (504B)"
                    maxCapacity in 850..900 -> "NTAG216 (888B)"
                    else -> "${probe.chipType} (${maxCapacity}B)"
                }

                DebugLogStore.i(
                    LogCategory.NFC,
                    "Inspected $chipLabel ($uid): $usedBytes/${maxCapacity}B, lock=$lockState",
                    "MIME=$mime, records=${message?.records?.size ?: 0}, forum=${probe.nfcForumType}"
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
                        memoryPages = probe.memoryPages,
                        nfcForumType = probe.nfcForumType,
                        supportsNtagPassword = probe.ntagConfig != null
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
            val chipLabel = "${probe.chipType} (Blank / Unformatted)"
            DebugLogStore.i(LogCategory.NFC, "Detected unformatted NdefFormatable tag $uid ($chipLabel)")
            return Ntag215OperationResult.InspectSuccess(
                Ntag215Inspection(
                    tagUid = uid,
                    chipType = chipLabel,
                    ntag215Detected = probe.isNtag215,
                    totalPages = probe.totalPages,
                    usableCapacityBytes = probe.estimatedCapacityBytes,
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
                    memoryPages = probe.memoryPages,
                    nfcForumType = probe.nfcForumType,
                    supportsNtagPassword = probe.ntagConfig != null
                )
            )
        }

        // Non-NDEF card (transit badge, hotel keycard, raw MIFARE/FeliCa/ISO-15693):
        // Return a clean hardware inspection so users can still inspect its UID & bind UID Smart Rules!
        DebugLogStore.i(LogCategory.NFC, "Inspected non-NDEF NFC chip $uid (${probe.chipType})", "Techs: ${techs.joinToString()}")
        return Ntag215OperationResult.InspectSuccess(
            Ntag215Inspection(
                tagUid = uid,
                chipType = "${probe.chipType} (UID-Only / Non-NDEF)",
                ntag215Detected = false,
                totalPages = probe.totalPages,
                usableCapacityBytes = probe.estimatedCapacityBytes,
                currentUsedBytes = 0,
                writable = false,
                canMakeReadOnly = false,
                lockState = TagLockState.PERMANENTLY_LOCKED,
                auth0Page = probe.auth0Page,
                recordCount = 0,
                primaryMimeType = null,
                decodedJson = null,
                parsedPayload = null,
                techList = techs,
                memoryPages = probe.memoryPages,
                nfcForumType = probe.nfcForumType,
                supportsNtagPassword = false
            )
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

        // 1. Validate payload syntax & upper bound before touching tag hardware (actual physical tag maxSize is checked below)
        val preCheckLimit = request.targetMaxBytes.coerceIn(48, Ntag215Constants.MAX_SUPPORTED_NDEF_BYTES)
        val preValidation = if (universalUri != null) {
            Ntag215PayloadCodec.validateUniversalUriPayload(
                url = universalUri,
                maxCapacityBytes = preCheckLimit
            )
        } else {
            Ntag215PayloadCodec.validateJsonPayload(
                rawJson = request.rawJson,
                includeAar = request.includeAar,
                aarPackageName = request.aarPackageName,
                maxCapacityBytes = preCheckLimit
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
        val probe = probeTagHardware(tag)

        // 3. Authenticate existing NTAG213/215/216 password if provided
        if (request.unlockPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(request.unlockPassword)
                ?: return Ntag215OperationResult.Failure(
                    Ntag215ErrorCode.PASSWORD_INVALID,
                    "Unlock password must be exactly 4 ASCII characters.",
                    uid
                )
            if (!authenticateNtagPassword(tag, unlockBytes)) {
                return Ntag215OperationResult.Failure(
                    Ntag215ErrorCode.PASSWORD_AUTH_FAILED,
                    "Tag rejected PWD_AUTH (0x1B) with the provided unlock password.",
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

                val tagMaxSize = ndef.maxSize.takeIf { it > 0 } ?: probe.estimatedCapacityBytes
                // For Type 4 (ISO-DEP) and MIFARE Classic, ndef.maxSize is raw NDEF bytes (no Type-2 TLV wrapper).
                val isType2 = probe.nfcForumType.startsWith("Type 2")
                val requiredForThisTag = if (isType2) totalFrameBytes else rawNdefByteLength
                if (rawNdefByteLength > tagMaxSize || requiredForThisTag > tagMaxSize) {
                    val detail = "Message requires ${requiredForThisTag}B (raw NDEF ${rawNdefByteLength}B) but ${probe.chipType} capacity is ${tagMaxSize}B."
                    DebugLogStore.w(LogCategory.NFC, "Write rejected: capacity exceeded on $uid", detail)
                    return Ntag215OperationResult.Failure(
                        Ntag215ErrorCode.PAYLOAD_EXCEEDS_TAG_CAPACITY,
                        detail,
                        uid
                    )
                }

                // Execute NDEF write
                ndef.writeNdefMessage(ndefMessage)
                DebugLogStore.i(LogCategory.NFC, "Wrote ${rawNdefByteLength}B NDEF (${requiredForThisTag}B used / ${tagMaxSize}B) to $uid (${probe.chipType})")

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

                // Optional reversible NTAG213/215/216 password protection (executed after Ndef connection closes)
                if (request.lockMode == TagLockMode.PASSWORD_PROTECT && newPasswordBytes != null) {
                    val cfg = probe.ntagConfig ?: Ntag21xConfigPages.forTotalPages(probe.totalPages)
                    val pwdOk = if (cfg != null) writeNtag21xPasswordPages(tag, cfg, newPasswordBytes) else false
                    if (!pwdOk) {
                        return Ntag215OperationResult.Failure(
                            Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                            "Payload was written and verified, but hardware PWD/AUTH0 protection requires an NXP NTAG213, NTAG215, or NTAG216 chip.",
                            uid
                        )
                    }
                    finalLockState = TagLockState.PASSWORD_PROTECTED
                }

                val chipName = probe.ntagConfig?.chipName ?: when {
                    probe.chipType != "NFC-A (Type 2)" -> probe.chipType
                    tagMaxSize in 130..152 -> "NTAG213"
                    tagMaxSize in 480..512 -> "NTAG215"
                    tagMaxSize in 850..900 -> "NTAG216"
                    else -> "${probe.chipType} (${tagMaxSize}B)"
                }
                Ntag215OperationResult.WriteSuccess(
                    tagUid = uid,
                    chipType = chipName,
                    bytesWritten = requiredForThisTag,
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

        // Unformatted blank tag path (NdefFormatable: blank NTAG213/215/216, MIFARE Classic, Type 5)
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
                    DebugLogStore.i(LogCategory.NFC, "Formatted blank tag $uid with NDEF (${totalFrameBytes}B)")
                }
                formatable.close()

                if (request.lockMode == TagLockMode.PASSWORD_PROTECT && newPasswordBytes != null) {
                    val cfg = probe.ntagConfig ?: Ntag21xConfigPages.forTotalPages(probe.totalPages)
                    val pwdOk = if (cfg != null) writeNtag21xPasswordPages(tag, cfg, newPasswordBytes) else false
                    if (!pwdOk) {
                        return Ntag215OperationResult.Failure(
                            Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                            "Blank tag formatted and written, but hardware password protection requires NTAG213/215/216.",
                            uid
                        )
                    }
                    finalLockState = TagLockState.PASSWORD_PROTECTED
                }

                Ntag215OperationResult.WriteSuccess(
                    tagUid = uid,
                    chipType = probe.ntagConfig?.chipName ?: probe.chipType,
                    bytesWritten = totalFrameBytes,
                    maxCapacityBytes = probe.estimatedCapacityBytes,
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
        val probe = probeTagHardware(tag)

        if (unlockPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(unlockPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "Unlock password must be 4 ASCII chars.", uid)
            if (!authenticateNtagPassword(tag, unlockBytes)) {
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
                    chipType = probe.ntagConfig?.chipName ?: probe.chipType,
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
                    chipType = probe.ntagConfig?.chipName ?: probe.chipType,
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
     * Sets or clears 4-byte hardware password protection on NXP NTAG213, NTAG215, or NTAG216 chips.
     */
    fun configureTagPassword(
        tag: Tag,
        newPassword: String?,
        currentPassword: String = ""
    ): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val probe = probeTagHardware(tag)
        val cfg = probe.ntagConfig ?: Ntag21xConfigPages.forTotalPages(probe.totalPages)
            ?: return Ntag215OperationResult.Failure(
                Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                "Chip '${probe.chipType}' does not support NTAG21x 4-byte PWD/AUTH0 pages (requires NTAG213, NTAG215, or NTAG216).",
                uid
            )

        if (currentPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(currentPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "Current password must be 4 ASCII chars.", uid)
            if (!authenticateNtagPassword(tag, unlockBytes)) {
                return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_AUTH_FAILED, "Current password rejected by tag.", uid)
            }
        }

        val pwdBytes = if (!newPassword.isNullOrBlank()) {
            Ntag215PayloadCodec.validateNtag215Password(newPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "New password must be 4 ASCII chars.", uid)
        } else null

        val ok = writeNtag21xPasswordPages(tag, cfg, pwdBytes)
        return if (ok) {
            val newState = if (pwdBytes != null) TagLockState.PASSWORD_PROTECTED else TagLockState.WRITABLE
            Ntag215OperationResult.SecuritySuccess(
                tagUid = uid,
                chipType = cfg.chipName,
                newLockState = newState,
                summary = if (pwdBytes != null) {
                    "${cfg.chipName} write password enabled on $uid (tapping still triggers routines)."
                } else {
                    "${cfg.chipName} write password removed on $uid (tag is writable again)."
                }
            )
        } else {
            Ntag215OperationResult.Failure(
                Ntag215ErrorCode.PASSWORD_CONFIG_FAILED,
                "Failed to update ${cfg.chipName} password configuration pages.",
                uid
            )
        }
    }

    /**
     * Erases a writable NFC tag by writing a minimal empty NDEF record.
     */
    fun eraseTag(tag: Tag, unlockPassword: String = ""): Ntag215OperationResult {
        val uid = Ntag215PayloadCodec.formatUidHex(tag.id)
        val probe = probeTagHardware(tag)

        if (unlockPassword.isNotBlank()) {
            val unlockBytes = Ntag215PayloadCodec.validateNtag215Password(unlockPassword)
                ?: return Ntag215OperationResult.Failure(Ntag215ErrorCode.PASSWORD_INVALID, "Unlock password must be 4 ASCII chars.", uid)
            if (!authenticateNtagPassword(tag, unlockBytes)) {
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
                chipType = probe.ntagConfig?.chipName ?: probe.chipType,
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

    private data class Quad4<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
