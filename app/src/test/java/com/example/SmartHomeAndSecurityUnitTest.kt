package com.example

import com.example.ai.AiProviderConfigStore
import com.example.automation.EspHomeDomain
import com.example.automation.EspHomeLanController
import com.example.automation.KasaDiscoveredDevice
import com.example.automation.KasaLanController
import com.example.automation.LightActionVariant
import com.example.automation.PhoneUtilityPreset
import com.example.automation.RokuActionPreset
import com.example.automation.RoutineExecutor
import com.example.automation.SmartHomePlatformController
import com.example.automation.SmartLightPresetBuilder
import com.example.automation.SonosActionPreset
import com.example.automation.SwitchBotCommandPreset
import com.example.automation.TagBehaviorMode
import com.example.automation.WakeOnLanController
import com.example.diagnostics.DebugLogStore
import com.example.nfc.NfcTagProfile
import com.example.nfc.Ntag215PayloadCodec
import com.example.nfc.Ntag21xConfigPages
import com.example.nfc.RoutineSchemaValidator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartHomeAndSecurityUnitTest {

    @Test
    fun smartHomePlatformBuildersProduceCleanZeroTokenUris() {
        val haLight = SmartLightPresetBuilder.buildHomeAssistantService(
            label = "Bedroom Light",
            entityId = "light.bedroom",
            variant = LightActionVariant.TOGGLE,
            includeOppositePair = true
        )
        assertEquals("ha://call/light/toggle?entity=light.bedroom", haLight.primaryAction.target)
        assertNull(haLight.secondaryAction)

        val haScene = SmartLightPresetBuilder.buildHomeAssistantService(
            label = "Movie Night",
            entityId = "scene.movie_night",
            variant = LightActionVariant.OFF,
            includeOppositePair = true
        )
        assertEquals("ha://call/scene/turn_on?entity=scene.movie_night", haScene.primaryAction.target)
        assertNull(haScene.secondaryAction)

        val haTag = SmartLightPresetBuilder.buildHomeAssistantTagEvent("Nightstand", "bedroom_tag_1")
        assertEquals("ha://tag/bedroom_tag_1", haTag.primaryAction.target)

        val haCompanion = SmartLightPresetBuilder.buildHomeAssistantCompanionUrl("HA Tag", "bedroom_tag_1")
        assertEquals("https://www.home-assistant.io/tag/bedroom_tag_1", haCompanion.primaryAction.target)

        val alexaVm = SmartLightPresetBuilder.buildAlexaVoiceMonkey(
            label = "Bedtime",
            deviceId = "bedroom-routine",
            secondaryDeviceId = "morning-routine",
            announcement = "Goodnight"
        )
        assertEquals("alexa://voicemonkey/bedroom-routine?text=Goodnight", alexaVm.primaryAction.target)
        assertEquals("alexa://voicemonkey/morning-routine", alexaVm.secondaryAction?.target)

        val alexaApp = SmartLightPresetBuilder.buildAlexaOpenApp("Alexa")
        assertEquals("alexa://app", alexaApp.primaryAction.target)

        val stDev = SmartLightPresetBuilder.buildSmartThings(
            label = "Living Lamp",
            itemId = "dev-uuid-1234",
            isScene = false,
            variant = LightActionVariant.TOGGLE,
            includeOppositePair = true
        )
        assertEquals("st://device/dev-uuid-1234/toggle", stDev.primaryAction.target)

        val stScene = SmartLightPresetBuilder.buildSmartThings(
            label = "All Off",
            itemId = "scene-uuid-9999",
            isScene = true,
            variant = LightActionVariant.OFF,
            includeOppositePair = true
        )
        assertEquals("st://scene/scene-uuid-9999", stScene.primaryAction.target)
        assertNull(stScene.secondaryAction)

        val hubitat = SmartLightPresetBuilder.buildHubitat("Hall Light", "42", LightActionVariant.TOGGLE, false)
        assertEquals("hubitat://42/toggle", hubitat.primaryAction.target)

        val openHab = SmartLightPresetBuilder.buildOpenHab("Porch", "192.168.1.30:8080", "Porch_Light", LightActionVariant.TOGGLE, false)
        assertEquals("openhab://192.168.1.30:8080/Porch_Light/TOGGLE", openHab.primaryAction.target)
    }

    @Test
    fun nonLightingDeviceBuildersProduceValidTargetsAndPairs() {
        val roku = SmartLightPresetBuilder.buildRoku("Living TV", "192.168.1.80", RokuActionPreset.NETFLIX)
        assertEquals("roku://192.168.1.80/launch/12", roku.primaryAction.target)

        val sonos = SmartLightPresetBuilder.buildSonos("Sonos", "192.168.1.90", SonosActionPreset.PLAY, includeOppositePair = true)
        assertEquals("sonos://192.168.1.90/play", sonos.primaryAction.target)
        assertEquals("sonos://192.168.1.90/pause", sonos.secondaryAction?.target)

        val sonosVol = SmartLightPresetBuilder.buildSonos("Sonos", "192.168.1.90", SonosActionPreset.VOLUME, volumePercent = 42)
        assertEquals("sonos://192.168.1.90/vol/42", sonosVol.primaryAction.target)

        val switchBotCurtain = SmartLightPresetBuilder.buildSwitchBot(
            label = "Curtain",
            deviceId = "AABBCCDDEEFF",
            commandPreset = SwitchBotCommandPreset.CURTAIN_OPEN,
            includeOppositePair = true
        )
        assertEquals("switchbot://AABBCCDDEEFF/setPosition?param=0,ff,0", switchBotCurtain.primaryAction.target)
        assertEquals("switchbot://AABBCCDDEEFF/setPosition?param=0,ff,100", switchBotCurtain.secondaryAction?.target)

        val wol = SmartLightPresetBuilder.buildWakeOnLan("Desktop", "aa-bb-cc-dd-ee-ff")
        assertEquals("wol://AA:BB:CC:DD:EE:FF", wol.primaryAction.target)

        val tasmota = SmartLightPresetBuilder.buildTasmota("Coffee", "192.168.1.75", "2", LightActionVariant.TOGGLE, false)
        assertEquals("http://192.168.1.75/cm?cmnd=Power2%20Toggle", tasmota.primaryAction.target)
        assertEquals("GET", tasmota.primaryAction.method)

        val espCover = SmartLightPresetBuilder.buildEspHome(
            label = "Garage",
            host = "garage.local",
            domain = EspHomeDomain.COVER,
            entityId = "garage_door",
            variant = LightActionVariant.ON,
            includeOppositePair = true
        )
        assertEquals("esphome://garage.local/cover/garage_door/open", espCover.primaryAction.target)
        assertEquals("esphome://garage.local/cover/garage_door/close", espCover.secondaryAction?.target)

        val haClimate = SmartLightPresetBuilder.buildHomeAssistantClimate("Main HVAC", "climate.living_room", "cool", "70")
        assertEquals("ha://call/climate/set_temperature?entity=climate.living_room&hvac_mode=cool&temperature=70", haClimate.primaryAction.target)
        assertEquals("ha://call/climate/set_hvac_mode?entity=climate.living_room&hvac_mode=off", haClimate.secondaryAction?.target)

        val haLock = SmartLightPresetBuilder.buildHomeAssistantService("Front Door", "lock.front_door", LightActionVariant.OFF, true)
        assertEquals("ha://call/lock/lock?entity=lock.front_door", haLock.primaryAction.target)
        assertEquals("ha://call/lock/unlock?entity=lock.front_door", haLock.secondaryAction?.target)

        val haVacuum = SmartLightPresetBuilder.buildHomeAssistantService("RoboVac", "vacuum.roborock", LightActionVariant.ON, true)
        assertEquals("ha://call/vacuum/start?entity=vacuum.roborock", haVacuum.primaryAction.target)
        assertEquals("ha://call/vacuum/return_to_base?entity=vacuum.roborock", haVacuum.secondaryAction?.target)

        val sleepPreset = SmartLightPresetBuilder.buildPhoneUtility(PhoneUtilityPreset.BEDSIDE_SLEEP)
        assertEquals(2, sleepPreset.allPrimaryActions().size)
        assertNotNull(sleepPreset.secondaryAction)
        assertEquals("Bedside Sleep", sleepPreset.suggestedName)
    }

    @Test
    fun nfcTagProfilesAndNtag21xConfigPagesMatchDatasheets() {
        val n213 = Ntag21xConfigPages.forStorageByte(0x0F)!!
        assertEquals("NTAG213", n213.chipName)
        assertEquals(144, n213.usableBytes)
        assertEquals(45, n213.totalPages)
        assertEquals(41, n213.cfg0Page)
        assertEquals(43, n213.pwdPage)

        val n215 = Ntag21xConfigPages.forStorageByte(0x11)!!
        assertEquals("NTAG215", n215.chipName)
        assertEquals(504, n215.usableBytes)
        assertEquals(135, n215.totalPages)
        assertEquals(131, n215.cfg0Page)
        assertEquals(133, n215.pwdPage)

        val n216 = Ntag21xConfigPages.forStorageByte(0x13)!!
        assertEquals("NTAG216", n216.chipName)
        assertEquals(888, n216.usableBytes)
        assertEquals(231, n216.totalPages)
        assertEquals(227, n216.cfg0Page)
        assertEquals(229, n216.pwdPage)

        assertNull(Ntag21xConfigPages.forStorageByte(0x99))
        assertEquals(144, NfcTagProfile.NTAG213.capacityBytes)
        assertEquals(504, NfcTagProfile.NTAG215.capacityBytes)
        assertEquals(888, NfcTagProfile.NTAG216.capacityBytes)
        assertEquals(2048, NfcTagProfile.TYPE4_DESFIRE.capacityBytes)
    }

    @Test
    fun wakeOnLanBuildsStandard102ByteMagicPacketAndValidatesMac() {
        assertEquals("AA:BB:CC:DD:EE:FF", WakeOnLanController.normalizeMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("00:11:22:33:44:55", WakeOnLanController.normalizeMac("001122334455"))
        assertFalse(WakeOnLanController.isValidMacAddress("ZZ:BB:CC:DD:EE:FF"))
        assertFalse(WakeOnLanController.isValidMacAddress("AA:BB:CC"))

        val packet = WakeOnLanController.buildMagicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, packet.size)
        for (i in 0 until 6) {
            assertEquals(0xFF.toByte(), packet[i])
        }
        val expectedMac = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())
        for (rep in 0 until 16) {
            val slice = packet.copyOfRange(6 + rep * 6, 6 + (rep + 1) * 6)
            assertArrayEquals(expectedMac, slice)
        }
    }

    @Test
    fun switchBotHmacSignerProducesConsistentV11Headers() {
        val h1 = SmartHomePlatformController.buildSwitchBotAuthHeaders(
            token = "test_token_1234567890",
            secret = "test_secret_1234567890",
            timestampMs = 1700000000000L,
            nonce = "fixed-nonce"
        )
        val h2 = SmartHomePlatformController.buildSwitchBotAuthHeaders(
            token = "test_token_1234567890",
            secret = "test_secret_1234567890",
            timestampMs = 1700000000000L,
            nonce = "fixed-nonce"
        )
        assertEquals("test_token_1234567890", h1["Authorization"])
        assertEquals("1700000000000", h1["t"])
        assertEquals("fixed-nonce", h1["nonce"])
        assertEquals(h1["sign"], h2["sign"])
        assertTrue((h1["sign"] ?: "").length > 20)
    }

    @Test
    fun aiProviderUrlValidationBlocksUnsafeUrlsAndAllowsSafeEndpoints() {
        assertNull(AiProviderConfigStore.validateBaseUrl("https://api.openai.com/v1", allowPrivateHttp = false))
        assertNull(AiProviderConfigStore.validateBaseUrl("http://192.168.1.50:11434/v1", allowPrivateHttp = true))
        assertNull(AiProviderConfigStore.validateBaseUrl("http://localhost:11434/v1", allowPrivateHttp = true))
        assertNotNull(AiProviderConfigStore.validateBaseUrl("http://api.openai.com/v1", allowPrivateHttp = false))
        assertNotNull(AiProviderConfigStore.validateBaseUrl("http://169.254.169.254/v1", allowPrivateHttp = true))
        assertNotNull(AiProviderConfigStore.validateBaseUrl("https://user:pass@api.openai.com/v1", allowPrivateHttp = false))
        assertNotNull(AiProviderConfigStore.validateBaseUrl("file:///etc/passwd", allowPrivateHttp = true))
    }

    @Test
    fun debugLogRedactsAiAndSmartHomeSecrets() {
        val leaky = "err sk-proj-ABCDEF1234567890 sk-ant-api03-SECRET9999999999 sk-or-v1-OPENROUTER123456789 AIzaSyD1234567890abcdef1234567890 ?access_token=hubitatSecret123 Bearer myHaToken999"
        val clean = DebugLogStore.redactSensitiveData(leaky)
        assertFalse(clean.contains("ABCDEF1234567890"))
        assertFalse(clean.contains("SECRET9999999999"))
        assertFalse(clean.contains("OPENROUTER123456789"))
        assertFalse(clean.contains("AIzaSyD1234567890"))
        assertFalse(clean.contains("hubitatSecret123"))
        assertFalse(clean.contains("myHaToken999"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun debugLogSanitizesLogForgingAnsiEscapesBidiOverridesAndFormulas() {
        // 1. Single-line message flattens CRLF log forging
        val forged = "BadTag\r\n[12:00:00.000] [INFO] [NFC] Fake trusted entry"
        val cleanSingle = DebugLogStore.sanitizeForLog(forged, singleLine = true, maxChars = 320)
        assertFalse(cleanSingle.contains("\n"))
        assertFalse(cleanSingle.contains("\r"))

        // 2. Strips ANSI CSI color codes, OSC-8 hyperlinks, Unicode Bidi overrides, and zero-width chars
        val hostile = "\u001B[31mRED\u001B[0m \u001B]8;;https://evil.example\u0007Link\u001B]8;;\u0007 safe\u202Egpj.exe\u200B"
        val stripped = DebugLogStore.sanitizeForLog(hostile, singleLine = true, maxChars = 320)
        assertFalse(stripped.contains("\u001B"))
        assertFalse(stripped.contains("\u202E"))
        assertFalse(stripped.contains("\u200B"))
        assertFalse(stripped.contains("evil.example"))

        // 3. Neutralizes spreadsheet formula injection prefixes on exported detail lines
        val formulaLine = DebugLogStore.neutralizeExportDetailLine("=HYPERLINK(\"https://evil.example\",\"Click\")")
        assertTrue(formulaLine.startsWith("    | ' "))
        val normalLine = DebugLogStore.neutralizeExportDetailLine("status=OK")
        assertEquals("    | status=OK", normalLine)

        // 4. Truncates oversized log messages to prevent ring-buffer abuse
        val huge = "A".repeat(600)
        val capped = DebugLogStore.sanitizeForLog(huge, singleLine = true, maxChars = DebugLogStore.MAX_MESSAGE_CHARS)
        assertTrue(capped.endsWith("… [truncated]"))
        assertTrue(capped.length < 360)
    }

    @Test
    fun debugLogRedactsExpandedSecretsAndPrivacySafeExportMasksHomeNetwork() {
        val secretSample = "Authorization: Basic dXNlcjpwYXNz sign=HmacSecret123 https://alice:hunter2@ha.local/api contact alice@example.com"
        val redacted = DebugLogStore.redactSensitiveData(secretSample)
        assertFalse(redacted.contains("dXNlcjpwYXNz"))
        assertFalse(redacted.contains("HmacSecret123"))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("alice@example.com"))
        assertTrue(redacted.contains("[REDACTED_EMAIL]"))

        val networkSample = "Tapped 04:9C:5F:12:34:56:80 -> 192.168.1.42 WoL AA:BB:CC:DD:EE:FF path users/aAKMWiIbn6cwmtGsz1n99/tags/tag1"
        val masked = DebugLogStore.redactNetworkAndDeviceIdentifiers(networkSample)
        assertFalse(masked.contains("04:9C:5F:12:34:56:80"))
        assertFalse(masked.contains("192.168.1.42"))
        assertFalse(masked.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(masked.contains("aAKMWiIbn6cwmtGsz1n99"))
        assertTrue(masked.contains("[TAG_UID]"))
        assertTrue(masked.contains("[LAN_IP]"))
        assertTrue(masked.contains("[MAC_ADDR]"))
        assertTrue(masked.contains("users/[USER_ID]/"))
    }

    @Test
    fun espHomeUrlValidationBlocksEmbeddedCredentialsAndNonPrivateHosts() {
        val (validIpUrl, err1) = EspHomeLanController.buildValidatedEspHomeUrl("esphome://192.168.1.85/cover/garage_door/open")
        assertNull(err1)
        assertEquals("http://192.168.1.85/cover/garage_door/open", validIpUrl)

        val (validMdnsPort, err2) = EspHomeLanController.buildValidatedEspHomeUrl("esphome://garage.local:8080/switch/relay_1/toggle")
        assertNull(err2)
        assertEquals("http://garage.local:8080/switch/relay_1/toggle", validMdnsPort)

        val (blockedCreds, err3) = EspHomeLanController.buildValidatedEspHomeUrl("esphome://admin:pass@192.168.1.85/switch/relay_1/toggle")
        assertNull(blockedCreds)
        assertNotNull(err3)

        val (blockedMeta, err4) = EspHomeLanController.buildValidatedEspHomeUrl("esphome://169.254.169.254/switch/relay_1/toggle")
        assertNull(blockedMeta)
        assertNotNull(err4)

        val (blockedPublic, err5) = EspHomeLanController.buildValidatedEspHomeUrl("esphome://evil.example/switch/relay_1/toggle")
        assertNull(blockedPublic)
        assertNotNull(err5)

        val (blockedDomain, err6) = EspHomeLanController.buildValidatedEspHomeUrl("esphome://192.168.1.85/script/pwn/turn_on")
        assertNull(blockedDomain)
        assertNotNull(err6)
    }

    @Test
    fun routineExecutorValidatesAppPackagesAndNfcCodecCapsOversizedPayloads() {
        assertTrue(RoutineExecutor.isSafeLaunchPackage("com.spotify.music", "com.aistudio.tapflow.qkznvx"))
        assertFalse(RoutineExecutor.isSafeLaunchPackage("com.android.packageinstaller", "com.aistudio.tapflow.qkznvx"))
        assertFalse(RoutineExecutor.isSafeLaunchPackage("com.google.android.packageinstaller", "com.aistudio.tapflow.qkznvx"))
        assertFalse(RoutineExecutor.isSafeLaunchPackage("com.aistudio.tapflow.qkznvx", "com.aistudio.tapflow.qkznvx"))
        assertFalse(RoutineExecutor.isSafeLaunchPackage("../com.evil.app", "com.aistudio.tapflow.qkznvx"))
        assertFalse(RoutineExecutor.isSafeLaunchPackage("com.evil;rm", "com.aistudio.tapflow.qkznvx"))

        val oversizedJson = "{\"v\":1,\"n\":\"" + "X".repeat(9000) + "\",\"a\":[]}"
        assertNull(Ntag215PayloadCodec.parseRoutineJson(oversizedJson))
    }

    @Test
    fun toggleModeCodesAndInlineSecretChecksMatchRuntime() {
        assertEquals("tog", TagBehaviorMode.TOGGLE.shortCode)
        assertEquals(TagBehaviorMode.TOGGLE, TagBehaviorMode.fromCodeSafe("tog"))
        assertEquals(TagBehaviorMode.TOGGLE, TagBehaviorMode.fromCodeSafe("tgl"))
        assertEquals(TagBehaviorMode.TIME_OF_DAY, TagBehaviorMode.fromCodeSafe("tod"))
        assertEquals(TagBehaviorMode.STANDARD, TagBehaviorMode.fromCodeSafe("unknown"))

        val haTemplate = RoutineSchemaValidator.SAMPLE_TEMPLATES.first { it.id == "home_assistant" }
        assertTrue(haTemplate.json.contains("\"mode\":\"tog\""))
        assertFalse(haTemplate.json.contains("\"mode\":\"tgl\""))

        assertTrue(
            RoutineSchemaValidator.containsEmbeddedSecret(
                """{"v":1,"n":"IFTTT","a":[{"t":"wh","u":"https://maker.ifttt.com/trigger/bed/with/key/abc123"}]}"""
            )
        )
        assertFalse(RoutineSchemaValidator.containsEmbeddedSecret(""))
    }

    @Test
    fun routineExecutorBlocksMetadataHostsIpv6LoopbackAndUnsafeGoogleHomeUris() {
        assertTrue(RoutineExecutor.isBlockedLoopbackOrMetadataHost("metadata.google.internal"))
        assertTrue(RoutineExecutor.isBlockedLoopbackOrMetadataHost("169.254.169.254."))
        assertTrue(RoutineExecutor.isBlockedLoopbackOrMetadataHost("0:0:0:0:0:0:0:1"))
        assertTrue(RoutineExecutor.isBlockedLoopbackOrMetadataHost("::127.0.0.1"))
        assertTrue(RoutineExecutor.isBlockedLoopbackOrMetadataHost("0:0:0:0:0:ffff:127.0.0.1"))

        assertTrue(RoutineExecutor.isAllowedExternalUriScheme("googlehome://routines"))
        assertTrue(RoutineExecutor.isAllowedExternalUriScheme("https://home.google.com/"))
        assertFalse(RoutineExecutor.isAllowedExternalUriScheme("https://user:pass@home.google.com/"))
        assertFalse(RoutineExecutor.isAllowedExternalUriScheme("https://169.254.169.254/latest"))
        assertFalse(RoutineExecutor.isAllowedExternalUriScheme("googlehome://user:pass@routines"))
        assertFalse(RoutineExecutor.isAllowedExternalUriScheme("googlehome://routines\r\nHost: evil"))
        assertFalse(RoutineExecutor.isAllowedExternalUriScheme("intent://scan/#Intent;end"))
    }

    @Test
    fun kasaLanControllerBlocksEmbeddedCredentialsPublicIpsAndRoundTripsXorCipher() = runBlocking {
        val sampleJson = """{"system":{"get_sysinfo":{}}}"""
        val encrypted = KasaLanController.encryptPayload(sampleJson)
        assertEquals(sampleJson, KasaLanController.decryptPayload(encrypted))

        val credRes = KasaLanController.executeKasaUri("kasa://admin:pass@192.168.1.42/toggle")
        assertFalse(credRes.succeeded)
        assertTrue(credRes.message.contains("credentials", ignoreCase = true))

        val publicRes = KasaLanController.executeKasaUri("kasa://8.8.8.8/toggle")
        assertFalse(publicRes.succeeded)
        assertTrue(publicRes.message.contains("private", ignoreCase = true))
    }

    @Test
    fun kasaDhcpAutoRecoveryMatchesByDeviceIdAliasAndRejectsPublicIps() {
        val bedroom = KasaDiscoveredDevice(
            ip = "192.168.1.88",
            alias = "bedroom light",
            model = "KL125(US)",
            isBulb = true,
            isOn = true,
            deviceId = "8012AABBCCDD"
        )
        val office = KasaDiscoveredDevice(
            ip = "192.168.1.89",
            alias = "office lamp",
            model = "KL125(US)",
            isBulb = true,
            isOn = false,
            deviceId = "8012EEFF0011"
        )
        val maliciousPublic = KasaDiscoveredDevice(
            ip = "8.8.8.8",
            alias = "bedroom light",
            model = "KL125(US)",
            isBulb = true,
            isOn = true,
            deviceId = "8012AABBCCDD"
        )

        // 1. Hardware deviceId wins even if label changed
        assertEquals(
            bedroom,
            KasaLanController.findBestMatchingDevice(
                discovered = listOf(office, bedroom),
                expectedAliasHint = "Nightstand",
                knownDeviceId = "8012AABBCCDD"
            )
        )

        // 2. Alias match strips trailing action words like "toggle"
        assertEquals(
            bedroom,
            KasaLanController.findBestMatchingDevice(
                discovered = listOf(office, bedroom),
                expectedAliasHint = "Bedroom Light Toggle"
            )
        )

        // 3. Rejects non-private IPs even if alias & deviceId match
        assertNull(
            KasaLanController.findBestMatchingDevice(
                discovered = listOf(maliciousPublic),
                expectedAliasHint = "bedroom light",
                knownDeviceId = "8012AABBCCDD"
            )
        )

        // 4. Multi-device LAN with unrelated label returns null (never toggles wrong bulb)
        assertNull(
            KasaLanController.findBestMatchingDevice(
                discovered = listOf(office, bedroom),
                expectedAliasHint = "Kitchen"
            )
        )

        // 5. Sole Kasa bulb on Wi-Fi matches when no conflicting deviceId is cached
        assertEquals(
            bedroom,
            KasaLanController.findBestMatchingDevice(
                discovered = listOf(bedroom),
                expectedAliasHint = "Bedside"
            )
        )
    }
}
