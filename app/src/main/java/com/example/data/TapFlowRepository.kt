package com.example.data

import android.content.Context
import com.example.R
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class TapFlowRepository(private val db: FirebaseFirestore) : TapFlowDataStore {

    override val isCloudSynced: Boolean = true

    // Always bind to the single provisioned custom database ID (never parameterless default).
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun sanitizeDocId(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        return cleaned.take(120).ifBlank { "doc_${System.currentTimeMillis()}" }
    }

    override fun observeRoutines(): Flow<List<RoutineDocument>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/routines"
        emitAll(
            db.collection("users").document(uid).collection("routines")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        RoutineDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override fun observeTags(): Flow<List<NfcTagDocument>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/tags"
        emitAll(
            db.collection("users").document(uid).collection("tags")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        NfcTagDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override fun observeExecutionLogs(): Flow<List<ExecutionLogDocument>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/execution_logs"
        emitAll(
            db.collection("users").document(uid).collection("execution_logs")
                .orderBy("executedAt", Query.Direction.DESCENDING)
                .limit(30)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ExecutionLogDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    override suspend fun createRoutine(
        name: String,
        room: String,
        iconKey: String,
        description: String?,
        actions: List<RoutineActionData>,
        compactJson: String,
        estimatedBytes: Int
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/routines"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(80)
            val cleanRoom = room.trim().take(40).ifBlank { "Living Room" }
            val cleanIcon = iconKey.trim().take(32).ifBlank { "home" }
            val cleanJson = compactJson.trim().take(1024)
            require(cleanName.isNotEmpty()) { "Routine name is required." }
            require(cleanJson.length >= 2) { "JSON payload is required." }

            val docRef = db.collection("users").document(uid).collection("routines").document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "name" to cleanName,
                "room" to cleanRoom,
                "iconKey" to cleanIcon,
                "description" to description?.trim()?.take(240)?.ifBlank { null },
                "actions" to actions.take(12).map { it.toFirestoreMap() },
                "compactJson" to cleanJson,
                "estimatedBytes" to estimatedBytes.coerceIn(0, 4096).toLong(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()
            DebugLogStore.i(LogCategory.FIRESTORE, "Saved routine '$cleanName' (${estimatedBytes}B)", docPath)
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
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
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/routines/$routineId"
        return try {
            val uid = requireUserId()
            require(routineId.isNotBlank()) { "Routine ID is required." }
            val docRef = db.collection("users").document(uid).collection("routines").document(routineId)
            docPath = docRef.path

            val updates = mutableMapOf<String, Any>(
                "name" to name.trim().take(80).ifBlank { "Untitled Routine" },
                "room" to room.trim().take(40).ifBlank { "Living Room" },
                "iconKey" to iconKey.trim().take(32).ifBlank { "home" },
                "actions" to actions.take(12).map { it.toFirestoreMap() },
                "compactJson" to compactJson.trim().take(1024),
                "estimatedBytes" to estimatedBytes.coerceIn(0, 4096).toLong(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!description.isNullOrBlank()) {
                updates["description"] = description.trim().take(240)
            }
            docRef.update(updates).await()
            DebugLogStore.i(LogCategory.FIRESTORE, "Updated routine '$name'", docPath)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun recordRoutineTriggered(routineId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/routines/$routineId"
        return try {
            val uid = requireUserId()
            if (routineId.isBlank()) return Result.success(Unit)
            val docRef = db.collection("users").document(uid).collection("routines").document(routineId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "lastTriggeredAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun getRoutineOnce(routineId: String): RoutineDocument? {
        if (routineId.isBlank()) return null
        return try {
            val uid = requireUserId()
            val snapshot = db.collection("users")
                .document(uid)
                .collection("routines")
                .document(routineId)
                .get()
                .await()
            snapshot.toObject(RoutineDocument::class.java)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Checks whether [tagUid] exists in the signed-in user's own Firestore tag catalog
     * and its stored payload matches [rawPayload] (constant-time SHA-256 comparison).
     */
    override suspend fun isKnownUserTagPayload(tagUid: String, rawPayload: String): Boolean {
        if (tagUid.isBlank() || rawPayload.isBlank()) return false
        return try {
            val uid = requireUserId()
            val docId = sanitizeDocId("tag_${tagUid.replace(":", "")}")
            val snapshot = db.collection("users")
                .document(uid)
                .collection("tags")
                .document(docId)
                .get()
                .await()
            val storedPayload = snapshot.getString("payloadJson")?.trim() ?: return false
            val expected = com.example.automation.TagRuntimePrefs.sha256Hex(storedPayload)
            val actual = com.example.automation.TagRuntimePrefs.sha256Hex(rawPayload.trim())
            java.security.MessageDigest.isEqual(
                expected.toByteArray(java.nio.charset.StandardCharsets.US_ASCII),
                actual.toByteArray(java.nio.charset.StandardCharsets.US_ASCII)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun deleteRoutine(routineId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/routines/$routineId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("routines").document(routineId)
            docPath = docRef.path
            docRef.delete().await()
            DebugLogStore.i(LogCategory.FIRESTORE, "Deleted routine $routineId", docPath)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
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
        val docId = sanitizeDocId("tag_${tagUid.replace(":", "")}")
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tags/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tags").document(docId)
            docPath = docRef.path
            val existing = docRef.get().await()

            val cleanLabel = label.trim().take(80).ifBlank { "NTAG215 Tag" }
            val cleanChip = chipType.trim().take(40).ifBlank { "NTAG215" }
            val cleanJson = payloadJson.trim().take(1024).ifBlank { "{}" }

            if (existing.exists()) {
                val existingLock = TagLockState.fromNameSafe(existing.getString("lockState"))
                if (existingLock == TagLockState.PERMANENTLY_LOCKED) {
                    val metaUpdates = mutableMapOf<String, Any>(
                        "label" to cleanLabel,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (!room.isNullOrBlank()) {
                        metaUpdates["room"] = room.trim().take(40)
                    }
                    docRef.update(metaUpdates).await()
                } else {
                    val updates = mutableMapOf<String, Any?>(
                        "label" to cleanLabel,
                        "room" to room?.trim()?.take(40)?.ifBlank { null },
                        "routineId" to routineId?.trim()?.take(128)?.ifBlank { null },
                        "chipType" to cleanChip,
                        "payloadJson" to cleanJson,
                        "payloadBytes" to payloadBytes.coerceIn(0, 4096).toLong(),
                        "maxCapacityBytes" to maxCapacityBytes.coerceIn(48, 8192).toLong(),
                        "lockState" to lockState.name,
                        "lastWrittenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    docRef.update(updates).await()
                }
            } else {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "tagUid" to tagUid.trim().take(64).ifBlank { "UNKNOWN" },
                    "label" to cleanLabel,
                    "room" to room?.trim()?.take(40)?.ifBlank { null },
                    "routineId" to routineId?.trim()?.take(128)?.ifBlank { null },
                    "chipType" to cleanChip,
                    "payloadJson" to cleanJson,
                    "payloadBytes" to payloadBytes.coerceIn(0, 4096).toLong(),
                    "maxCapacityBytes" to maxCapacityBytes.coerceIn(48, 8192).toLong(),
                    "lockState" to lockState.name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "lastWrittenAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createPayload).await()
            }

            DebugLogStore.i(LogCategory.FIRESTORE, "Synced NTAG215 record $tagUid (${lockState.name})", docPath)
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun recordTagTapped(tagUid: String): Result<Unit> {
        val docId = sanitizeDocId("tag_${tagUid.replace(":", "")}")
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tags/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tags").document(docId)
            docPath = docRef.path
            if (docRef.get().await().exists()) {
                docRef.update(
                    mapOf(
                        "lastTappedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    override suspend fun deleteTagRecord(tagId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tags/$tagId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("tags").document(tagId)
            docPath = docRef.path
            docRef.delete().await()
            DebugLogStore.i(LogCategory.FIRESTORE, "Deleted tag record $tagId", docPath)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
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
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/execution_logs"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("execution_logs").document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "routineName" to routineName.trim().take(80).ifBlank { "Custom Tag Payload" },
                "routineId" to routineId?.trim()?.take(128)?.ifBlank { null },
                "tagUid" to tagUid?.trim()?.take(64)?.ifBlank { null },
                "triggerSource" to triggerSource.name,
                "status" to status.name,
                "stepSummary" to stepSummary.trim().take(500),
                "errorDetail" to errorDetail?.trim()?.take(400)?.ifBlank { null },
                "executedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }
}
