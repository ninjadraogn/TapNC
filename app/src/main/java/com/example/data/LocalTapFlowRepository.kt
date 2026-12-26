package com.example.data

import android.content.Context
import com.example.automation.TagRuntimePrefs
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Date
import java.util.UUID

/**
 * 100% on-device implementation of [TapFlowDataStore] using private SharedPreferences JSON.
 * Requires ZERO Google Play Services, ZERO Firebase Auth, and ZERO Firestore network calls,
 * allowing TapNC to work fully on de-Googled phones and in any region worldwide.
 */
class LocalTapFlowRepository private constructor(context: Context) : TapFlowDataStore {

    override val isCloudSynced: Boolean = false

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val _routines = MutableStateFlow(loadRoutinesFromDisk())
    private val _tags = MutableStateFlow(loadTagsFromDisk())
    private val _logs = MutableStateFlow(loadLogsFromDisk())

    override fun observeRoutines(): Flow<List<RoutineDocument>> = _routines.asStateFlow()

    fun loadRoutinesSnapshotSync(): List<RoutineDocument> = synchronized(lock) { _routines.value }

    override fun observeTags(): Flow<List<NfcTagDocument>> = _tags.asStateFlow()

    override fun observeExecutionLogs(): Flow<List<ExecutionLogDocument>> = _logs.asStateFlow()

    override suspend fun createRoutine(
        name: String,
        room: String,
        iconKey: String,
        description: String?,
        actions: List<RoutineActionData>,
        compactJson: String,
        estimatedBytes: Int
    ): Result<String> {
        return try {
            val cleanName = name.trim().take(80)
            val cleanRoom = room.trim().take(40).ifBlank { "Living Room" }
            val cleanIcon = iconKey.trim().take(32).ifBlank { "home" }
            val cleanJson = compactJson.trim().take(1024)
            require(cleanName.isNotEmpty()) { "Routine name is required." }
            require(cleanJson.length >= 2) { "JSON payload is required." }

            val id = "local_rtn_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val now = nowTimestamp()
            val doc = RoutineDocument(
                id = id,
                userId = LOCAL_USER_ID,
                name = cleanName,
                room = cleanRoom,
                iconKey = cleanIcon,
                description = description?.trim()?.take(240).orEmpty(),
                actions = actions.take(12).map { it.toFirestoreMap() },
                compactJson = cleanJson,
                estimatedBytes = estimatedBytes.coerceIn(0, 4096).toLong(),
                createdAt = now,
                updatedAt = now,
                lastTriggeredAt = null
            )
            synchronized(lock) {
                val updated = listOf(doc) + _routines.value
                persistRoutinesLocked(updated)
            }
            DebugLogStore.i(LogCategory.APP, "Saved local routine '$cleanName' (${estimatedBytes}B)", "id=$id")
            Result.success(id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun updateRoutine(
        routineId: String,
        name: String,
        room: String,
        iconKey: String,
        description: String?,
        actions: List<RoutineActionData>,
        compactJson: String,
        estimatedBytes: Int
    ): Result<Unit> {
        return try {
            require(routineId.isNotBlank()) { "Routine ID is required." }
            val now = nowTimestamp()
            synchronized(lock) {
                val existing = _routines.value.firstOrNull { it.id == routineId }
                val updatedDoc = RoutineDocument(
                    id = routineId,
                    userId = LOCAL_USER_ID,
                    name = name.trim().take(80).ifBlank { "Untitled Routine" },
                    room = room.trim().take(40).ifBlank { "Living Room" },
                    iconKey = iconKey.trim().take(32).ifBlank { "home" },
                    description = description?.trim()?.take(240) ?: existing?.description.orEmpty(),
                    actions = actions.take(12).map { it.toFirestoreMap() },
                    compactJson = compactJson.trim().take(1024),
                    estimatedBytes = estimatedBytes.coerceIn(0, 4096).toLong(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                    lastTriggeredAt = existing?.lastTriggeredAt
                )
                val updatedList = listOf(updatedDoc) + _routines.value.filterNot { it.id == routineId }
                persistRoutinesLocked(updatedList)
            }
            DebugLogStore.i(LogCategory.APP, "Updated local routine '$name'", "id=$routineId")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordRoutineTriggered(routineId: String): Result<Unit> {
        if (routineId.isBlank()) return Result.success(Unit)
        return try {
            val now = nowTimestamp()
            synchronized(lock) {
                val updated = _routines.value.map { doc ->
                    if (doc.id == routineId) doc.copy(lastTriggeredAt = now, updatedAt = now) else doc
                }
                persistRoutinesLocked(updated)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getRoutineOnce(routineId: String): RoutineDocument? {
        if (routineId.isBlank()) return null
        return synchronized(lock) {
            _routines.value.firstOrNull { it.id == routineId }
        }
    }

    override suspend fun isKnownUserTagPayload(tagUid: String, rawPayload: String): Boolean {
        if (tagUid.isBlank() || rawPayload.isBlank()) return false
        val docId = sanitizeDocId("tag_${tagUid.replace(":", "")}")
        val storedPayload = synchronized(lock) {
            _tags.value.firstOrNull {
                it.id == docId || it.tagUid.equals(tagUid, ignoreCase = true)
            }?.payloadJson?.trim()
        } ?: return false
        val expected = TagRuntimePrefs.sha256Hex(storedPayload)
        val actual = TagRuntimePrefs.sha256Hex(rawPayload.trim())
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.US_ASCII),
            actual.toByteArray(StandardCharsets.US_ASCII)
        )
    }

    override suspend fun deleteRoutine(routineId: String): Result<Unit> {
        return try {
            synchronized(lock) {
                persistRoutinesLocked(_routines.value.filterNot { it.id == routineId })
            }
            DebugLogStore.i(LogCategory.APP, "Deleted local routine $routineId")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun upsertTagRecord(
        tagUid: String,
        label: String,
        room: String?,
        routineId: String?,
        chipType: String,
        payloadJson: String,
        payloadBytes: Int,
        maxCapacityBytes: Int,
        lockState: TagLockState
    ): Result<String> {
        return try {
            val docId = sanitizeDocId("tag_${tagUid.replace(":", "")}")
            val now = nowTimestamp()
            val cleanLabel = label.trim().take(80).ifBlank { "NTAG215 Tag" }
            val cleanChip = chipType.trim().take(40).ifBlank { "NTAG215" }
            val cleanJson = payloadJson.trim().take(1024).ifBlank { "{}" }

            synchronized(lock) {
                val existing = _tags.value.firstOrNull { it.id == docId }
                val updatedDoc = if (existing != null && existing.parsedLockState() == TagLockState.PERMANENTLY_LOCKED) {
                    existing.copy(
                        label = cleanLabel,
                        room = room?.trim()?.take(40)?.ifBlank { existing.room } ?: existing.room,
                        updatedAt = now
                    )
                } else {
                    NfcTagDocument(
                        id = docId,
                        userId = LOCAL_USER_ID,
                        tagUid = tagUid.trim().take(64).ifBlank { "UNKNOWN" },
                        label = cleanLabel,
                        room = room?.trim()?.take(40).orEmpty(),
                        routineId = routineId?.trim()?.take(128).orEmpty(),
                        chipType = cleanChip,
                        payloadJson = cleanJson,
                        payloadBytes = payloadBytes.coerceIn(0, 4096).toLong(),
                        maxCapacityBytes = maxCapacityBytes.coerceIn(48, 8192).toLong(),
                        lockState = lockState.name,
                        createdAt = existing?.createdAt ?: now,
                        updatedAt = now,
                        lastWrittenAt = now,
                        lastTappedAt = existing?.lastTappedAt
                    )
                }
                val updated = listOf(updatedDoc) + _tags.value.filterNot { it.id == docId }
                persistTagsLocked(updated)
            }
            DebugLogStore.i(LogCategory.APP, "Saved local NTAG215 record $tagUid (${lockState.name})")
            Result.success(docId)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun recordTagTapped(tagUid: String): Result<Unit> {
        val docId = sanitizeDocId("tag_${tagUid.replace(":", "")}")
        return try {
            val now = nowTimestamp()
            synchronized(lock) {
                if (_tags.value.any { it.id == docId }) {
                    val updated = _tags.value.map { doc ->
                        if (doc.id == docId) doc.copy(lastTappedAt = now, updatedAt = now) else doc
                    }
                    persistTagsLocked(updated)
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun deleteTagRecord(tagId: String): Result<Unit> {
        return try {
            synchronized(lock) {
                persistTagsLocked(_tags.value.filterNot { it.id == tagId })
            }
            DebugLogStore.i(LogCategory.APP, "Deleted local tag record $tagId")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun addExecutionLog(
        routineName: String,
        routineId: String?,
        tagUid: String?,
        triggerSource: TriggerSource,
        status: ExecutionStatus,
        stepSummary: String,
        errorDetail: String?
    ): Result<Unit> {
        return try {
            val id = "local_log_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val doc = ExecutionLogDocument(
                id = id,
                userId = LOCAL_USER_ID,
                routineName = routineName.trim().take(80).ifBlank { "Custom Tag Payload" },
                routineId = routineId?.trim()?.take(128).orEmpty(),
                tagUid = tagUid?.trim()?.take(64).orEmpty(),
                triggerSource = triggerSource.name,
                status = status.name,
                stepSummary = stepSummary.trim().take(500),
                errorDetail = errorDetail?.trim()?.take(400).orEmpty(),
                executedAt = nowTimestamp()
            )
            synchronized(lock) {
                val updated = (listOf(doc) + _logs.value).take(MAX_LOGS)
                persistLogsLocked(updated)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Disk JSON Serialization ---

    private fun persistRoutinesLocked(list: List<RoutineDocument>) {
        val sorted = list.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
        val arr = JSONArray()
        sorted.forEach { doc ->
            arr.put(JSONObject().apply {
                put("id", doc.id)
                put("name", doc.name)
                put("room", doc.room)
                put("iconKey", doc.iconKey)
                put("description", doc.description)
                put("compactJson", doc.compactJson)
                put("estimatedBytes", doc.estimatedBytes)
                put("createdAtMs", doc.createdAt?.toDate()?.time ?: 0L)
                put("updatedAtMs", doc.updatedAt?.toDate()?.time ?: 0L)
                put("lastTriggeredAtMs", doc.lastTriggeredAt?.toDate()?.time ?: 0L)
                val actionsArr = JSONArray()
                doc.parsedActions().forEach { act ->
                    actionsArr.put(JSONObject().apply {
                        put("type", act.type)
                        put("label", act.label)
                        put("target", act.target)
                        put("method", act.method)
                        put("payload", act.payload)
                        put("authHeader", act.authHeader)
                        put("valueInt", act.valueInt)
                    })
                }
                put("actions", actionsArr)
            })
        }
        prefs.edit().putString(KEY_ROUTINES_JSON, arr.toString()).apply()
        _routines.value = sorted
    }

    private fun loadRoutinesFromDisk(): List<RoutineDocument> {
        val raw = prefs.getString(KEY_ROUTINES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<RoutineDocument>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val actionsList = mutableListOf<Map<String, Any>>()
                val actionsArr = obj.optJSONArray("actions")
                if (actionsArr != null) {
                    for (j in 0 until actionsArr.length()) {
                        val a = actionsArr.optJSONObject(j) ?: continue
                        actionsList.add(
                            RoutineActionData(
                                type = a.optString("type", ActionType.GOOGLE_HOME.name),
                                label = a.optString("label", ""),
                                target = a.optString("target", ""),
                                method = a.optString("method", "POST"),
                                payload = a.optString("payload", ""),
                                authHeader = a.optString("authHeader", ""),
                                valueInt = a.optLong("valueInt", 0L)
                            ).toFirestoreMap()
                        )
                    }
                }
                list.add(
                    RoutineDocument(
                        id = obj.optString("id"),
                        userId = LOCAL_USER_ID,
                        name = obj.optString("name"),
                        room = obj.optString("room", "Living Room"),
                        iconKey = obj.optString("iconKey", "home"),
                        description = obj.optString("description", ""),
                        actions = actionsList,
                        compactJson = obj.optString("compactJson", "{}"),
                        estimatedBytes = obj.optLong("estimatedBytes", 0L),
                        createdAt = msToTimestamp(obj.optLong("createdAtMs", 0L)),
                        updatedAt = msToTimestamp(obj.optLong("updatedAtMs", 0L)),
                        lastTriggeredAt = msToTimestamp(obj.optLong("lastTriggeredAtMs", 0L))
                    )
                )
            }
            list.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistTagsLocked(list: List<NfcTagDocument>) {
        val sorted = list.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
        val arr = JSONArray()
        sorted.forEach { doc ->
            arr.put(JSONObject().apply {
                put("id", doc.id)
                put("tagUid", doc.tagUid)
                put("label", doc.label)
                put("room", doc.room)
                put("routineId", doc.routineId)
                put("chipType", doc.chipType)
                put("payloadJson", doc.payloadJson)
                put("payloadBytes", doc.payloadBytes)
                put("maxCapacityBytes", doc.maxCapacityBytes)
                put("lockState", doc.lockState)
                put("createdAtMs", doc.createdAt?.toDate()?.time ?: 0L)
                put("updatedAtMs", doc.updatedAt?.toDate()?.time ?: 0L)
                put("lastWrittenAtMs", doc.lastWrittenAt?.toDate()?.time ?: 0L)
                put("lastTappedAtMs", doc.lastTappedAt?.toDate()?.time ?: 0L)
            })
        }
        prefs.edit().putString(KEY_TAGS_JSON, arr.toString()).apply()
        _tags.value = sorted
    }

    private fun loadTagsFromDisk(): List<NfcTagDocument> {
        val raw = prefs.getString(KEY_TAGS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<NfcTagDocument>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    NfcTagDocument(
                        id = obj.optString("id"),
                        userId = LOCAL_USER_ID,
                        tagUid = obj.optString("tagUid"),
                        label = obj.optString("label"),
                        room = obj.optString("room", ""),
                        routineId = obj.optString("routineId", ""),
                        chipType = obj.optString("chipType", "NTAG215"),
                        payloadJson = obj.optString("payloadJson", "{}"),
                        payloadBytes = obj.optLong("payloadBytes", 0L),
                        maxCapacityBytes = obj.optLong("maxCapacityBytes", 504L),
                        lockState = obj.optString("lockState", TagLockState.WRITABLE.name),
                        createdAt = msToTimestamp(obj.optLong("createdAtMs", 0L)),
                        updatedAt = msToTimestamp(obj.optLong("updatedAtMs", 0L)),
                        lastWrittenAt = msToTimestamp(obj.optLong("lastWrittenAtMs", 0L)),
                        lastTappedAt = msToTimestamp(obj.optLong("lastTappedAtMs", 0L))
                    )
                )
            }
            list.sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistLogsLocked(list: List<ExecutionLogDocument>) {
        val sorted = list.sortedByDescending { it.executedAt?.toDate()?.time ?: 0L }.take(MAX_LOGS)
        val arr = JSONArray()
        sorted.forEach { doc ->
            arr.put(JSONObject().apply {
                put("id", doc.id)
                put("routineName", doc.routineName)
                put("routineId", doc.routineId)
                put("tagUid", doc.tagUid)
                put("triggerSource", doc.triggerSource)
                put("status", doc.status)
                put("stepSummary", doc.stepSummary)
                put("errorDetail", doc.errorDetail)
                put("executedAtMs", doc.executedAt?.toDate()?.time ?: 0L)
            })
        }
        prefs.edit().putString(KEY_LOGS_JSON, arr.toString()).apply()
        _logs.value = sorted
    }

    private fun loadLogsFromDisk(): List<ExecutionLogDocument> {
        val raw = prefs.getString(KEY_LOGS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<ExecutionLogDocument>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    ExecutionLogDocument(
                        id = obj.optString("id"),
                        userId = LOCAL_USER_ID,
                        routineName = obj.optString("routineName"),
                        routineId = obj.optString("routineId", ""),
                        tagUid = obj.optString("tagUid", ""),
                        triggerSource = obj.optString("triggerSource", TriggerSource.MANUAL_RUN.name),
                        status = obj.optString("status", ExecutionStatus.SUCCESS.name),
                        stepSummary = obj.optString("stepSummary", ""),
                        errorDetail = obj.optString("errorDetail", ""),
                        executedAt = msToTimestamp(obj.optLong("executedAtMs", 0L))
                    )
                )
            }
            list.sortedByDescending { it.executedAt?.toDate()?.time ?: 0L }.take(MAX_LOGS)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun sanitizeDocId(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        return cleaned.take(120).ifBlank { "doc_${System.currentTimeMillis()}" }
    }

    private fun nowTimestamp(): Timestamp = Timestamp(Date())

    private fun msToTimestamp(ms: Long): Timestamp? = if (ms > 0L) Timestamp(Date(ms)) else null

    companion object {
        private const val PREFS_NAME = "tapnc_local_datastore_v1"
        private const val KEY_ROUTINES_JSON = "routines_json"
        private const val KEY_TAGS_JSON = "tags_json"
        private const val KEY_LOGS_JSON = "execution_logs_json"
        private const val LOCAL_USER_ID = "local_device"
        private const val MAX_LOGS = 40

        @Volatile
        private var instance: LocalTapFlowRepository? = null

        fun getInstance(context: Context): LocalTapFlowRepository {
            return instance ?: synchronized(this) {
                instance ?: LocalTapFlowRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
