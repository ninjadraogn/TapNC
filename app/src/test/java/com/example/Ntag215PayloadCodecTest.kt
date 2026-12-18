package com.example

import com.example.automation.LightActionVariant
import com.example.automation.SmartLightPresetBuilder
import com.example.automation.TagBehaviorMode
import com.example.automation.TagRuntimePrefs
import com.example.data.ActionType
import com.example.data.RoutineActionData
import com.example.nfc.Ntag215Constants
import com.example.nfc.Ntag215ErrorCode
import com.example.nfc.Ntag215PayloadCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Ntag215PayloadCodecTest {

    @Test
    fun validRoutineJsonPasses504ByteValidationAndRoundTrips() {
        val actions = listOf(
            RoutineActionData(
                type = ActionType.GOOGLE_HOME.name,
                label = "Bedtime",
                target = "googlehome://routines"
            ),
            RoutineActionData(
                type = ActionType.WEBHOOK.name,
                label = "Lights Off",
                target = "https://ha.local/api/webhook/sleep",
                method = "POST",
                payload = "{\"on\":false}"
            ),
            RoutineActionData(
                type = ActionType.DEVICE_VOLUME.name,
                label = "Quiet",
                target = "media",
                valueInt = 15L
            )
        )

        val json = Ntag215PayloadCodec.buildCompactRoutineJson("Goodnight", actions, "r_01")
        val validation = Ntag215PayloadCodec.validateJsonPayload(json, includeAar = false)

        assertTrue("Expected valid JSON", validation.validJson)
        assertTrue("Expected payload within 504B", validation.withinCapacity)
        assertTrue("Expected writable", validation.canWrite)
        assertTrue(validation.totalNdefBytes <= Ntag215Constants.NTAG215_USABLE_NDEF_BYTES)

        val parsed = Ntag215PayloadCodec.parseRoutineJson(validation.minifiedJson)
        assertNotNull(parsed)
        assertEquals("Goodnight", parsed!!.routineName)
        assertEquals("r_01", parsed.routineId)
        assertEquals(3, parsed.actions.size)
        assertEquals(ActionType.GOOGLE_HOME, parsed.actions[0].actionType())
        assertEquals(ActionType.WEBHOOK, parsed.actions[1].actionType())
        assertEquals(15L, parsed.actions[2].valueInt)
    }

    @Test
    fun toggleAndTimeOfDayPayloadsRoundTripWithin504Bytes() {
        val pair = SmartLightPresetBuilder.buildPhilipsHue(
            label = "Bedroom Lamp Off",
            bridgeIp = "192.168.1.50",
            apiUsername = "hueUser123",
            lightId = "3",
            variant = LightActionVariant.OFF,
            includeOppositePair = true
        )
        assertNotNull(pair.secondaryAction)

        val toggleJson = Ntag215PayloadCodec.buildCompactRoutineJson(
            routineName = "Bedroom Lamp",
            actions = listOf(pair.primaryAction),
            behaviorMode = TagBehaviorMode.TOGGLE,
            secondaryActions = listOf(pair.secondaryAction!!)
        )
        val toggleValidation = Ntag215PayloadCodec.validateJsonPayload(toggleJson)
        assertTrue("Expected Toggle JSON writable under 504B", toggleValidation.canWrite)
        val parsedToggle = Ntag215PayloadCodec.parseRoutineJson(toggleJson)
        assertNotNull(parsedToggle)
        assertEquals(TagBehaviorMode.TOGGLE, parsedToggle!!.behaviorMode)
        assertEquals(1, parsedToggle.actions.size)
        assertEquals(1, parsedToggle.secondaryActions.size)
        assertEquals("PUT", parsedToggle.actions.first().method)

        val scheduleJson = Ntag215PayloadCodec.buildCompactRoutineJson(
            routineName = "Nightstand",
            actions = listOf(pair.primaryAction),
            behaviorMode = TagBehaviorMode.TIME_OF_DAY,
            secondaryActions = listOf(pair.secondaryAction!!),
            scheduleStartHour = 21,
            scheduleEndHour = 6
        )
        val parsedSchedule = Ntag215PayloadCodec.parseRoutineJson(scheduleJson)
        assertNotNull(parsedSchedule)
        assertEquals(TagBehaviorMode.TIME_OF_DAY, parsedSchedule!!.behaviorMode)
        assertEquals(21, parsedSchedule.scheduleStartHour)
        assertEquals(6, parsedSchedule.scheduleEndHour)
    }

    @Test
    fun timeOfDayHourWindowHandlesDaytimeAndOvernightWrapAround() {
        // Overnight 21:00 -> 06:00
        assertTrue(TagRuntimePrefs.isHourInWindow(21, 21, 6))
        assertTrue(TagRuntimePrefs.isHourInWindow(23, 21, 6))
        assertTrue(TagRuntimePrefs.isHourInWindow(0, 21, 6))
        assertTrue(TagRuntimePrefs.isHourInWindow(5, 21, 6))
        assertFalse(TagRuntimePrefs.isHourInWindow(6, 21, 6))
        assertFalse(TagRuntimePrefs.isHourInWindow(14, 21, 6))

        // Daytime 08:00 -> 18:00
        assertTrue(TagRuntimePrefs.isHourInWindow(8, 8, 18))
        assertTrue(TagRuntimePrefs.isHourInWindow(12, 8, 18))
        assertFalse(TagRuntimePrefs.isHourInWindow(18, 8, 18))
        assertFalse(TagRuntimePrefs.isHourInWindow(22, 8, 18))
    }

    @Test
    fun smartLightPresetBuildersProduceValidEndpoints() {
        val ifttt = SmartLightPresetBuilder.buildIfttt(
            label = "Lamp Off",
            eventName = "bed_off",
            makerKey = "abc123",
            secondaryEventName = "bed_on"
        )
        assertEquals("https://maker.ifttt.com/trigger/bed_off/with/key/abc123", ifttt.primaryAction.target)
        assertEquals("https://maker.ifttt.com/trigger/bed_on/with/key/abc123", ifttt.secondaryAction?.target)

        val shelly = SmartLightPresetBuilder.buildShelly(
            label = "Shelly Lamp",
            deviceIp = "192.168.1.60",
            relayChannel = "0",
            variant = LightActionVariant.TOGGLE,
            includeOppositePair = true
        )
        assertEquals("http://192.168.1.60/relay/0?turn=toggle", shelly.primaryAction.target)
        assertEquals("GET", shelly.primaryAction.method)
        assertNull(shelly.secondaryAction)

        val wled = SmartLightPresetBuilder.buildWled(
            label = "LED Strip",
            deviceIp = "192.168.1.70",
            variant = LightActionVariant.TOGGLE,
            includeOppositePair = false
        )
        assertEquals("http://192.168.1.70/json/state", wled.primaryAction.target)
        assertEquals("{\"on\":\"t\"}", wled.primaryAction.payload)

        val kasa = SmartLightPresetBuilder.buildKasa(
            label = "bedroom light",
            deviceIp = "192.168.1.42",
            variant = LightActionVariant.TOGGLE,
            includeOppositePair = true
        )
        assertEquals("kasa://192.168.1.42/toggle", kasa.primaryAction.target)
        assertNull(kasa.secondaryAction)

        val kasaJson = Ntag215PayloadCodec.buildCompactRoutineJson("Bedroom Light", listOf(kasa.primaryAction))
        val kasaValidation = Ntag215PayloadCodec.validateJsonPayload(kasaJson)
        assertTrue("Expected Kasa NTAG215 payload well under 504B", kasaValidation.canWrite)
        assertTrue(kasaValidation.totalNdefBytes < 200)
    }

    @Test
    fun kasaXorCipherAndKl125SysInfoParsingRoundTripCleanly() {
        val sampleCmd = """{"system":{"get_sysinfo":{}}}"""
        val encrypted = com.example.automation.KasaLanController.encryptPayload(sampleCmd)
        val decrypted = com.example.automation.KasaLanController.decryptPayload(encrypted)
        assertEquals(sampleCmd, decrypted)

        val kl125Reply = """{"system":{"get_sysinfo":{"alias":"bedroom light","model":"KL125(US)","mic_type":"IOT.SMARTBULB","light_state":{"on_off":1,"brightness":80}}}}"""
        val parsed = com.example.automation.KasaLanController.parseSysInfoDevice("192.168.1.42", kl125Reply)
        assertNotNull(parsed)
        assertEquals("bedroom light", parsed!!.alias)
        assertEquals("KL125(US)", parsed.model)
        assertTrue(parsed.isBulb)
        assertEquals(true, parsed.isOn)
    }

    @Test
    fun tapoKlapV2CipherDiscoveryPacketAndMultiLightBudgetWorkCleanly() {
        // 1. Verify UDP 20002 discovery packet length & exact CRC32 header
        val probe = com.example.automation.TapoLanController.buildDiscoveryPacket()
        assertEquals(16, probe.size)
        assertEquals(0x02.toByte(), probe[0])
        assertEquals(0x01.toByte(), probe[3])

        // 2. Parse a Tapo L535 discovery JSON response with 16-byte binary prefix
        val l535Json = """{"result":{"device_model":"L535(US)","device_type":"SMART.TAPOBULB","ip":"192.168.1.45","mgt_encrypt_schm":{"encrypt_type":"KLAP","lv":2}},"error_code":0}"""
        val packet = ByteArray(16) + l535Json.toByteArray(Charsets.UTF_8)
        val discovered = com.example.automation.TapoLanController.parseDiscoveryResponse(packet, packet.size, "192.168.1.45")
        assertNotNull(discovered)
        assertEquals("L535(US)", discovered!!.model)
        assertEquals("192.168.1.45", discovered.ip)
        assertEquals(2, discovered.loginVersion)

        // 3. Verify KLAP v2 AES-128-CBC + SHA-256 signature round-trip
        val localSeed = ByteArray(16) { (it + 1).toByte() }
        val remoteSeed = ByteArray(16) { (it + 21).toByte() }
        val authHash = com.example.automation.TapoLanController.computeKlapV2AuthHash("user@example.com", "secretPass")
        val cipher = com.example.automation.TapoLanController.KlapCipher(localSeed, remoteSeed, authHash)
        val seq = cipher.nextSeq()
        val cmd = """{"method":"set_device_info","params":{"device_on":false}}"""
        val encrypted = cipher.encrypt(cmd, seq)
        assertTrue(encrypted.size > 32)
        val decrypted = cipher.decrypt(encrypted, seq)
        assertEquals(cmd, decrypted)

        // 4. Private LAN IPv4 validation blocks public/external hosts
        assertTrue(com.example.automation.TapoLanController.isPrivateIpv4("192.168.1.45"))
        assertTrue(com.example.automation.TapoLanController.isPrivateIpv4("10.0.0.12"))
        assertFalse(com.example.automation.TapoLanController.isPrivateIpv4("8.8.8.8"))
        assertFalse(com.example.automation.TapoLanController.isPrivateIpv4("169.254.169.254"))

        // 5. Combined Kasa KL125 + Tapo L535 on ONE NTAG215 tag fits easily under 504B with zero secrets
        val kasa = SmartLightPresetBuilder.buildKasa("bedroom light", "192.168.1.42", LightActionVariant.TOGGLE, false)
        val tapo = SmartLightPresetBuilder.buildTapo("bedroom light two", "192.168.1.45", LightActionVariant.TOGGLE, false)
        assertEquals("tapo://192.168.1.45/toggle", tapo.primaryAction.target)
        val multiJson = Ntag215PayloadCodec.buildCompactRoutineJson(
            routineName = "Bedroom Lights",
            actions = listOf(kasa.primaryAction, tapo.primaryAction)
        )
        val validation = Ntag215PayloadCodec.validateJsonPayload(multiJson)
        assertTrue("Expected Kasa+Tapo multi-light tag writable under 504B", validation.canWrite)
        assertTrue(validation.totalNdefBytes < 260)
        assertFalse(multiJson.contains("secretPass"))

        // 6. Tampered KLAP ciphertext / forged signature must throw SecurityException
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        var rejectedTamper = false
        try {
            cipher.decrypt(tampered, seq)
        } catch (_: SecurityException) {
            rejectedTamper = true
        }
        assertTrue("Expected SecurityException for tampered KLAP payload", rejectedTamper)
    }

    @Test
    fun securityGuardsBlockUnsafeUrisSsrfHeaderInjectionAndLeakage() {
        // 1. URI scheme allowlist blocks dangerous schemes from untrusted NFC tags
        assertFalse(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("tel:*21*5551234#"))
        assertFalse(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("file:///etc/hosts"))
        assertFalse(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("content://contacts/people"))
        assertFalse(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("intent://scan/#Intent;end"))
        assertFalse(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("javascript:alert(1)"))
        assertFalse(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("http://unencrypted.example"))
        assertTrue(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("https://home.google.com"))
        assertTrue(com.example.automation.RoutineExecutor.isAllowedExternalUriScheme("googlehome://app"))

        // 2. Webhook validator blocks metadata/loopback & public cleartext HTTP, allows HTTPS & private LAN HTTP
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://169.254.169.254/latest/meta-data/"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://127.0.0.1:8080/internal"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("https://localhost/admin"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://maker.ifttt.com/trigger/x/with/key/abc"))
        assertNull(com.example.automation.RoutineExecutor.validateWebhookUrl("https://maker.ifttt.com/trigger/x/with/key/abc"))
        assertNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://192.168.1.25:8123/api/webhook/bed"))
        assertNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://homeassistant.local:8123/api/webhook/bed"))

        // 3. Header parser blocks CRLF injection and restricted transport headers
        assertNull(com.example.automation.RoutineExecutor.parseSafeAuthHeader("X-Key: val\r\nCookie: admin=1"))
        assertNull(com.example.automation.RoutineExecutor.parseSafeAuthHeader("Host: evil.example"))
        assertNull(com.example.automation.RoutineExecutor.parseSafeAuthHeader("Cookie: session=abc"))
        assertEquals("Authorization" to "Bearer myToken123", com.example.automation.RoutineExecutor.parseSafeAuthHeader("myToken123"))
        assertEquals("X-Api-Key" to "abc", com.example.automation.RoutineExecutor.parseSafeAuthHeader("X-Api-Key: abc"))

        // 4. DebugLogStore redacts IFTTT keys, Hue usernames, Bearer tokens, and query secrets
        val rawLog = "POST https://maker.ifttt.com/trigger/bed/with/key/SUPER_SECRET_999 failed Bearer tok_live_12345 ?token=xyz999"
        val redacted = com.example.diagnostics.DebugLogStore.redactSensitiveData(rawLog)
        assertFalse(redacted.contains("SUPER_SECRET_999"))
        assertFalse(redacted.contains("tok_live_12345"))
        assertFalse(redacted.contains("xyz999"))
        assertTrue(redacted.contains("/with/key/[REDACTED]"))
        assertTrue(redacted.contains("Bearer [REDACTED]"))
    }

    @Test
    fun oversizedJsonRejectedWithExceeds504BytesError() {
        val hugeValue = "x".repeat(490)
        val oversizedJson = """{"v":1,"n":"Huge","payload":"$hugeValue"}"""
        val validation = Ntag215PayloadCodec.validateJsonPayload(oversizedJson)

        assertTrue(validation.validJson)
        assertFalse(validation.withinCapacity)
        assertFalse(validation.canWrite)
        assertEquals(Ntag215ErrorCode.PAYLOAD_EXCEEDS_504_BYTES, validation.errorCode)
        assertTrue(validation.totalNdefBytes > Ntag215Constants.NTAG215_USABLE_NDEF_BYTES)
    }

    @Test
    fun invalidJsonSyntaxRejected() {
        val broken = """{"v":1, "n": "Missing Brace" """
        val validation = Ntag215PayloadCodec.validateJsonPayload(broken)

        assertFalse(validation.validJson)
        assertFalse(validation.canWrite)
        assertEquals(Ntag215ErrorCode.JSON_INVALID, validation.errorCode)
    }

    @Test
    fun aarOverheadIncreasesTotalByteBudget() {
        val json = """{"v":1,"n":"Desk","a":[]}"""
        val withoutAar = Ntag215PayloadCodec.validateJsonPayload(json, includeAar = false)
        val withAar = Ntag215PayloadCodec.validateJsonPayload(
            json,
            includeAar = true,
            aarPackageName = "com.aistudio.tapflow.qkznvx"
        )

        assertTrue(withAar.aarBytes > 0)
        assertTrue(withAar.totalNdefBytes > withoutAar.totalNdefBytes)
    }

    @Test
    fun ntag215PasswordValidationEnforcesExact4AsciiBytes() {
        assertNotNull(Ntag215PayloadCodec.validateNtag215Password("4920"))
        assertNotNull(Ntag215PayloadCodec.validateNtag215Password("HOME"))
        assertNull(Ntag215PayloadCodec.validateNtag215Password("123"))
        assertNull(Ntag215PayloadCodec.validateNtag215Password("12345"))
    }

    @Test
    fun universalWebLinkValidationAllowsSafeHttpsAndBlocksUnsafeOrLocalProtocols() {
        // Safe HTTPS IFTTT webhook fits easily (~55B) and warns about key visibility
        val ifttt = Ntag215PayloadCodec.validateUniversalUriPayload(
            "https://maker.ifttt.com/trigger/bedroom_toggle/with/key/abc123"
        )
        assertTrue("Expected IFTTT universal link writable", ifttt.canWrite)
        assertTrue(ifttt.totalNdefBytes in 20..120)
        assertNotNull(ifttt.warningMessage)

        // Local Shelly GET URL allowed on private RFC-1918 LAN
        val shelly = Ntag215PayloadCodec.validateUniversalUriPayload("http://192.168.1.60/relay/0?turn=toggle")
        assertTrue("Expected Shelly LAN GET link writable", shelly.canWrite)

        // Local Kasa/Tapo protocol URLs, dangerous schemes, metadata IPs, and oversized URLs rejected
        assertFalse(Ntag215PayloadCodec.validateUniversalUriPayload("kasa://192.168.1.42/toggle").canWrite)
        assertFalse(Ntag215PayloadCodec.validateUniversalUriPayload("tapo://192.168.1.45/toggle").canWrite)
        assertFalse(Ntag215PayloadCodec.validateUniversalUriPayload("javascript:alert(1)").canWrite)
        assertFalse(Ntag215PayloadCodec.validateUniversalUriPayload("http://169.254.169.254/latest/meta-data").canWrite)
        assertFalse(Ntag215PayloadCodec.validateUniversalUriPayload("http://maker.ifttt.com/trigger/x/with/key/a").canWrite)
        assertFalse(Ntag215PayloadCodec.validateUniversalUriPayload("https://example.com/" + "a".repeat(510)).canWrite)

        // Kasa + Tapo multi-light JSON WITH TapFlow AAR still fits cleanly under 504B
        val kasa = SmartLightPresetBuilder.buildKasa("bedroom light", "192.168.1.42", LightActionVariant.TOGGLE, false)
        val tapo = SmartLightPresetBuilder.buildTapo("bedroom light two", "192.168.1.45", LightActionVariant.TOGGLE, false)
        val multiJson = Ntag215PayloadCodec.buildCompactRoutineJson("Bedroom", listOf(kasa.primaryAction, tapo.primaryAction))
        val withAar = Ntag215PayloadCodec.validateJsonPayload(
            rawJson = multiJson,
            includeAar = true,
            aarPackageName = "com.aistudio.tapflow.qkznvx"
        )
        assertTrue("Expected Kasa+Tapo+AAR under 504B", withAar.canWrite)
        assertTrue(withAar.aarBytes > 0)
    }

    @Test
    fun multiPhoneSecurityGuardsVerifyGuestPinningWebhookHostParsingAndUrlBypasses() {
        // 1. Guest Tap Mode UID + SHA-256 payload pinning rejects unknown tags and tampered payloads
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = TagRuntimePrefs(context)
        val uid = "04:AA:BB:CC:DD:EE:01"
        val legitPayload = """{"v":1,"n":"Bedroom","a":[{"t":"wh","u":"kasa://192.168.1.42/toggle"}]}"""
        val tamperedPayload = """{"v":1,"n":"Bedroom","a":[{"t":"wh","u":"tapo://192.168.1.99/toggle"}]}"""

        assertFalse("Unknown sticker must not be auto-trusted", prefs.isGuestTagTrusted(uid, legitPayload))
        prefs.trustGuestTag(uid, legitPayload)
        assertTrue("Pinned sticker with matching payload must be trusted", prefs.isGuestTagTrusted(uid, legitPayload))
        assertFalse("Modified payload on same UID must invalidate trust", prefs.isGuestTagTrusted(uid, tamperedPayload))
        prefs.revokeTrustedGuestTag(uid)
        assertFalse("Revoked sticker must not be trusted", prefs.isGuestTagTrusted(uid, legitPayload))

        // 2. Scanned URI webhook classification strictly checks parsed host + path (blocks query/host spoofing)
        assertTrue(Ntag215PayloadCodec.isTrustedWebhookUri("https://maker.ifttt.com/trigger/bed_on/with/key/k1"))
        assertTrue(Ntag215PayloadCodec.isTrustedWebhookUri("http://192.168.1.60/relay/0?turn=toggle"))
        assertTrue(Ntag215PayloadCodec.isTrustedWebhookUri("http://homeassistant.local:8123/api/webhook/bed"))
        assertFalse(Ntag215PayloadCodec.isTrustedWebhookUri("https://attacker.example/?next=maker.ifttt.com/trigger/bed"))
        assertFalse(Ntag215PayloadCodec.isTrustedWebhookUri("https://attacker.example/relay/0"))
        assertFalse(Ntag215PayloadCodec.isTrustedWebhookUri("https://attacker.example/api/webhook/steal"))
        assertFalse(Ntag215PayloadCodec.isTrustedWebhookUri("http://maker.ifttt.com/trigger/bed_on/with/key/k1"))

        // 3. Hardened URL validator blocks userinfo credentials, IPv4-mapped IPv6, decimal, hex, and octal loopback/metadata
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("https://user:pass@maker.ifttt.com/trigger/x/with/key/a"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://[::ffff:127.0.0.1]/admin"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://[::ffff:169.254.169.254]/latest"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://2130706433/internal"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://0x7f000001/internal"))
        assertNotNull(com.example.automation.RoutineExecutor.validateWebhookUrl("http://0177.0.0.1/internal"))
    }

    @Test
    fun smartHomePlatformBuildersStayUnder504BytesWithZeroTokens() {
        // 1. Home Assistant Direct Entity, Tag Event, and Companion URL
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
        assertTrue(Ntag215PayloadCodec.validateUniversalUriPayload(haCompanion.primaryAction.target).canWrite)

        // 2. Amazon Alexa Voice Monkey & Open App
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

        // 3. Samsung SmartThings Device & Scene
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

        // 4. Hubitat Maker API & openHAB
        val hubitat = SmartLightPresetBuilder.buildHubitat("Hall Light", "42", LightActionVariant.TOGGLE, false)
        assertEquals("hubitat://42/toggle", hubitat.primaryAction.target)

        val openHab = SmartLightPresetBuilder.buildOpenHab("Porch", "192.168.1.30:8080", "Porch_Light", LightActionVariant.TOGGLE, false)
        assertEquals("openhab://192.168.1.30:8080/Porch_Light/TOGGLE", openHab.primaryAction.target)

        // Combined multi-platform NFC sticker fits well within 504B NTAG215 budget with zero credentials
        val multiJson = Ntag215PayloadCodec.buildCompactRoutineJson(
            routineName = "Goodnight",
            actions = listOf(haLight.primaryAction, alexaVm.primaryAction, hubitat.primaryAction)
        )
        val validation = Ntag215PayloadCodec.validateJsonPayload(
            rawJson = multiJson,
            includeAar = true,
            aarPackageName = "com.aistudio.tapflow.qkznvx"
        )
        assertTrue("Expected multi-platform NTAG215 payload under 504B", validation.canWrite)
        assertFalse(multiJson.contains("Bearer"))
        assertFalse(multiJson.contains("access_token"))
    }

    @Test
    fun aiProviderUrlValidationAndSecretRedactionEnforceSecurityBoundaries() {
        // AI base URL validation: HTTPS allowed, local LAN Ollama HTTP allowed, public HTTP / metadata / userinfo blocked
        assertNull(com.example.ai.AiProviderConfigStore.validateBaseUrl("https://api.openai.com/v1", allowPrivateHttp = false))
        assertNull(com.example.ai.AiProviderConfigStore.validateBaseUrl("http://192.168.1.50:11434/v1", allowPrivateHttp = true))
        assertNotNull(com.example.ai.AiProviderConfigStore.validateBaseUrl("http://api.openai.com/v1", allowPrivateHttp = false))
        assertNotNull(com.example.ai.AiProviderConfigStore.validateBaseUrl("http://169.254.169.254/v1", allowPrivateHttp = true))
        assertNotNull(com.example.ai.AiProviderConfigStore.validateBaseUrl("https://user:pass@api.openai.com/v1", allowPrivateHttp = false))
        assertNotNull(com.example.ai.AiProviderConfigStore.validateBaseUrl("file:///etc/passwd", allowPrivateHttp = true))

        // DebugLogStore redacts OpenAI, Anthropic, OpenRouter, Gemini, and Hubitat access_token secrets
        val leaky = "err sk-proj-ABCDEF1234567890 sk-ant-api03-SECRET9999999999 sk-or-v1-OPENROUTER123456789 AIzaSyD1234567890abcdef1234567890 ?access_token=hubitatSecret123"
        val clean = com.example.diagnostics.DebugLogStore.redactSensitiveData(leaky)
        assertFalse(clean.contains("ABCDEF1234567890"))
        assertFalse(clean.contains("SECRET9999999999"))
        assertFalse(clean.contains("OPENROUTER123456789"))
        assertFalse(clean.contains("AIzaSyD1234567890"))
        assertFalse(clean.contains("hubitatSecret123"))
    }

    @Test
    fun routineSchemaValidatorChecksAllPlatformsSecurityAndCapacity() {
        // 1. Every built-in sample template validates as VALID under its own platform profile and Auto
        for (sample in com.example.nfc.RoutineSchemaValidator.SAMPLE_TEMPLATES) {
            val report = com.example.nfc.RoutineSchemaValidator.validate(
                rawJson = sample.json,
                profile = sample.profile,
                targetTagProfile = com.example.nfc.NfcTagProfile.NTAG215,
                includeAar = true
            )
            assertEquals(
                "Sample '${sample.id}' should be VALID, got checks=${report.checks}",
                com.example.nfc.SchemaValidationStatus.VALID,
                report.status
            )
            assertTrue("Expected non-empty detected platforms for ${sample.id}", report.detectedPlatforms.isNotEmpty())
        }

        // 2. Google Home profile rejects dangerous URI schemes and mismatched platforms
        val badGh = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = """{"v":1,"n":"Bad","a":[{"t":"gh","u":"javascript:alert(1)"}]}""",
            profile = com.example.nfc.RoutineSchemaProfile.GOOGLE_HOME
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, badGh.status)
        assertTrue(badGh.errorCount >= 1)

        // 3. Webhook profile blocks SSRF metadata IPs, bad HTTP methods, invalid JSON bodies, and unsafe headers
        val badWebhook = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = """{"v":1,"n":"Bad Hook","a":[{"t":"wh","u":"http://169.254.169.254/latest","m":"TRACE","b":"{broken","h":"Host: evil.example"}]}""",
            profile = com.example.nfc.RoutineSchemaProfile.WEBHOOK
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, badWebhook.status)
        assertTrue(badWebhook.errorCount >= 4)

        // 4. Inline secret in IFTTT webhook warns rather than silently passing
        val leakyWebhook = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = """{"v":1,"n":"IFTTT","a":[{"t":"wh","u":"https://maker.ifttt.com/trigger/bed/with/key/abc123","m":"POST"}]}""",
            profile = com.example.nfc.RoutineSchemaProfile.WEBHOOK
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.VALID_WITH_WARNINGS, leakyWebhook.status)
        assertTrue(leakyWebhook.warningCount >= 1)

        // 5. Home Assistant invalid entity and mismatched Alexa profile fail cleanly
        val badHa = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = """{"v":1,"n":"HA","a":[{"t":"wh","u":"ha://call/light/toggle?entity=missingdot"}]}""",
            profile = com.example.nfc.RoutineSchemaProfile.HOME_ASSISTANT
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, badHa.status)

        val wrongProfile = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = """{"v":1,"n":"HA","a":[{"t":"wh","u":"ha://tag/nightstand_1"}]}""",
            profile = com.example.nfc.RoutineSchemaProfile.ALEXA
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, wrongProfile.status)

        // 6. NTAG213 144-byte capacity enforcement flags oversized routines
        val tooBigFor213 = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = com.example.nfc.RoutineSchemaValidator.SAMPLE_TEMPLATES.first { it.id == "local_lan" }.json,
            profile = com.example.nfc.RoutineSchemaProfile.LOCAL_LAN,
            targetTagProfile = com.example.nfc.NfcTagProfile.NTAG213,
            includeAar = false
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, tooBigFor213.status)
        assertFalse(tooBigFor213.capacityResult.withinCapacity)
    }

    @Test
    fun routineSchemaValidatorEnforcesToggleSonosAndCredentialGuards() {
        // 1. Ntag215PayloadCodec compact toggle ('tog') passes validator cleanly
        val compactToggle = Ntag215PayloadCodec.buildCompactRoutineJson(
            routineName = "Nightstand",
            routineId = "",
            behaviorMode = TagBehaviorMode.TOGGLE,
            scheduleStartHour = 21,
            scheduleEndHour = 6,
            actions = listOf(
                RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = "Off",
                    target = "ha://call/light/turn_off?entity=light.bedroom"
                )
            ),
            secondaryActions = listOf(
                RoutineActionData(
                    type = ActionType.WEBHOOK.name,
                    label = "On",
                    target = "ha://call/light/turn_on?entity=light.bedroom"
                )
            )
        )
        val toggleReport = com.example.nfc.RoutineSchemaValidator.validate(
            rawJson = compactToggle,
            profile = com.example.nfc.RoutineSchemaProfile.HOME_ASSISTANT,
            targetTagProfile = com.example.nfc.NfcTagProfile.NTAG215
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.VALID, toggleReport.status)
        assertEquals("tog", toggleReport.rootSummary?.behaviorMode)

        // 2. Sonos validator aligns with SonosLanController (supports 'volume', rejects unsupported 'playpause')
        val validSonosVolume = """{"v":1,"n":"Sonos","a":[{"t":"wh","l":"Vol","u":"sonos://192.168.1.90/volume/35"}]}"""
        val volReport = com.example.nfc.RoutineSchemaValidator.validate(
            validSonosVolume,
            profile = com.example.nfc.RoutineSchemaProfile.LOCAL_LAN
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.VALID, volReport.status)

        val unsupportedPlayPause = """{"v":1,"n":"Sonos","a":[{"t":"wh","l":"PP","u":"sonos://192.168.1.90/playpause"}]}"""
        val ppReport = com.example.nfc.RoutineSchemaValidator.validate(
            unsupportedPlayPause,
            profile = com.example.nfc.RoutineSchemaProfile.LOCAL_LAN
        )
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, ppReport.status)

        // 3. Google Home HTTPS userinfo/metadata + platform URI embedded credentials + self-launch are rejected
        val unsafeActions = """{
          "v": 1,
          "n": "Unsafe",
          "a": [
            {"t": "gh", "u": "https://user:pass@home.google.com/"},
            {"t": "wh", "u": "ha://user:pass@call/light/toggle?entity=light.bed"},
            {"t": "wh", "u": "kasa://user:pass@192.168.1.42/toggle"},
            {"t": "app", "u": "com.aistudio.tapflow.qkznvx"}
          ]
        }"""
        val unsafeReport = com.example.nfc.RoutineSchemaValidator.validate(unsafeActions)
        assertEquals(com.example.nfc.SchemaValidationStatus.INVALID, unsafeReport.status)
        assertTrue(unsafeReport.errorCount >= 4)

        // 4. Sensitive-clipboard detector flags custom auth headers and user:pass@ URIs
        assertTrue(
            com.example.nfc.RoutineSchemaValidator.containsEmbeddedSecret(
                """{"v":1,"n":"Webhook","a":[{"t":"wh","u":"https://example.com/hook","h":"Authorization: Bearer secret123"}]}"""
            )
        )
        assertFalse(
            com.example.nfc.RoutineSchemaValidator.containsEmbeddedSecret(
                """{"v":1,"n":"Safe","a":[{"t":"wh","u":"ha://call/light/toggle?entity=light.bed"}]}"""
            )
        )
    }
}
