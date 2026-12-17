package com.example.data

import kotlinx.coroutines.flow.Flow

/**
 * Storage abstraction implemented by both [TapFlowRepository] (Firebase Firestore cloud sync)
 * and [LocalTapFlowRepository] (100% on-device storage with zero Google services required).
 */
interface TapFlowDataStore {

    val isCloudSynced: Boolean

    fun observeRoutines(): Flow<List<RoutineDocument>>

    fun observeTags(): Flow<List<NfcTagDocument>>

    fun observeExecutionLogs(): Flow<List<ExecutionLogDocument>>

    suspend fun createRoutine(
        name: String,
        room: String,
        iconKey: String,
        description: String?,
        actions: List<RoutineActionData>,
        compactJson: String,
        estimatedBytes: Int
    ): Result<String>

    suspend fun updateRoutine(
        routineId: String,
        name: String,
        room: String,
        iconKey: String,
        description: String?,
        actions: List<RoutineActionData>,
        compactJson: String,
        estimatedBytes: Int
    ): Result<Unit>

    suspend fun recordRoutineTriggered(routineId: String): Result<Unit>

    suspend fun getRoutineOnce(routineId: String): RoutineDocument?

    suspend fun isKnownUserTagPayload(tagUid: String, rawPayload: String): Boolean

    suspend fun deleteRoutine(routineId: String): Result<Unit>

    suspend fun upsertTagRecord(
        tagUid: String,
        label: String,
        room: String?,
        routineId: String?,
        chipType: String,
        payloadJson: String,
        payloadBytes: Int,
        maxCapacityBytes: Int,
        lockState: TagLockState
    ): Result<String>

    suspend fun recordTagTapped(tagUid: String): Result<Unit>

    suspend fun deleteTagRecord(tagId: String): Result<Unit>

    suspend fun addExecutionLog(
        routineName: String,
        routineId: String?,
        tagUid: String?,
        triggerSource: TriggerSource,
        status: ExecutionStatus,
        stepSummary: String,
        errorDetail: String? = null
    ): Result<Unit>
}
