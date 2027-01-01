package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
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

class ClipRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun observeUserSettings(userId: String): Flow<UserSettings?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Mismatched user ID for settings observation." }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserSettings::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserSettings(displayName: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val existing = docRef.get().await()
            if (!existing.exists()) {
                val safeName = displayName.trim().ifBlank { "Creator" }.take(80)
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "notificationsEnabled" to true,
                    "defaultCaptionsEnabled" to true,
                    "defaultFaceTrackingEnabled" to true,
                    "defaultCaptionStyle" to CaptionStyle.BOLD_POP.name,
                    "defaultCaptionLanguage" to CaptionLanguage.AUTO.code,
                    "totalClipsGenerated" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserSettings(
        displayName: String,
        notificationsEnabled: Boolean,
        defaultCaptionsEnabled: Boolean,
        defaultFaceTrackingEnabled: Boolean,
        defaultCaptionStyle: CaptionStyle,
        defaultCaptionLanguage: CaptionLanguage = CaptionLanguage.AUTO,
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid"
        return try {
            val safeName = displayName.trim().ifBlank { "Creator" }.take(80)
            db.collection("users").document(uid).update(
                mapOf(
                    "displayName" to safeName,
                    "notificationsEnabled" to notificationsEnabled,
                    "defaultCaptionsEnabled" to defaultCaptionsEnabled,
                    "defaultFaceTrackingEnabled" to defaultFaceTrackingEnabled,
                    "defaultCaptionStyle" to defaultCaptionStyle.name,
                    "defaultCaptionLanguage" to defaultCaptionLanguage.code,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeClips(userId: String): Flow<List<GeneratedClip>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Mismatched user ID for clips observation." }
        val path = "users/$uid/clips"
        emitAll(
            db.collection("users").document(uid).collection("clips")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        GeneratedClip::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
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

    suspend fun saveGeneratedClips(clips: List<GeneratedClip>): Result<List<String>> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val basePath = "users/$uid/clips"
        return try {
            val savedIds = mutableListOf<String>()
            val userClipsRef = db.collection("users").document(uid).collection("clips")

            for (clip in clips) {
                val docRef = if (clip.id.isNotBlank() && clip.id.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$"))) {
                    userClipsRef.document(clip.id)
                } else {
                    userClipsRef.document()
                }
                val startSec = clip.startTimeSec.coerceIn(0L, 86399L)
                val endSec = clip.endTimeSec.coerceIn(startSec + 1L, 86400L)
                val duration = clip.durationSec.coerceIn(1L, 300L)
                val cleanTags = clip.hashtags
                    .map { it.trim().take(50) }
                    .filter { it.isNotBlank() }
                    .take(10)

                val rawPayload: Map<String, Any?> = mapOf(
                    "userId" to uid,
                    "title" to clip.title.trim().ifBlank { "Untitled Short Clip" }.take(120),
                    "openingHook" to clip.openingHook.trim().take(160),
                    "hookSummary" to clip.hookSummary.trim().take(300),
                    "sourceType" to ClipSourceType.fromRaw(clip.sourceType).name,
                    "sourceLabel" to clip.sourceLabel.trim().ifBlank { "Video Source" }.take(200),
                    "sourceUrl" to clip.sourceUrl?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                    "localFilePath" to clip.localFilePath?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                    "thumbnailUrl" to clip.thumbnailUrl?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                    "startTimeSec" to startSec,
                    "endTimeSec" to endSec,
                    "durationSec" to duration,
                    "aspectRatio" to AspectRatioOption.fromWire(clip.aspectRatio).wireValue,
                    "viralScore" to clip.viralScore.coerceIn(0L, 100L),
                    "captionsEnabled" to clip.captionsEnabled,
                    "captionStyle" to CaptionStyle.fromRaw(clip.captionStyle).name,
                    "captionLanguage" to CaptionLanguage.fromCode(clip.captionLanguage).code,
                    "captionText" to clip.captionText.trim().take(2000),
                    "faceTrackingEnabled" to clip.faceTrackingEnabled,
                    "faceCenterX" to clip.faceCenterX.coerceIn(0.0, 1.0),
                    "faceCenterY" to clip.faceCenterY.coerceIn(0.0, 1.0),
                    "faceDetectedCount" to clip.faceDetectedCount.coerceIn(0L, 20L),
                    "hashtags" to cleanTags,
                    "exportedCount" to clip.exportedCount.coerceIn(0L, 100000L),
                    "favorite" to clip.favorite,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                @Suppress("UNCHECKED_CAST")
                val cleanPayload = rawPayload.filterValues { it != null } as Map<String, Any>
                docRef.set(cleanPayload).await()
                savedIds.add(docRef.id)
            }

            if (savedIds.isNotEmpty()) {
                val userRef = db.collection("users").document(uid)
                val userSnap = userRef.get().await()
                if (userSnap.exists()) {
                    userRef.update(
                        mapOf(
                            "totalClipsGenerated" to FieldValue.increment(savedIds.size.toLong()),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
                }
            }
            Result.success(savedIds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, basePath)
            Result.failure(e)
        }
    }

    suspend fun updateClipDetails(
        clipId: String,
        title: String,
        openingHook: String,
        captionsEnabled: Boolean,
        captionStyle: CaptionStyle,
        captionLanguage: CaptionLanguage,
        captionText: String,
        faceTrackingEnabled: Boolean,
        faceCenterX: Double,
        aspectRatio: AspectRatioOption,
        startTimeSec: Long,
        durationSec: Long,
        hashtags: List<String>? = null,
    ): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid/clips/$clipId"
        return try {
            require(clipId.isNotBlank()) { "Clip ID cannot be blank" }
            val safeStart = startTimeSec.coerceIn(0L, 86399L)
            val safeDuration = durationSec.coerceIn(5L, 300L)
            val safeEnd = (safeStart + safeDuration).coerceIn(safeStart + 1L, 86400L)
            val updates = mutableMapOf<String, Any>(
                "title" to title.trim().ifBlank { "Untitled Short Clip" }.take(120),
                "openingHook" to openingHook.trim().take(160),
                "captionsEnabled" to captionsEnabled,
                "captionStyle" to captionStyle.name,
                "captionLanguage" to captionLanguage.code,
                "captionText" to captionText.trim().take(2000),
                "faceTrackingEnabled" to faceTrackingEnabled,
                "faceCenterX" to faceCenterX.coerceIn(0.0, 1.0),
                "aspectRatio" to aspectRatio.wireValue,
                "startTimeSec" to safeStart,
                "endTimeSec" to safeEnd,
                "durationSec" to safeDuration,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (hashtags != null) {
                val cleanTags = hashtags
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { (if (it.startsWith("#")) it else "#$it").take(50) }
                    .distinctBy { it.lowercase() }
                    .take(10)
                updates["hashtags"] = cleanTags
            }
            db.collection("users").document(uid).collection("clips").document(clipId)
                .update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleFavorite(clipId: String, favorite: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid/clips/$clipId"
        return try {
            require(clipId.isNotBlank()) { "Clip ID cannot be blank" }
            db.collection("users").document(uid).collection("clips").document(clipId)
                .update(
                    mapOf(
                        "favorite" to favorite,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordExport(clipId: String, localFilePath: String?): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid/clips/$clipId"
        return try {
            require(clipId.isNotBlank()) { "Clip ID cannot be blank" }
            val updates = mutableMapOf<String, Any>(
                "exportedCount" to FieldValue.increment(1L),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (!localFilePath.isNullOrBlank()) {
                updates["localFilePath"] = localFilePath.take(500)
            }
            db.collection("users").document(uid).collection("clips").document(clipId)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteClip(clipId: String): Result<Unit> {
        val uid = auth.currentUser?.uid
            ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "users/$uid/clips/$clipId"
        return try {
            require(clipId.isNotBlank()) { "Clip ID cannot be blank" }
            db.collection("users").document(uid).collection("clips").document(clipId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
